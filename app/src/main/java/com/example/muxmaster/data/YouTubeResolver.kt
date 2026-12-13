package com.example.muxmaster.data

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import org.json.JSONObject
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

enum class YouTubeAudioPreference { AUTO, OPUS, M4A }
enum class YouTubeHdrPreference { AUTO, SDR, HDR }

data class YouTubeQuality(
    val label: String,
    val shortLabel: String,
    val height: Int,
    val fps: Int,
    val codec: String,
    val bitrateBps: Int,
    val videoUrl: String,
    val audioUrl: String?,
    val isMuxed: Boolean,
    val isHls: Boolean = false,
    val isLive: Boolean = false,
    val hwSupported: Boolean = true,
    val isHdr: Boolean = false,
    val isDolbyVision: Boolean = false,
    val videoCacheKey: String? = null,
    val audioCacheKey: String? = null,
    val opusAudioUrl: String? = null,
    val opusAudioCacheKey: String? = null,
    val m4aAudioUrl: String? = null,
    val m4aAudioCacheKey: String? = null,
    val fallbackVideoUrls: List<String> = emptyList(),
    val fallbackAudioUrls: List<String> = emptyList()
) {
    fun resolveAudio(
        pref: YouTubeAudioPreference,
        opusSupported: Boolean
    ): Triple<String?, String?, String> {
        if (isMuxed) return Triple(null, null, "Muxed")
        return when (pref) {
            YouTubeAudioPreference.OPUS -> when {
                opusAudioUrl != null && opusSupported -> Triple(opusAudioUrl, opusAudioCacheKey, "Opus")
                m4aAudioUrl != null -> Triple(m4aAudioUrl, m4aAudioCacheKey, "M4A")
                audioUrl != null -> Triple(audioUrl, audioCacheKey, "Ses")
                else -> Triple(null, null, "-")
            }
            YouTubeAudioPreference.M4A -> when {
                m4aAudioUrl != null -> Triple(m4aAudioUrl, m4aAudioCacheKey, "M4A")
                opusAudioUrl != null && opusSupported -> Triple(opusAudioUrl, opusAudioCacheKey, "Opus")
                audioUrl != null -> Triple(audioUrl, audioCacheKey, "Ses")
                else -> Triple(null, null, "-")
            }
            YouTubeAudioPreference.AUTO -> when {
                m4aAudioUrl != null -> Triple(m4aAudioUrl, m4aAudioCacheKey, "M4A")
                opusAudioUrl != null && opusSupported -> Triple(opusAudioUrl, opusAudioCacheKey, "Opus")
                audioUrl != null -> Triple(audioUrl, audioCacheKey, "Ses")
                else -> Triple(null, null, "-")
            }
        }
    }
}

data class YouTubeStreamResult(
    val title: String,
    val qualities: List<YouTubeQuality>,
    val hlsUrl: String?,
    val isLive: Boolean = false
)

object YouTubeResolver {

    @Volatile
    private var initialized = false

    @Volatile
    private var cachedOpusSupported: Boolean? = null

    const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    const val ANDROID_VR_UA =
        "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"

    const val IOS_UA =
        "com.google.ios.youtube/19.45.4 (iPhone16,2; U; CPU iOS 18_1_0 like Mac OS X)"

    const val ANDROID_UA =
        "com.google.android.youtube/19.44.38 (Linux; U; Android 14) gzip"

    fun isAndroidVrStreamUrl(url: String?): Boolean =
        url != null && url.contains("c=ANDROID_VR", ignoreCase = true)

    fun isMobileClientStreamUrl(url: String?): Boolean {
        if (url == null) return false
        return url.contains("c=ANDROID_VR", ignoreCase = true) ||
            url.contains("c=IOS", ignoreCase = true) ||
            url.contains("c=ANDROID", ignoreCase = true)
    }

    fun userAgentForStreamUrl(url: String?): String = when {
        url == null -> USER_AGENT
        url.contains("c=ANDROID_VR", ignoreCase = true) -> ANDROID_VR_UA
        url.contains("c=IOS", ignoreCase = true) -> IOS_UA
        url.contains("c=ANDROID", ignoreCase = true) -> ANDROID_UA
        else -> USER_AGENT
    }

    fun needsYoutubeReferer(url: String?): Boolean = !isMobileClientStreamUrl(url)

    private val HOST_REGEX = Regex(
        """^(?:https?://)?(?:www\.|m\.|music\.)?(?:youtube\.com|youtu\.be|youtube-nocookie\.com)/""",
        RegexOption.IGNORE_CASE
    )

    private val VIDEO_ID_REGEX = Regex(
        """(?:[?&]v=|youtu\.be/|youtube\.com/(?:shorts|live|embed|v)/)([A-Za-z0-9_-]{11})"""
    )

    private val RES_HEIGHT_REGEX = Regex("""(\d{3,4})p""")
    private val CODEC_PARAM_REGEX = Regex("codecs=\"([^\"]+)\"")
    private val VISITOR_DATA_REGEX = Regex("\"visitorData\"\\s*:\\s*\"([^\"]+)\"")
    private val HLS_RES_REGEX = Regex("""RESOLUTION=(\d+)x(\d+)""")
    private val HLS_FPS_REGEX = Regex("""FRAME-RATE=([0-9.]+)""")
    private val HLS_BW_REGEX = Regex("""(?:AVERAGE-)?BANDWIDTH=(\d+)""")
    private val HLS_CODECS_REGEX = Regex("""CODECS="([^"]+)"""")
    private val hwSupportCache = ConcurrentHashMap<String, Boolean>()

    @Volatile
    private var cachedVisitorData: String? = null

    @Volatile
    private var cachedVisitorAtMs: Long = 0L

    fun isYouTubeUrl(raw: String): Boolean = HOST_REGEX.containsMatchIn(raw.trim())

    fun extractVideoId(url: String): String? =
        VIDEO_ID_REGEX.find(url)?.groupValues?.getOrNull(1)

    fun isOpusSupported(): Boolean {
        cachedOpusSupported?.let { return it }
        val ok = runCatching {
            MediaCodecUtil.getDecoderInfos(MimeTypes.AUDIO_OPUS, false, false).isNotEmpty()
        }.getOrDefault(true)
        cachedOpusSupported = ok
        return ok
    }

    fun warmUpAsync() {
        CompletableFuture.runAsync {
            runCatching { ensureInit() }
            runCatching { getOrFetchVisitorData(forceRefresh = false) }
        }
    }

    private fun ensureInit() {
        if (initialized) return
        synchronized(this) {
            if (!initialized) {
                NewPipe.init(HttpUrlConnectionDownloader, Localization.DEFAULT)
                initialized = true
            }
        }
    }

    private enum class InnertubeClient { ANDROID_VR, IOS, ANDROID }

    private data class InnertubeFormat(
        val url: String,
        val isVideo: Boolean,
        val isAudio: Boolean,
        val isMuxed: Boolean,
        val width: Int,
        val height: Int,
        val fps: Int,
        val bitrateBps: Int,
        val codecString: String,
        val mimeType: String,
        val explicitHdr: Boolean
    )

    private data class InnertubeResult(
        val title: String?,
        val isLive: Boolean,
        val hlsUrl: String?,
        val formats: List<InnertubeFormat>
    )

    fun resolve(rawUrl: String): YouTubeStreamResult {
        ensureInit()
        val normalized = rawUrl.trim().let { if (it.contains("://")) it else "https://$it" }
        val parsedId = extractVideoId(normalized)

        // Çoklu kaynak paralel çalışır:
        // 1) ANDROID_VR (8K 4320p, AV1, HDR, temiz URL)
        // 2) IOS (PO-token gerektirmeyen kararlı MP4/HLS akışlar ve canlı yayın)
        // 3) NewPipeExtractor (ek yedek ve metadata)
        val vrFuture: CompletableFuture<InnertubeResult?>? = parsedId?.let { id ->
            CompletableFuture.supplyAsync {
                runCatching { fetchInnertubeFormats(id, InnertubeClient.ANDROID_VR) }.getOrNull()
            }
        }
        val iosFuture: CompletableFuture<InnertubeResult?>? = parsedId?.let { id ->
            CompletableFuture.supplyAsync {
                runCatching { fetchInnertubeFormats(id, InnertubeClient.IOS) }.getOrNull()
            }
        }
        val newPipeFuture: CompletableFuture<StreamInfo?> = CompletableFuture.supplyAsync {
            runCatching { StreamInfo.getInfo(ServiceList.YouTube, normalized) }.getOrNull()
        }

        val vr = runCatching { vrFuture?.get(8, TimeUnit.SECONDS) }.getOrNull()
        val ios = runCatching { iosFuture?.get(8, TimeUnit.SECONDS) }.getOrNull()

        val innertubeHasLive = (vr?.isLive == true && !vr.hlsUrl.isNullOrBlank()) ||
            (ios?.isLive == true && !ios.hlsUrl.isNullOrBlank())
        val innertubeHasVod = (vr != null && vr.formats.any { it.isVideo } && vr.formats.any { it.isAudio }) ||
            (ios != null && ios.formats.any { it.isVideo } && (ios.formats.any { it.isAudio } || !ios.hlsUrl.isNullOrBlank()))

        // Innertube (ANDROID_VR / IOS) 0.3-0.6 sn içinde akışları verdiyse NewPipe'ı (3-6 sn) bekleme!
        val info = if (innertubeHasLive || innertubeHasVod) {
            val fast = runCatching {
                if (newPipeFuture.isDone) newPipeFuture.getNow(null) else null
            }.getOrNull()
            if (fast == null) newPipeFuture.cancel(true)
            fast
        } else {
            runCatching { newPipeFuture.get(12, TimeUnit.SECONDS) }.getOrNull()
        }

        // İlk üç kaynak da akış döndüremezse ANDROID client ile yedek deneme yap
        val androidFallback = if (
            parsedId != null &&
            (vr == null || vr.formats.isEmpty()) &&
            (ios == null || (ios.formats.isEmpty() && ios.hlsUrl.isNullOrBlank())) &&
            info == null
        ) {
            runCatching { fetchInnertubeFormats(parsedId, InnertubeClient.ANDROID) }.getOrNull()
        } else null

        if (
            info == null &&
            (vr == null || (vr.formats.isEmpty() && vr.hlsUrl.isNullOrBlank())) &&
            (ios == null || (ios.formats.isEmpty() && ios.hlsUrl.isNullOrBlank())) &&
            (androidFallback == null || (androidFallback.formats.isEmpty() && androidFallback.hlsUrl.isNullOrBlank()))
        ) {
            throw IllegalStateException("YouTube akış bilgisi alınamadı.")
        }

        val title = info?.name?.takeIf { it.isNotBlank() }
            ?: vr?.title?.takeIf { it.isNotBlank() }
            ?: ios?.title?.takeIf { it.isNotBlank() }
            ?: androidFallback?.title?.takeIf { it.isNotBlank() }
            ?: "YouTube Video"
        val videoId = info?.id?.takeIf { it.isNotBlank() }
            ?: parsedId
            ?: normalized.hashCode().toString()

        val hls = ios?.hlsUrl?.takeIf { it.isNotBlank() }
            ?: vr?.hlsUrl?.takeIf { it.isNotBlank() }
            ?: info?.hlsUrl?.takeIf { it.isNotBlank() }
            ?: androidFallback?.hlsUrl?.takeIf { it.isNotBlank() }

        val isLive = info?.streamType == StreamType.LIVE_STREAM ||
            info?.streamType == StreamType.AUDIO_LIVE_STREAM ||
            vr?.isLive == true ||
            ios?.isLive == true ||
            androidFallback?.isLive == true

        // CANLI YAYIN: Yalnızca HLS (HlsMediaSource) kullanılır.
        // Adaptif MP4/WebM veya chunked veri kaynağı canlı yayında donmaya/takılmaya yol açar.
        if (isLive && !hls.isNullOrBlank()) {
            val hlsQualities = parseHlsVariants(hls)
            val finalLive = if (hlsQualities.isNotEmpty()) {
                hlsQualities
            } else {
                listOf(
                    YouTubeQuality(
                        label = "Canlı · Otomatik (HLS)",
                        shortLabel = "Canlı HLS",
                        height = 1080,
                        fps = 60,
                        codec = "HLS",
                        bitrateBps = 0,
                        videoUrl = hls,
                        audioUrl = null,
                        isMuxed = true,
                        isHls = true,
                        isLive = true,
                        hwSupported = true
                    )
                )
            }
            return YouTubeStreamResult(title = title, qualities = finalLive, hlsUrl = hls, isLive = true)
        }

        val validAudio = info?.audioStreams.orEmpty()
            .filter { it.content.isNotBlank() && it.content.startsWith("http", ignoreCase = true) }

        val allInnertubeAudios = buildList {
            vr?.formats?.filter { it.isAudio && !it.isMuxed }?.let(::addAll)
            ios?.formats?.filter { it.isAudio && !it.isMuxed }?.let(::addAll)
            androidFallback?.formats?.filter { it.isAudio && !it.isMuxed }?.let(::addAll)
        }

        val bestM4aNewPipe = validAudio
            .filter { it.format?.name.orEmpty().uppercase(Locale.US) in setOf("M4A", "MP4A") }
            .maxByOrNull { it.averageBitrate }
        val bestOpusNewPipe = validAudio
            .filter {
                val fmt = it.format?.name.orEmpty().uppercase(Locale.US)
                val c = it.codec.orEmpty().lowercase(Locale.US)
                fmt in setOf("WEBMA_OPUS", "OPUS", "WEBM") || c.contains("opus")
            }
            .maxByOrNull { it.averageBitrate }
        val bestFallbackAudio = pickBestAudio(validAudio)

        val innertubeM4as = allInnertubeAudios
            .filter { it.mimeType.contains("mp4", ignoreCase = true) || it.codecString.contains("mp4a", ignoreCase = true) }
            .sortedByDescending { it.bitrateBps }
        val innertubeOpus = allInnertubeAudios
            .filter { it.mimeType.contains("webm", ignoreCase = true) || it.codecString.contains("opus", ignoreCase = true) }
            .sortedByDescending { it.bitrateBps }

        // Innertube ses URL'leri PO-token/imza hatası vermediği için birincil, NewPipe ses URL'leri yedek tutulur
        val m4aCandidates = (innertubeM4as.map { it.url } + listOfNotNull(bestM4aNewPipe?.content)).distinct()
        val opusCandidates = (innertubeOpus.map { it.url } + listOfNotNull(bestOpusNewPipe?.content)).distinct()

        val m4aUrl = m4aCandidates.firstOrNull()
        val m4aBps = innertubeM4as.firstOrNull()?.bitrateBps ?: bestM4aNewPipe?.averageBitrate?.coerceAtLeast(0) ?: 0
        val m4aKey = m4aUrl?.let { "yt:$videoId:a:m4a_$m4aBps" }

        val opusUrl = opusCandidates.firstOrNull()
        val opusBps = innertubeOpus.firstOrNull()?.bitrateBps ?: bestOpusNewPipe?.averageBitrate?.coerceAtLeast(0) ?: 0
        val opusKey = opusUrl?.let { "yt:$videoId:a:opus_$opusBps" }

        val defaultAudioUrl = m4aUrl ?: opusUrl ?: bestFallbackAudio?.content
        val allAudioFallbacks = (m4aCandidates + opusCandidates + listOfNotNull(bestFallbackAudio?.content))
            .distinct()
            .filter { it != defaultAudioUrl }
        val defaultAudioKey = m4aKey ?: opusKey ?: bestFallbackAudio?.let {
            "yt:$videoId:a:${it.format?.name.orEmpty()}_${it.averageBitrate.coerceAtLeast(0)}"
        }

        val byKey = LinkedHashMap<String, YouTubeQuality>()

        fun addAdaptiveQuality(
            h: Int,
            w: Int,
            fps: Int,
            codecName: String,
            hdrType: String,
            bps: Int,
            videoUrl: String
        ) {
            if (defaultAudioUrl == null || h <= 0) return
            val isDv = hdrType == "DV"
            val isHdr = hdrType == "HDR" || isDv
            val key = "${h}_${fps}_${codecName}_$hdrType"
            val existing = byKey[key]
            if (existing == null) {
                val hwOk = isHardwareSupportedFor(
                    codecName = codecName,
                    isDolbyVision = isDv,
                    width = w,
                    height = h,
                    fps = fps.coerceAtLeast(30)
                )
                byKey[key] = YouTubeQuality(
                    label = formatQualityLabel(h, fps, codecName, bps, hwOk, hdrType),
                    shortLabel = formatShortLabel(h, fps, codecName, hdrType),
                    height = h,
                    fps = fps,
                    codec = codecName,
                    bitrateBps = bps,
                    videoUrl = videoUrl,
                    audioUrl = defaultAudioUrl,
                    isMuxed = false,
                    hwSupported = hwOk,
                    isHdr = isHdr,
                    isDolbyVision = isDv,
                    videoCacheKey = "yt:$videoId:v:${h}_${fps}_${codecName}_${hdrType}_$bps",
                    audioCacheKey = defaultAudioKey,
                    opusAudioUrl = opusUrl,
                    opusAudioCacheKey = opusKey,
                    m4aAudioUrl = m4aUrl,
                    m4aAudioCacheKey = m4aKey,
                    fallbackAudioUrls = allAudioFallbacks
                )
            } else if (videoUrl != existing.videoUrl && videoUrl !in existing.fallbackVideoUrls) {
                byKey[key] = existing.copy(fallbackVideoUrls = existing.fallbackVideoUrls + videoUrl)
            }
        }

        // 1) Innertube adaptif akışları ÖNCELİKLİ ekle (ANDROID_VR -> IOS -> ANDROID)
        val innertubeAdaptiveSources = listOfNotNull(vr, ios, androidFallback)
        for (src in innertubeAdaptiveSources) {
            val videos = src.formats
                .filter { it.isVideo && !it.isMuxed && (it.height > 0 || it.width >= 3840) }
                .sortedWith(
                    compareByDescending<InnertubeFormat> { if (it.height > 0) it.height else (it.width * 9) / 16 }
                        .thenByDescending { it.fps }
                        .thenBy { codecSortOrder(readableCodec(it.codecString, null)) }
                        .thenByDescending { it.bitrateBps }
                )
            for (vf in videos) {
                val h = if (vf.height > 0) vf.height else (vf.width * 9) / 16
                val w = if (vf.width > 0) vf.width else (h * 16) / 9
                val fps = vf.fps.coerceAtLeast(24)
                val codecName = readableCodec(vf.codecString, null)
                val hdrType = detectHdrType(vf.codecString, explicitHdr = vf.explicitHdr)
                addAdaptiveQuality(h, w, fps, codecName, hdrType, vf.bitrateBps.coerceAtLeast(0), vf.url)
            }
        }

        // 2) NewPipeExtractor adaptif video-only akışlarını ekle (eksik çözünürlükler + yedek URL olarak)
        if (defaultAudioUrl != null && info != null) {
            val sortedVideoOnly = info.videoOnlyStreams
                .filter { it.content.isNotBlank() && it.content.startsWith("http", ignoreCase = true) }
                .sortedWith(
                    compareByDescending<VideoStream> { parseHeight(it.resolution) }
                        .thenByDescending { it.fps }
                        .thenBy { codecSortOrder(readableCodec(it.codec, it.format?.name)) }
                        .thenByDescending { it.bitrate }
                )
            for (vs in sortedVideoOnly) {
                val h = parseHeight(vs.resolution)
                if (h <= 0) continue
                val fps = vs.fps.coerceAtLeast(24)
                val codecName = readableCodec(vs.codec, vs.format?.name)
                val hdrType = detectHdrType(vs.codec, explicitHdr = false)
                addAdaptiveQuality(h, (h * 16) / 9, fps, codecName, hdrType, vs.bitrate.coerceAtLeast(0), vs.content)
            }
        }

        // 3) Muxed akışlar (Innertube + NewPipe 360p/720p): yedek olarak eklenir
        val innertubeMuxed = innertubeAdaptiveSources.flatMap { src ->
            src.formats.filter { it.isMuxed && it.height > 0 }
        }
        for (mf in innertubeMuxed) {
            val h = mf.height
            val w = if (mf.width > 0) mf.width else (h * 16) / 9
            val fps = mf.fps.coerceAtLeast(24)
            val codecName = readableCodec(mf.codecString, null)
            val hdrType = detectHdrType(mf.codecString, explicitHdr = mf.explicitHdr)
            val isDv = hdrType == "DV"
            val isHdr = hdrType == "HDR" || isDv
            val key = "${h}_${fps}_${codecName}_$hdrType"
            val existing = byKey[key]
            if (existing == null) {
                val bps = mf.bitrateBps.coerceAtLeast(0)
                val hwOk = isHardwareSupportedFor(codecName, isDv, w, h, fps.coerceAtLeast(30))
                byKey[key] = YouTubeQuality(
                    label = formatQualityLabel(h, fps, codecName, bps, hwOk, hdrType),
                    shortLabel = formatShortLabel(h, fps, codecName, hdrType),
                    height = h,
                    fps = fps,
                    codec = codecName,
                    bitrateBps = bps,
                    videoUrl = mf.url,
                    audioUrl = null,
                    isMuxed = true,
                    hwSupported = hwOk,
                    isHdr = isHdr,
                    isDolbyVision = isDv,
                    videoCacheKey = "yt:$videoId:m:${h}_${fps}_${codecName}_${hdrType}_$bps"
                )
            } else if (existing.isMuxed && mf.url != existing.videoUrl && mf.url !in existing.fallbackVideoUrls) {
                byKey[key] = existing.copy(fallbackVideoUrls = existing.fallbackVideoUrls + mf.url)
            }
        }

        if (info != null) {
            val sortedMuxed = info.videoStreams
                .filter { it.content.isNotBlank() && it.content.startsWith("http", ignoreCase = true) }
                .sortedWith(
                    compareByDescending<VideoStream> { parseHeight(it.resolution) }
                        .thenByDescending { it.fps }
                        .thenBy { codecSortOrder(readableCodec(it.codec, it.format?.name)) }
                        .thenByDescending { it.bitrate }
                )
            for (vs in sortedMuxed) {
                val h = parseHeight(vs.resolution)
                if (h <= 0) continue
                val fps = vs.fps.coerceAtLeast(24)
                val codecName = readableCodec(vs.codec, vs.format?.name)
                val hdrType = detectHdrType(vs.codec, explicitHdr = false)
                val isDv = hdrType == "DV"
                val isHdr = hdrType == "HDR" || isDv
                val key = "${h}_${fps}_${codecName}_$hdrType"
                val existing = byKey[key]
                if (existing == null) {
                    val bps = vs.bitrate.coerceAtLeast(0)
                    val hwOk = isHardwareSupportedFor(codecName, isDv, (h * 16) / 9, h, fps.coerceAtLeast(30))
                    byKey[key] = YouTubeQuality(
                        label = formatQualityLabel(h, fps, codecName, bps, hwOk, hdrType),
                        shortLabel = formatShortLabel(h, fps, codecName, hdrType),
                        height = h,
                        fps = fps,
                        codec = codecName,
                        bitrateBps = bps,
                        videoUrl = vs.content,
                        audioUrl = null,
                        isMuxed = true,
                        hwSupported = hwOk,
                        isHdr = isHdr,
                        isDolbyVision = isDv,
                        videoCacheKey = "yt:$videoId:m:${h}_${fps}_${codecName}_${hdrType}_$bps"
                    )
                } else if (existing.isMuxed && vs.content != existing.videoUrl && vs.content !in existing.fallbackVideoUrls) {
                    byKey[key] = existing.copy(fallbackVideoUrls = existing.fallbackVideoUrls + vs.content)
                }
            }
        }

        val list = byKey.values
            .sortedWith(
                compareByDescending<YouTubeQuality> { it.height }
                    .thenByDescending { it.fps }
                    .thenBy { codecSortOrder(it.codec) }
                    .thenBy { if (it.isHdr) 1 else 0 }
            )
            .toMutableList()

        if (list.isEmpty() && !hls.isNullOrBlank()) {
            val hlsList = parseHlsVariants(hls)
            if (hlsList.isNotEmpty()) {
                list.addAll(hlsList)
            } else {
                list.add(
                    YouTubeQuality(
                        label = "Otomatik (HLS)",
                        shortLabel = "Oto HLS",
                        height = 1080,
                        fps = 30,
                        codec = "HLS",
                        bitrateBps = 0,
                        videoUrl = hls,
                        audioUrl = null,
                        isMuxed = true,
                        isHls = true,
                        isLive = isLive,
                        hwSupported = true
                    )
                )
            }
        }

        if (list.isEmpty()) {
            throw IllegalStateException("Bu YouTube videosu için oynatılabilir akış bulunamadı.")
        }

        return YouTubeStreamResult(title = title, qualities = list, hlsUrl = hls, isLive = isLive)
    }

    private fun parseHlsVariants(masterUrl: String): List<YouTubeQuality> {
        val body = runCatching {
            val conn = (URL(masterUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000
                readTimeout = 8_000
                useCaches = false
                setRequestProperty("User-Agent", userAgentForStreamUrl(masterUrl))
            }
            try {
                if (conn.responseCode in 200..299) {
                    conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                } else null
            } finally {
                conn.disconnect()
            }
        }.getOrNull() ?: return emptyList()

        val lines = body.lines()
        val variants = ArrayList<YouTubeQuality>()
        val seen = HashSet<String>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i].trim()
            if (line.startsWith("#EXT-X-STREAM-INF:")) {
                val resMatch = HLS_RES_REGEX.find(line)
                val w = resMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                val h = resMatch?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 0
                val fps = HLS_FPS_REGEX.find(line)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.toInt()?.coerceAtLeast(24) ?: 30
                val bw = HLS_BW_REGEX.find(line)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                val codecs = HLS_CODECS_REGEX.find(line)?.groupValues?.getOrNull(1)
                val codecName = readableCodec(codecs, null).let { if (it == "VIDEO") "H.264" else it }
                var nextIdx = i + 1
                var variantUrl: String? = null
                while (nextIdx < lines.size) {
                    val candidate = lines[nextIdx].trim()
                    if (candidate.isNotBlank() && !candidate.startsWith("#")) {
                        variantUrl = candidate
                        break
                    }
                    nextIdx++
                }
                if (h > 0 && !variantUrl.isNullOrBlank()) {
                    val absUrl = runCatching { URL(URL(masterUrl), variantUrl).toString() }.getOrDefault(variantUrl)
                    val key = "${h}_${fps}_$codecName"
                    if (seen.add(key)) {
                        val hwOk = isHardwareSupportedFor(codecName, false, if (w > 0) w else (h * 16) / 9, h, fps)
                        variants.add(
                            YouTubeQuality(
                                label = formatQualityLabel(h, fps, codecName, bw, hwOk, "SDR"),
                                shortLabel = formatShortLabel(h, fps, codecName, "SDR"),
                                height = h,
                                fps = fps,
                                codec = codecName,
                                bitrateBps = bw,
                                videoUrl = absUrl,
                                audioUrl = null,
                                isMuxed = true,
                                isHls = true,
                                isLive = true,
                                hwSupported = hwOk
                            )
                        )
                    }
                }
                i = nextIdx
            }
            i++
        }
        val sorted = variants.sortedWith(
            compareByDescending<YouTubeQuality> { it.height }
                .thenByDescending { it.fps }
                .thenBy { codecSortOrder(it.codec) }
        ).toMutableList()
        if (sorted.isNotEmpty()) {
            sorted.add(
                0,
                YouTubeQuality(
                    label = "Otomatik (HLS)",
                    shortLabel = "Oto HLS",
                    height = sorted.first().height,
                    fps = sorted.first().fps,
                    codec = "HLS",
                    bitrateBps = 0,
                    videoUrl = masterUrl,
                    audioUrl = null,
                    isMuxed = true,
                    isHls = true,
                    isLive = true,
                    hwSupported = true
                )
            )
        }
        return sorted
    }

    private fun getOrFetchVisitorData(forceRefresh: Boolean = false): String? {
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            val cached = cachedVisitorData
            if (!cached.isNullOrBlank() && now - cachedVisitorAtMs < 3_600_000L) {
                return cached
            }
        }
        val fromEndpoint = runCatching {
            val u = URL("https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false")
            val c = (u.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 5_000
                readTimeout = 7_000
                useCaches = false
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", ANDROID_VR_UA)
                setRequestProperty("X-YouTube-Client-Name", "28")
                setRequestProperty("X-YouTube-Client-Version", "1.65.10")
                setRequestProperty("Connection", "close")
            }
            try {
                val payload = """{"context":{"client":{"clientName":"ANDROID_VR","clientVersion":"1.65.10","deviceMake":"Oculus","deviceModel":"Quest 3","androidSdkVersion":32,"osName":"Android","osVersion":"12L","hl":"en","gl":"US"}}}"""
                c.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                if (c.responseCode in 200..299) {
                    val txt = c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    JSONObject(txt).optJSONObject("responseContext")?.optString("visitorData")?.takeIf { it.isNotBlank() }
                } else null
            } finally {
                c.disconnect()
            }
        }.getOrNull()

        val resolved = fromEndpoint ?: runCatching {
            val u = URL("https://www.youtube.com/sw.js_data")
            val c = (u.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5_000
                readTimeout = 7_000
                useCaches = false
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Connection", "close")
            }
            try {
                if (c.responseCode in 200..299) {
                    val txt = c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    VISITOR_DATA_REGEX.find(txt)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
                } else null
            } finally {
                c.disconnect()
            }
        }.getOrNull()

        if (!resolved.isNullOrBlank()) {
            cachedVisitorData = resolved
            cachedVisitorAtMs = now
        }
        return resolved
    }

    private fun fetchInnertubeFormats(
        videoId: String,
        client: InnertubeClient,
        forceRefreshVisitor: Boolean = false
    ): InnertubeResult? {
        val visitorData = getOrFetchVisitorData(forceRefreshVisitor)
        val url = URL("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
        val (ua, clientIdHeader, clientVersion, clientJson) = when (client) {
            InnertubeClient.ANDROID_VR -> arrayOf(
                ANDROID_VR_UA,
                "28",
                "1.65.10",
                """"clientName":"ANDROID_VR","clientVersion":"1.65.10","deviceMake":"Oculus","deviceModel":"Quest 3","androidSdkVersion":32,"osName":"Android","osVersion":"12L","hl":"en","gl":"US""""
            )
            InnertubeClient.IOS -> arrayOf(
                IOS_UA,
                "5",
                "19.45.4",
                """"clientName":"IOS","clientVersion":"19.45.4","deviceMake":"Apple","deviceModel":"iPhone16,2","osName":"iPhone","osVersion":"18.1.0.22B83","hl":"en","gl":"US""""
            )
            InnertubeClient.ANDROID -> arrayOf(
                ANDROID_UA,
                "3",
                "19.44.38",
                """"clientName":"ANDROID","clientVersion":"19.44.38","androidSdkVersion":34,"osName":"Android","osVersion":"14","hl":"en","gl":"US""""
            )
        }
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 7_000
            readTimeout = 9_000
            useCaches = false
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("User-Agent", ua)
            setRequestProperty("X-YouTube-Client-Name", clientIdHeader)
            setRequestProperty("X-YouTube-Client-Version", clientVersion)
            if (!visitorData.isNullOrBlank()) {
                setRequestProperty("X-Goog-Visitor-Id", visitorData)
            }
            setRequestProperty("Connection", "close")
        }
        val visitorField = if (!visitorData.isNullOrBlank()) ",\"visitorData\":" + JSONObject.quote(visitorData) else ""
        val body = """{"context":{"client":{$clientJson$visitorField}},"videoId":"$videoId","contentCheckOk":true,"racyCheckOk":true}"""
        return try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return null
            val raw = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(raw)
            val videoDetails = json.optJSONObject("videoDetails")
            val title = videoDetails?.optString("title")
            val isLive = videoDetails?.optBoolean("isLiveContent", false) == true &&
                videoDetails.optBoolean("isLive", true)
            val streamingData = json.optJSONObject("streamingData")
            if (streamingData == null) {
                if (!forceRefreshVisitor) return fetchInnertubeFormats(videoId, client, forceRefreshVisitor = true)
                return InnertubeResult(title, isLive, null, emptyList())
            }
            val hlsManifestUrl = streamingData.optString("hlsManifestUrl").takeIf { it.isNotBlank() }
            val list = ArrayList<InnertubeFormat>()

            fun parseArray(arr: org.json.JSONArray?, isMuxed: Boolean) {
                if (arr == null) return
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val streamUrl = obj.optString("url")
                    if (streamUrl.isBlank() || !streamUrl.startsWith("http", ignoreCase = true)) continue
                    val mimeType = obj.optString("mimeType")
                    val isVideo = mimeType.startsWith("video/", ignoreCase = true)
                    val isAudio = mimeType.startsWith("audio/", ignoreCase = true)
                    if (!isVideo && !isAudio) continue
                    val codecStr = CODEC_PARAM_REGEX.find(mimeType)?.groupValues?.getOrNull(1).orEmpty()
                    val width = obj.optInt("width", 0)
                    val height = obj.optInt("height", 0)
                    val fps = obj.optInt("fps", 30)
                    val bitrate = obj.optInt("averageBitrate", 0).takeIf { it > 0 } ?: obj.optInt("bitrate", 0)
                    val transfer = obj.optJSONObject("colorInfo")?.optString("transferCharacteristics").orEmpty()
                    val explicitHdr = transfer.contains("SMPTEST2084", ignoreCase = true) ||
                        transfer.contains("ARIB_STD_B67", ignoreCase = true) ||
                        transfer.contains("HLG", ignoreCase = true) ||
                        transfer.contains("PQ", ignoreCase = true)
                    list.add(
                        InnertubeFormat(
                            url = streamUrl,
                            isVideo = isVideo,
                            isAudio = isAudio,
                            isMuxed = isMuxed,
                            width = width,
                            height = height,
                            fps = fps,
                            bitrateBps = bitrate,
                            codecString = codecStr,
                            mimeType = mimeType,
                            explicitHdr = explicitHdr
                        )
                    )
                }
            }

            parseArray(streamingData.optJSONArray("adaptiveFormats"), isMuxed = false)
            parseArray(streamingData.optJSONArray("formats"), isMuxed = true)

            InnertubeResult(
                title = title,
                isLive = isLive || (hlsManifestUrl != null && list.isEmpty()),
                hlsUrl = hlsManifestUrl,
                formats = list
            )
        } finally {
            conn.disconnect()
        }
    }

    fun pickDefaultQuality(
        qualities: List<YouTubeQuality>,
        hdrPref: YouTubeHdrPreference = YouTubeHdrPreference.AUTO
    ): YouTubeQuality {
        val hlsAuto = qualities.firstOrNull { it.isLive && it.isHls && it.codec == "HLS" }
        if (hlsAuto != null) return hlsAuto
        val hwHd = qualities.filter { it.hwSupported && it.height in 720..1080 }
        val pool = when (hdrPref) {
            YouTubeHdrPreference.SDR -> hwHd.filter { !it.isHdr }.ifEmpty { hwHd }
            YouTubeHdrPreference.HDR -> hwHd.filter { it.isHdr }.ifEmpty { hwHd }
            YouTubeHdrPreference.AUTO -> hwHd.filter { !it.isHdr }.ifEmpty { hwHd }
        }
        return pool.firstOrNull { it.codec == "H.264" || it.codec == "VP9" }
            ?: pool.firstOrNull()
            ?: qualities.firstOrNull { it.hwSupported && it.height <= 1080 && (hdrPref != YouTubeHdrPreference.SDR || !it.isHdr) }
            ?: qualities.firstOrNull { it.hwSupported && it.height <= 1080 }
            ?: qualities.firstOrNull { it.hwSupported }
            ?: qualities.firstOrNull { it.height in 720..1080 }
            ?: qualities.first()
    }

    private fun detectHdrType(rawCodec: String?, explicitHdr: Boolean): String {
        val c = rawCodec?.lowercase(Locale.US).orEmpty()
        if (c.startsWith("dvh1") || c.startsWith("dvhe") || c.startsWith("dav1")) {
            return "DV"
        }
        if (explicitHdr) return "HDR"
        if (c.isBlank()) return "SDR"
        if (c.startsWith("vp09.02") || c.startsWith("vp9.2")) {
            return "HDR"
        }
        if (c.startsWith("hev1.2") || c.startsWith("hvc1.2")) {
            return "HDR"
        }
        if (c.startsWith("av01") && (c.contains(".10.") || c.contains(".09.16.") || c.contains(".09.18."))) {
            return "HDR"
        }
        return "SDR"
    }

    private fun isHardwareSupportedFor(
        codecName: String,
        isDolbyVision: Boolean,
        width: Int,
        height: Int,
        fps: Int
    ): Boolean {
        val mime = when {
            isDolbyVision -> MimeTypes.VIDEO_DOLBY_VISION
            codecName == "AV1" -> MimeTypes.VIDEO_AV1
            codecName == "VP9" -> MimeTypes.VIDEO_VP9
            codecName == "HEVC" -> MimeTypes.VIDEO_H265
            codecName == "H.264" -> MimeTypes.VIDEO_H264
            codecName == "VP8" -> MimeTypes.VIDEO_VP8
            else -> return true
        }
        val key = "$mime|${width}x$height@$fps"
        hwSupportCache[key]?.let { return it }
        val supported = runCatching {
            val infos = MediaCodecUtil.getDecoderInfos(mime, false, false)
            infos.any { info ->
                val lower = info.name.lowercase(Locale.US)
                val isHw = info.hardwareAccelerated &&
                    !info.softwareOnly &&
                    !lower.startsWith("omx.google.") &&
                    !lower.startsWith("c2.android.") &&
                    !lower.contains(".sw.")
                if (!isHw) return@any false
                val vc = info.capabilities?.videoCapabilities
                vc == null || vc.areSizeAndRateSupported(width, height, fps.toDouble())
            }
        }.getOrDefault(true)
        hwSupportCache[key] = supported
        return supported
    }

    private fun pickBestAudio(streams: List<AudioStream>): AudioStream? {
        return streams
            .filter { it.content.isNotBlank() && it.content.startsWith("http", ignoreCase = true) }
            .sortedWith(
                compareBy<AudioStream> { audioFormatPriority(it.format?.name) }
                    .thenByDescending { it.averageBitrate }
            )
            .firstOrNull()
    }

    private fun parseHeight(res: String?): Int {
        if (res.isNullOrBlank()) return 0
        val lower = res.lowercase(Locale.US)
        if (lower.contains("8k")) return 4320
        val m = RES_HEIGHT_REGEX.find(lower)
        return m?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: res.filter { it.isDigit() }.toIntOrNull()
            ?: 0
    }

    private fun readableCodec(rawCodec: String?, formatName: String?): String {
        val c = rawCodec?.lowercase(Locale.US).orEmpty()
        return when {
            c.startsWith("dvh1") || c.startsWith("dvhe") || c.startsWith("dav1") -> "Dolby Vision"
            c.startsWith("av01") || c.contains("av1") -> "AV1"
            c.startsWith("vp09") || c.startsWith("vp9") || c.contains("vp9") -> "VP9"
            c.startsWith("vp8") -> "VP8"
            c.startsWith("avc") || c.contains("h264") -> "H.264"
            c.startsWith("hev") || c.startsWith("hvc") || c.contains("hevc") -> "HEVC"
            formatName?.equals("MPEG_4", ignoreCase = true) == true -> "H.264"
            formatName?.equals("WEBM", ignoreCase = true) == true -> "VP9"
            c.isNotBlank() -> c.substringBefore('.').uppercase(Locale.US)
            else -> formatName?.uppercase(Locale.US) ?: "Video"
        }
    }

    private fun codecSortOrder(codec: String): Int = when (codec) {
        "Dolby Vision" -> 0
        "AV1" -> 1
        "VP9" -> 2
        "HEVC" -> 3
        "H.264" -> 4
        else -> 5
    }

    private fun formatQualityLabel(
        height: Int,
        fps: Int,
        codec: String,
        bitrateBps: Int,
        hwSupported: Boolean,
        hdrType: String
    ): String {
        val base = when {
            height >= 4320 -> "8K (4320p)"
            height >= 2160 -> "4K (2160p)"
            height >= 1440 -> "2K (1440p)"
            else -> "${height}p"
        }
        val fpsPart = if (fps >= 50) " ${fps}fps" else ""
        val hdrPart = when (hdrType) {
            "DV" -> if (codec == "Dolby Vision") "" else " · DV"
            "HDR" -> " · HDR"
            else -> ""
        }
        val bitratePart = if (bitrateBps > 0) {
            val mbps = bitrateBps / 1_000_000.0
            if (mbps >= 0.1) String.format(Locale.US, " · %.1f Mbps", mbps)
            else " · ${bitrateBps / 1000} kbps"
        } else ""
        val cpuPart = if (!hwSupported) " · CPU" else ""
        return "$base$fpsPart · $codec$hdrPart$bitratePart$cpuPart"
    }

    private fun formatShortLabel(height: Int, fps: Int, codec: String, hdrType: String): String {
        val base = when {
            height >= 4320 -> "8K"
            height >= 2160 -> "4K"
            height >= 1440 -> "2K"
            else -> "${height}p"
        }
        val fpsPart = if (fps >= 50) "$fps" else ""
        val hdrPart = if (hdrType == "HDR") " HDR" else ""
        return "$base$fpsPart $codec$hdrPart"
    }

    private fun audioFormatPriority(fmtName: String?): Int = when (fmtName?.uppercase(Locale.US)) {
        "M4A", "MP4A" -> 0
        "WEBMA_OPUS", "WEBM", "OPUS" -> 1
        else -> 2
    }

    private object HttpUrlConnectionDownloader : Downloader() {
        override fun execute(request: Request): Response {
            val url = URL(request.url())
            val conn = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 8_000
                readTimeout = 10_000
                useCaches = false
                requestMethod = request.httpMethod()
                setRequestProperty("User-Agent", USER_AGENT)
                for ((key, values) in request.headers()) {
                    for (v in values) {
                        addRequestProperty(key, v)
                    }
                }
            }

            try {
                val payload = request.dataToSend()
                if (payload != null && payload.isNotEmpty()) {
                    conn.doOutput = true
                    conn.outputStream.use { it.write(payload) }
                }

                val code = conn.responseCode
                val msg = conn.responseMessage ?: ""
                val stream = if (code in 200..399) conn.inputStream else conn.errorStream
                val bodyBytes = if (stream != null) {
                    stream.use { input ->
                        val bos = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        while (true) {
                            val r = input.read(buf)
                            if (r < 0) break
                            bos.write(buf, 0, r)
                        }
                        bos.toByteArray()
                    }
                } else {
                    ByteArray(0)
                }

                val headers = LinkedHashMap<String, MutableList<String>>()
                for ((k, v) in conn.headerFields) {
                    if (k != null && v != null) {
                        headers[k] = v.toMutableList()
                    }
                }

                return Response(
                    code,
                    msg,
                    headers,
                    String(bodyBytes, Charsets.UTF_8),
                    conn.url.toString()
                )
            } finally {
                conn.disconnect()
            }
        }
    }
}

/**
 * ÇİFT TAMPONLU PARALEL ÖN-GETİRMELİ YOUTUBE AKIŞ KAYNAĞI:
 * - İlk parça (N) doğrudan akıtılır -> sarma sonrası ilk bayt 0 ms gecikmeyle gelir.
 * - Aynı anda arka planda bir sonraki parça (N+1) paralel indirilir -> 8K yüksek bitrate
 *   akışlarda bile parça araları boş kalmaz, ileri/geri sarmada 416 hatası güvenle EOF sayılır.
 */
class YouTubeChunkedDataSource private constructor(
    private val upstreamFactory: HttpDataSource.Factory,
    private val chunkSizeBytes: Long
) : DataSource {

    class Factory(
        private val upstreamFactory: HttpDataSource.Factory,
        private val chunkSizeBytes: Long = DEFAULT_VIDEO_CHUNK_SIZE
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            YouTubeChunkedDataSource(upstreamFactory, chunkSizeBytes)
    }

    companion object {
        const val DEFAULT_VIDEO_CHUNK_SIZE = 3L * 1024L * 1024L // 3 MB paralel parça
        const val DEFAULT_AUDIO_CHUNK_SIZE = 512L * 1024L       // 512 KB
        private const val MAX_PARALLEL_PREFETCH = 2
        private val CONTENT_RANGE_TOTAL = Regex("""/(\d+)$""")
        private val prefetchPool: ExecutorService = Executors.newCachedThreadPool { r ->
            Thread(r, "YtPrefetch").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY + 1
            }
        }
    }

    private data class PrefetchedChunk(
        val startPos: Long,
        val bytes: ByteArray,
        val reachedEof: Boolean
    )

    private data class PrefetchSlot(
        val startPos: Long,
        val reqLen: Long,
        val future: Future<PrefetchedChunk?>
    )

    private val upstream: HttpDataSource = upstreamFactory.createDataSource()
    private var baseSpec: DataSpec? = null
    private var currentPos: Long = 0L
    private var totalRemaining: Long = C.LENGTH_UNSET.toLong()
    private var currentChunkRemaining: Long = 0L
    private var upstreamOpened = false

    private var activeBuffer: ByteArray? = null
    private var activeBufferOffset: Int = 0
    private var activeBufferLen: Int = 0
    private val prefetchQueue = ArrayDeque<PrefetchSlot>(MAX_PARALLEL_PREFETCH)

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    @Throws(IOException::class)
    override fun open(dataSpec: DataSpec): Long {
        closeUpstreamQuietly()
        cancelAllPrefetches()
        activeBuffer = null
        activeBufferOffset = 0
        activeBufferLen = 0

        baseSpec = dataSpec
        currentPos = dataSpec.position
        totalRemaining = dataSpec.length
        currentChunkRemaining = 0L

        val initialLen = openNextChunk(isInitial = true)
        fillPrefetchQueue(currentPos + currentChunkRemaining)
        return initialLen
    }

    private fun fillPrefetchQueue(startFromPos: Long) {
        if (chunkSizeBytes < 1024L * 1024L) return
        val spec = baseSpec ?: return
        val streamEnd = if (totalRemaining != C.LENGTH_UNSET.toLong()) currentPos + totalRemaining else Long.MAX_VALUE
        var nextPos = if (prefetchQueue.isEmpty()) startFromPos else {
            val last = prefetchQueue.last()
            last.startPos + last.reqLen
        }
        while (prefetchQueue.size < MAX_PARALLEL_PREFETCH && nextPos < streamEnd) {
            val rem = if (streamEnd == Long.MAX_VALUE) chunkSizeBytes else (streamEnd - nextPos)
            if (rem <= 0L) break
            val reqLen = minOf(chunkSizeBytes, rem)
            val slotPos = nextPos
            val chunkSpec = spec.buildUpon()
                .setPosition(slotPos)
                .setLength(reqLen)
                .build()
            val fut = prefetchPool.submit<PrefetchedChunk?> {
                val ds = upstreamFactory.createDataSource()
                try {
                    val len = ds.open(chunkSpec)
                    val expected = if (len != C.LENGTH_UNSET.toLong()) len.toInt().coerceAtMost(reqLen.toInt()) else reqLen.toInt()
                    val out = ByteArray(expected)
                    var off = 0
                    var eof = false
                    while (off < expected && !Thread.currentThread().isInterrupted) {
                        val n = ds.read(out, off, expected - off)
                        if (n == C.RESULT_END_OF_INPUT) {
                            eof = true
                            break
                        }
                        if (n > 0) off += n
                    }
                    val finalBytes = if (off == out.size) out else out.copyOf(off)
                    PrefetchedChunk(slotPos, finalBytes, eof && off < expected)
                } catch (_: Throwable) {
                    null
                } finally {
                    try { ds.close() } catch (_: Throwable) {}
                }
            }
            prefetchQueue.addLast(PrefetchSlot(slotPos, reqLen, fut))
            nextPos += reqLen
        }
    }

    private fun cancelAllPrefetches() {
        while (prefetchQueue.isNotEmpty()) {
            prefetchQueue.removeFirst().future.cancel(true)
        }
    }

    @Throws(IOException::class)
    private fun openNextChunk(isInitial: Boolean): Long {
        val spec = baseSpec ?: throw IOException("DataSpec missing")
        val reqLen = if (totalRemaining != C.LENGTH_UNSET.toLong()) {
            minOf(chunkSizeBytes, totalRemaining)
        } else {
            chunkSizeBytes
        }
        if (reqLen <= 0L) return 0L

        val chunkSpec = spec.buildUpon()
            .setPosition(currentPos)
            .setLength(reqLen)
            .build()

        var returnedLen: Long = 0L
        var attempt = 0
        while (true) {
            try {
                returnedLen = upstream.open(chunkSpec)
                break
            } catch (e: HttpDataSource.InvalidResponseCodeException) {
                closeUpstreamQuietly()
                // İleri/geri sarma sonrası dosya sonuna denk gelen 416 hatasını temiz EOF olarak karşıla
                if (e.responseCode == 416 && (!isInitial || currentPos > 0L)) {
                    currentChunkRemaining = 0L
                    totalRemaining = 0L
                    return 0L
                }
                if (e.responseCode in setOf(401, 403, 404, 410, 416) || attempt >= 1) {
                    throw e
                }
                attempt++
            } catch (e: IOException) {
                closeUpstreamQuietly()
                if (attempt >= 1) throw e
                attempt++
            }
        }
        upstreamOpened = true

        currentChunkRemaining = if (returnedLen != C.LENGTH_UNSET.toLong()) returnedLen else reqLen

        if (totalRemaining == C.LENGTH_UNSET.toLong()) {
            val contentRange = upstream.responseHeaders.entries
                .firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }
                ?.value?.firstOrNull()
            val totalSize = contentRange?.let { CONTENT_RANGE_TOTAL.find(it)?.groupValues?.getOrNull(1)?.toLongOrNull() }
            if (totalSize != null && totalSize > currentPos) {
                totalRemaining = totalSize - currentPos
            }
        }

        return if (isInitial) totalRemaining else currentChunkRemaining
    }

    @Throws(IOException::class)
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (totalRemaining == 0L) return C.RESULT_END_OF_INPUT

        while (true) {
            val ab = activeBuffer
            if (ab != null && activeBufferOffset < activeBufferLen) {
                val avail = activeBufferLen - activeBufferOffset
                val toCopy = minOf(length, avail)
                System.arraycopy(ab, activeBufferOffset, buffer, offset, toCopy)
                activeBufferOffset += toCopy
                currentPos += toCopy
                if (totalRemaining > 0L) totalRemaining -= toCopy
                if (activeBufferOffset >= activeBufferLen) {
                    activeBuffer = null
                    activeBufferOffset = 0
                    activeBufferLen = 0
                }
                return toCopy
            }

            if (currentChunkRemaining == 0L) {
                closeUpstreamQuietly()
                if (totalRemaining == 0L) return C.RESULT_END_OF_INPUT

                while (prefetchQueue.isNotEmpty() && prefetchQueue.first().startPos < currentPos) {
                    prefetchQueue.removeFirst().future.cancel(true)
                }
                val head = if (prefetchQueue.isNotEmpty() && prefetchQueue.first().startPos == currentPos) {
                    prefetchQueue.removeFirst()
                } else null

                if (head != null) {
                    val prefetched = runCatching { head.future.get() }.getOrNull()
                    if (prefetched != null && prefetched.bytes.isNotEmpty()) {
                        activeBuffer = prefetched.bytes
                        activeBufferOffset = 0
                        activeBufferLen = prefetched.bytes.size
                        currentChunkRemaining = 0L
                        if (!prefetched.reachedEof) {
                            fillPrefetchQueue(currentPos + prefetched.bytes.size)
                        } else {
                            cancelAllPrefetches()
                        }
                        continue
                    }
                }

                val nextLen = openNextChunk(isInitial = false)
                if (nextLen == 0L) return C.RESULT_END_OF_INPUT
                fillPrefetchQueue(currentPos + currentChunkRemaining)
            }

            val toRead = if (currentChunkRemaining > 0L) {
                minOf(length.toLong(), currentChunkRemaining).toInt()
            } else {
                length
            }
            val n = try {
                upstream.read(buffer, offset, toRead)
            } catch (e: IOException) {
                closeUpstreamQuietly()
                val reopened = runCatching { openNextChunk(isInitial = false) }.getOrElse { throw e }
                if (reopened == 0L) return C.RESULT_END_OF_INPUT
                continue
            }
            if (n == C.RESULT_END_OF_INPUT) {
                closeUpstreamQuietly()
                if (currentChunkRemaining > 0L && totalRemaining == C.LENGTH_UNSET.toLong()) {
                    totalRemaining = 0L
                    return C.RESULT_END_OF_INPUT
                }
                currentChunkRemaining = 0L
                continue
            }
            if (n > 0) {
                currentPos += n
                if (currentChunkRemaining > 0L) currentChunkRemaining -= n
                if (totalRemaining > 0L) totalRemaining -= n
            }
            return n
        }
    }

    override fun getUri(): Uri? = upstream.uri ?: baseSpec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        cancelAllPrefetches()
        closeUpstreamQuietly()
        activeBuffer = null
        activeBufferOffset = 0
        activeBufferLen = 0
        baseSpec = null
        currentChunkRemaining = 0L
        totalRemaining = C.LENGTH_UNSET.toLong()
    }

    private fun closeUpstreamQuietly() {
        if (upstreamOpened) {
            upstreamOpened = false
            try {
                upstream.close()
            } catch (_: IOException) {
            }
        }
    }
}
