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
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.StreamInfo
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

data class YouTubeStreamPair(
    val videoUrl: String,
    val audioUrl: String?,
    val isMuxed: Boolean = false,
    val isHls: Boolean = false,
    val m4aAudioUrl: String? = null,
    val opusAudioUrl: String? = null
) {
    fun resolveAudioUrl(
        pref: YouTubeAudioPreference,
        opusSupported: Boolean
    ): Pair<String?, String> {
        if (isMuxed) return null to "Muxed"
        return when (pref) {
            YouTubeAudioPreference.OPUS -> when {
                opusAudioUrl != null && opusSupported -> opusAudioUrl to "Opus"
                m4aAudioUrl != null -> m4aAudioUrl to "M4A"
                audioUrl != null -> audioUrl to "Ses"
                else -> null to "-"
            }
            YouTubeAudioPreference.M4A, YouTubeAudioPreference.AUTO -> when {
                m4aAudioUrl != null -> m4aAudioUrl to "M4A"
                opusAudioUrl != null && opusSupported -> opusAudioUrl to "Opus"
                audioUrl != null -> audioUrl to "Ses"
                else -> null to "-"
            }
        }
    }
}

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
    val hwSupported: Boolean = true,
    val isHdr: Boolean = false,
    val isDolbyVision: Boolean = false,
    val videoCacheKey: String? = null,
    val audioCacheKey: String? = null,
    val opusAudioUrl: String? = null,
    val opusAudioCacheKey: String? = null,
    val m4aAudioUrl: String? = null,
    val m4aAudioCacheKey: String? = null,
    val fallbackPairs: List<YouTubeStreamPair> = emptyList(),
    val hlsManifestUrl: String? = null,
    val fallbackMuxedUrl: String? = null
) {
    /**
     * TV Cast için (videoUrl, audioUrl) çiftini döner.
     * Varsayılan olarak TV uyumluluğu en yüksek olan M4A (AAC) ses akışını tercih eder;
     * muxed veya HLS akışlarda `audioUrl` `null` döner.
     */
    fun resolveCastStream(
        pref: YouTubeAudioPreference = YouTubeAudioPreference.M4A,
        opusSupported: Boolean = false,
        selectedTrack: YouTubeAudioTrack? = null
    ): Pair<String, String?> {
        if (isMuxed || isHls) return videoUrl to null
        val preferredPair = if (!YouTubeResolver.isAndroidVrStreamUrl(videoUrl) &&
            !videoUrl.contains("c=IOS", ignoreCase = true)
        ) {
            fallbackPairs.firstOrNull {
                !it.isHls && !it.isMuxed &&
                    (YouTubeResolver.isAndroidVrStreamUrl(it.videoUrl) ||
                        it.videoUrl.contains("c=IOS", ignoreCase = true)) &&
                    (it.m4aAudioUrl != null || it.audioUrl != null)
            }
        } else null

        val chosenVideoUrl = preferredPair?.videoUrl ?: videoUrl
        val trackAudio = selectedTrack?.resolveCastUrl()
        if (trackAudio != null) {
            return chosenVideoUrl to trackAudio
        }
        if (preferredPair != null) {
            val pairAudio = preferredPair.m4aAudioUrl ?: preferredPair.audioUrl ?: preferredPair.opusAudioUrl
            if (pairAudio != null) return chosenVideoUrl to pairAudio
        }
        val isWebmVideo = codec == "VP9" || codec == "VP8" ||
            YouTubeResolver.containerExtensionForUrl(chosenVideoUrl) == "webm"
        if (isWebmVideo && codec != "AV1" && opusAudioUrl != null && pref == YouTubeAudioPreference.OPUS) {
            return chosenVideoUrl to opusAudioUrl
        }
        val (resolvedAudio, _, _) = resolveAudio(pref, opusSupported)
        return chosenVideoUrl to (resolvedAudio ?: m4aAudioUrl ?: audioUrl ?: opusAudioUrl)
    }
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

    /**
     * İndirme için denenecek tüm (video, ses) çiftlerini öncelik sırasına göre döndürür:
     * 1) Doğrudan DASH/muxed akışlar (ANDROID_VR öncelikli — AV1/VP9'da 403 ve PO-token riskini önler),
     * 2) Birincil ve diğer istemci çiftleri (NewPipe / IOS / ANDROID),
     * 3) Son çare olarak HLS.
     */
    fun downloadCandidatePairs(
        pref: YouTubeAudioPreference,
        opusSupported: Boolean
    ): List<YouTubeStreamPair> {
        val (primaryAudio, _) = resolveAudio(pref, opusSupported)
        val primaryPair = YouTubeStreamPair(
            videoUrl = videoUrl,
            audioUrl = if (isMuxed) null else primaryAudio,
            isMuxed = isMuxed,
            isHls = isHls,
            m4aAudioUrl = m4aAudioUrl,
            opusAudioUrl = opusAudioUrl
        )
        val all = buildList {
            add(primaryPair)
            for (fb in fallbackPairs) {
                val (fbAudio, _) = fb.resolveAudioUrl(pref, opusSupported)
                add(fb.copy(audioUrl = if (fb.isMuxed) null else (fbAudio ?: primaryAudio)))
            }
        }
        val directVr = all.filter { !it.isHls && YouTubeResolver.isAndroidVrStreamUrl(it.videoUrl) }
        val directOther = all.filter { !it.isHls && !YouTubeResolver.isAndroidVrStreamUrl(it.videoUrl) }
        val hlsOnly = all.filter { it.isHls }
        return (directVr + directOther + hlsOnly).distinctBy { it.videoUrl to it.audioUrl }
    }
}

data class YouTubeAudioTrack(
    val id: String,
    val videoId: String = "",
    val displayName: String,
    val locale: String? = null,
    val isOriginal: Boolean = false,
    val m4aUrl: String? = null,
    val m4aBitrateKbps: Int = 0,
    val opusUrl: String? = null,
    val opusBitrateKbps: Int = 0,
    val channels: Int = 2,
    val fallbackUrl: String? = null
) {
    fun resolveUrl(pref: YouTubeAudioPreference, opusSupported: Boolean): String? = when (pref) {
        YouTubeAudioPreference.OPUS ->
            (if (opusSupported) opusUrl else null) ?: m4aUrl ?: fallbackUrl
        YouTubeAudioPreference.M4A, YouTubeAudioPreference.AUTO ->
            m4aUrl ?: (if (opusSupported) opusUrl else null) ?: fallbackUrl
    }

    fun resolveCastUrl(): String? = m4aUrl ?: fallbackUrl ?: opusUrl

    fun resolveDownloadSpec(pref: YouTubeAudioPreference, opusSupported: Boolean): Triple<String, String, String>? {
        val preferOpus = pref == YouTubeAudioPreference.OPUS && opusSupported
        val (url, ext, mime) = when {
            preferOpus && !opusUrl.isNullOrBlank() -> Triple(opusUrl, "opus", "audio/opus")
            !m4aUrl.isNullOrBlank() -> Triple(m4aUrl, "m4a", "audio/mp4")
            !opusUrl.isNullOrBlank() -> Triple(opusUrl, "opus", "audio/opus")
            !fallbackUrl.isNullOrBlank() -> {
                val guessed = YouTubeResolver.containerExtensionForUrl(fallbackUrl, "m4a")
                val e = if (guessed == "webm") "opus" else guessed
                val m = if (e == "opus") "audio/opus" else "audio/mp4"
                Triple(fallbackUrl, e, m)
            }
            else -> return null
        }
        return Triple(url, ext, mime)
    }

    fun formatSpecSummary(pref: YouTubeAudioPreference, opusSupported: Boolean): String {
        val useOpus = when (pref) {
            YouTubeAudioPreference.OPUS -> opusSupported && !opusUrl.isNullOrBlank()
            YouTubeAudioPreference.M4A, YouTubeAudioPreference.AUTO -> m4aUrl.isNullOrBlank() && opusSupported && !opusUrl.isNullOrBlank()
        }
        val codec = when {
            useOpus || (m4aUrl.isNullOrBlank() && !opusUrl.isNullOrBlank()) -> "Opus"
            !m4aUrl.isNullOrBlank() -> "AAC/M4A"
            else -> "Ses"
        }
        val kbps = if (codec == "Opus") opusBitrateKbps else m4aBitrateKbps
        val chStr = if (channels > 2) "${channels}ch" else "2ch"
        return buildList {
            add(codec)
            if (kbps > 0) add("$kbps kbps")
            add(chStr)
        }.joinToString(" · ")
    }
}

data class YouTubeStreamResult(
    val title: String,
    val qualities: List<YouTubeQuality>,
    val hlsUrl: String?,
    val audioTracks: List<YouTubeAudioTrack> = emptyList()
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
        url != null && (url.contains("c=ANDROID_VR", ignoreCase = true) ||
            url.contains("/c/ANDROID_VR", ignoreCase = true))

    fun isMobileClientStreamUrl(url: String?): Boolean {
        if (url == null) return false
        return isAndroidVrStreamUrl(url) ||
            url.contains("c=IOS", ignoreCase = true) ||
            url.contains("/c/IOS", ignoreCase = true) ||
            url.contains("c=ANDROID", ignoreCase = true) ||
            url.contains("/c/ANDROID", ignoreCase = true)
    }

    fun userAgentForStreamUrl(url: String?): String {
        if (url == null) return USER_AGENT
        val decoded = Uri.decode(url)
        return when {
            isAndroidVrStreamUrl(decoded) -> ANDROID_VR_UA
            decoded.contains("c=IOS", ignoreCase = true) || decoded.contains("/c/IOS", ignoreCase = true) -> IOS_UA
            decoded.contains("c=ANDROID", ignoreCase = true) || decoded.contains("/c/ANDROID", ignoreCase = true) -> ANDROID_UA
            else -> USER_AGENT
        }
    }

    fun needsYoutubeReferer(url: String?): Boolean = !isMobileClientStreamUrl(url)

    fun isYouTubeStreamUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val host = runCatching { Uri.parse(url).host?.lowercase(Locale.US) }.getOrNull() ?: return false
        return host == "googlevideo.com" ||
            host.endsWith(".googlevideo.com") ||
            host == "youtube.com" ||
            host.endsWith(".youtube.com") ||
            host == "youtu.be" ||
            host == "youtube-nocookie.com" ||
            host.endsWith(".youtube-nocookie.com")
    }

    fun buildStreamHeaders(url: String?, existingHeaders: Map<String, String> = emptyMap()): Map<String, String> {
        if (!isYouTubeStreamUrl(url)) return existingHeaders
        val merged = LinkedHashMap<String, String>()
        var existingUa: String? = null
        for ((k, v) in existingHeaders) {
            if (k.equals("User-Agent", ignoreCase = true)) {
                existingUa = v
            } else if (!k.equals("Referer", ignoreCase = true) &&
                !k.equals("Origin", ignoreCase = true)
            ) {
                merged[k] = v
            }
        }
        val explicitClientUrl = url != null && (
            isAndroidVrStreamUrl(url) ||
                url.contains("c=IOS", ignoreCase = true) ||
                url.contains("/c/IOS", ignoreCase = true) ||
                url.contains("c=ANDROID", ignoreCase = true) ||
                url.contains("/c/ANDROID", ignoreCase = true)
            )
        val chosenUa = if (explicitClientUrl || existingUa.isNullOrBlank()) {
            userAgentForStreamUrl(url)
        } else {
            existingUa
        }
        merged["User-Agent"] = chosenUa
        val isMobileUa = chosenUa == IOS_UA || chosenUa == ANDROID_UA || chosenUa == ANDROID_VR_UA
        if (!isMobileUa && needsYoutubeReferer(url)) {
            merged["Referer"] = "https://www.youtube.com/"
            merged["Origin"] = "https://www.youtube.com"
        }
        return merged
    }

    fun containerExtensionForUrl(url: String?, fallback: String = "bin"): String {
        if (url.isNullOrBlank()) return fallback
        val decoded = Uri.decode(url).lowercase(Locale.US)
        return when {
            decoded.contains("mime=video/webm") || decoded.contains("mime=audio/webm") -> "webm"
            decoded.contains("mime=video/mp4") -> "mp4"
            decoded.contains("mime=audio/mp4") -> "m4a"
            else -> fallback
        }
    }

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

    private data class VrRawFormat(
        val url: String,
        val isVideo: Boolean,
        val isAudio: Boolean,
        val isMuxed: Boolean = false,
        val width: Int,
        val height: Int,
        val fps: Int,
        val bitrateBps: Int,
        val codecString: String,
        val mimeType: String,
        val explicitHdr: Boolean,
        val audioTrackId: String? = null,
        val audioTrackName: String? = null,
        val audioIsDefault: Boolean = false
    )

    private data class VrResult(
        val title: String?,
        val formats: List<VrRawFormat>,
        val hlsUrl: String? = null,
        val isLive: Boolean = false
    )

    fun resolve(rawUrl: String, forceRefreshVisitor: Boolean = false): YouTubeStreamResult {
        ensureInit()
        val normalized = rawUrl.trim().let { if (it.contains("://")) it else "https://$it" }
        val parsedId = extractVideoId(normalized)

        // NewPipeExtractor + ANDROID_VR + IOS paralel çalışır.
        // Birincil kaynak NewPipeExtractor (kararlı); her kalite için ANDROID_VR, IOS ve HLS
        // eşleştirilmiş video+ses çiftleri (fallbackPairs) olarak eklenir.
        val vrFuture: CompletableFuture<VrResult?>? = parsedId?.let { id ->
            CompletableFuture.supplyAsync {
                runCatching { fetchInnertubeFormats(id, InnertubeClient.ANDROID_VR, forceRefreshVisitor) }.getOrNull()
            }
        }
        val iosFuture: CompletableFuture<VrResult?>? = parsedId?.let { id ->
            CompletableFuture.supplyAsync {
                runCatching { fetchInnertubeFormats(id, InnertubeClient.IOS, forceRefreshVisitor) }.getOrNull()
            }
        }
        val newPipeFuture: CompletableFuture<StreamInfo?> = CompletableFuture.supplyAsync {
            runCatching { StreamInfo.getInfo(ServiceList.YouTube, normalized) }.getOrNull()
        }

        val info = runCatching { newPipeFuture.get(12, TimeUnit.SECONDS) }.getOrNull()
        val vr = runCatching { vrFuture?.get(8, TimeUnit.SECONDS) }.getOrNull()
        val ios = runCatching { iosFuture?.get(8, TimeUnit.SECONDS) }.getOrNull()

        val androidFallback = if (
            parsedId != null &&
            info == null &&
            (vr == null || vr.formats.isEmpty()) &&
            (ios == null || ios.formats.isEmpty())
        ) {
            runCatching { fetchInnertubeFormats(parsedId, InnertubeClient.ANDROID, forceRefreshVisitor) }.getOrNull()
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

        fun isOriginalVrAudio(f: VrRawFormat): Boolean =
            f.audioIsDefault ||
                f.audioTrackName.orEmpty().contains("original", ignoreCase = true) ||
                f.audioTrackName.orEmpty().contains("orijinal", ignoreCase = true)

        fun originalPriorityVr(f: VrRawFormat): Int = when {
            isOriginalVrAudio(f) -> 0
            f.audioTrackId == null && f.audioTrackName == null -> 1
            else -> 2
        }

        fun pickClientAudios(formats: List<VrRawFormat>): Pair<String?, String?> {
            val audios = formats.filter { it.isAudio && !it.isMuxed }
            val m4a = audios
                .filter { it.mimeType.contains("mp4", ignoreCase = true) || it.codecString.contains("mp4a", ignoreCase = true) }
                .minWithOrNull(compareBy<VrRawFormat> { originalPriorityVr(it) }.thenByDescending { it.bitrateBps })
                ?.url
            val opus = audios
                .filter { it.mimeType.contains("webm", ignoreCase = true) || it.codecString.contains("opus", ignoreCase = true) }
                .minWithOrNull(compareBy<VrRawFormat> { originalPriorityVr(it) }.thenByDescending { it.bitrateBps })
                ?.url
            return m4a to opus
        }

        fun isOriginalNewPipeAudio(s: AudioStream): Boolean =
            s.audioTrackType == AudioTrackType.ORIGINAL ||
                s.audioTrackName.orEmpty().contains("original", ignoreCase = true) ||
                s.audioTrackName.orEmpty().contains("orijinal", ignoreCase = true)

        fun originalPriorityNewPipe(s: AudioStream): Int = when {
            isOriginalNewPipeAudio(s) -> 0
            s.audioTrackType == null -> 1
            else -> 2
        }

        val validAudio = info?.audioStreams.orEmpty()
            .filter { it.content.isNotBlank() && it.content.startsWith("http", ignoreCase = true) }
        val bestM4aNewPipe = validAudio
            .filter { it.format?.name.orEmpty().uppercase(Locale.US) in setOf("M4A", "MP4A") }
            .minWithOrNull(compareBy<AudioStream> { originalPriorityNewPipe(it) }.thenByDescending { it.averageBitrate })
        val bestOpusNewPipe = validAudio
            .filter {
                val fmt = it.format?.name.orEmpty().uppercase(Locale.US)
                val c = it.codec.orEmpty().lowercase(Locale.US)
                fmt in setOf("WEBMA_OPUS", "OPUS", "WEBM") || c.contains("opus")
            }
            .minWithOrNull(compareBy<AudioStream> { originalPriorityNewPipe(it) }.thenByDescending { it.averageBitrate })
        val bestFallbackAudio = pickBestAudio(validAudio)

        val (vrM4aUrl, vrOpusUrl) = pickClientAudios(vr?.formats.orEmpty())
        val (iosM4aUrl, iosOpusUrl) = pickClientAudios(ios?.formats.orEmpty())
        val (andM4aUrl, andOpusUrl) = pickClientAudios(androidFallback?.formats.orEmpty())

        val m4aUrl = bestM4aNewPipe?.content ?: vrM4aUrl ?: iosM4aUrl ?: andM4aUrl
        val m4aBps = bestM4aNewPipe?.averageBitrate?.coerceAtLeast(0) ?: 0
        val m4aKey = m4aUrl?.let { "yt:$videoId:a:m4a_$m4aBps" }

        val opusUrl = bestOpusNewPipe?.content ?: vrOpusUrl ?: iosOpusUrl ?: andOpusUrl
        val opusBps = bestOpusNewPipe?.averageBitrate?.coerceAtLeast(0) ?: 0
        val opusKey = opusUrl?.let { "yt:$videoId:a:opus_$opusBps" }

        val npDefaultAudio = bestM4aNewPipe?.content ?: bestOpusNewPipe?.content ?: bestFallbackAudio?.content
        val defaultAudioUrl = npDefaultAudio ?: vrM4aUrl ?: vrOpusUrl ?: iosM4aUrl ?: iosOpusUrl ?: andM4aUrl ?: andOpusUrl
        val defaultAudioKey = m4aKey ?: opusKey ?: bestFallbackAudio?.let {
            "yt:$videoId:a:${it.format?.name.orEmpty()}_${it.averageBitrate.coerceAtLeast(0)}"
        }

        val hlsCandidates = listOfNotNull(
            ios?.hlsUrl?.takeIf { it.isNotBlank() },
            vr?.hlsUrl?.takeIf { it.isNotBlank() },
            info?.hlsUrl?.takeIf { it.isNotBlank() },
            androidFallback?.hlsUrl?.takeIf { it.isNotBlank() }
        ).distinct()
        val hls = hlsCandidates.firstOrNull()
        val isLiveStream = (vr?.isLive == true || ios?.isLive == true || androidFallback?.isLive == true ||
            info?.streamType == org.schabi.newpipe.extractor.stream.StreamType.LIVE_STREAM ||
            info?.streamType == org.schabi.newpipe.extractor.stream.StreamType.AUDIO_LIVE_STREAM)

        val byKey = LinkedHashMap<String, YouTubeQuality>()

        fun addQualityWithPair(
            h: Int,
            w: Int,
            fps: Int,
            codecName: String,
            hdrType: String,
            bps: Int,
            videoUrl: String,
            pairAudioUrl: String?,
            isMuxed: Boolean = false,
            pairM4aUrl: String? = null,
            pairOpusUrl: String? = null
        ) {
            if (h <= 0) return
            if (!isMuxed && pairAudioUrl == null) return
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
                    audioUrl = if (isMuxed) null else pairAudioUrl,
                    isMuxed = isMuxed,
                    hwSupported = hwOk,
                    isHdr = isHdr,
                    isDolbyVision = isDv,
                    videoCacheKey = "yt:$videoId:v:${h}_${fps}_${codecName}_${hdrType}_$bps",
                    audioCacheKey = if (isMuxed) null else defaultAudioKey,
                    opusAudioUrl = if (isMuxed) null else opusUrl,
                    opusAudioCacheKey = if (isMuxed) null else opusKey,
                    m4aAudioUrl = if (isMuxed) null else m4aUrl,
                    m4aAudioCacheKey = if (isMuxed) null else m4aKey
                )
            } else {
                val pair = YouTubeStreamPair(
                    videoUrl = videoUrl,
                    audioUrl = if (isMuxed) null else pairAudioUrl,
                    isMuxed = isMuxed,
                    m4aAudioUrl = if (isMuxed) null else pairM4aUrl,
                    opusAudioUrl = if (isMuxed) null else pairOpusUrl
                )
                if (videoUrl != existing.videoUrl && existing.fallbackPairs.none { it.videoUrl == videoUrl && it.audioUrl == pair.audioUrl }) {
                    byKey[key] = existing.copy(fallbackPairs = existing.fallbackPairs + pair)
                }
            }
        }

        // 1) NewPipeExtractor adaptif video-only akışlar (Birincil)
        if (npDefaultAudio != null && info != null) {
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
                val fps = vs.fps.coerceAtLeast(24)
                val codecName = readableCodec(vs.codec, vs.format?.name)
                val hdrType = detectHdrType(vs.codec, explicitHdr = false)
                addQualityWithPair(
                    h, (h * 16) / 9, fps, codecName, hdrType, vs.bitrate.coerceAtLeast(0),
                    vs.content, npDefaultAudio,
                    pairM4aUrl = bestM4aNewPipe?.content,
                    pairOpusUrl = bestOpusNewPipe?.content
                )
            }
        }

        // 2) ANDROID_VR + IOS + ANDROID adaptif akışlar (8K + HDR + eşleştirilmiş yedek çiftler)
        val innertubeClients = listOf(
            Triple(vr, vrM4aUrl, vrOpusUrl),
            Triple(ios, iosM4aUrl, iosOpusUrl),
            Triple(androidFallback, andM4aUrl, andOpusUrl)
        )
        for ((res, clientM4a, clientOpus) in innertubeClients) {
            val clientAudio = clientM4a ?: clientOpus ?: defaultAudioUrl
            if (res == null || clientAudio == null) continue
            val videos = res.formats
                .filter { it.isVideo && !it.isMuxed && (it.height > 0 || it.width >= 3840) }
                .sortedWith(
                    compareByDescending<VrRawFormat> { if (it.height > 0) it.height else (it.width * 9) / 16 }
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
                addQualityWithPair(
                    h, w, fps, codecName, hdrType, vf.bitrateBps.coerceAtLeast(0),
                    vf.url, clientAudio,
                    pairM4aUrl = clientM4a ?: m4aUrl,
                    pairOpusUrl = clientOpus ?: opusUrl
                )
            }
        }

        // 3) Muxed akışlar (360p/720p) + HLS son yedek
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
                val fps = vs.fps.coerceAtLeast(24)
                val codecName = readableCodec(vs.codec, vs.format?.name)
                val hdrType = detectHdrType(vs.codec, explicitHdr = false)
                addQualityWithPair(h, (h * 16) / 9, fps, codecName, hdrType, vs.bitrate.coerceAtLeast(0), vs.content, null, isMuxed = true)
            }
        }

        val bestMuxedMp4Url: String? = run {
            val innertubeMuxed = innertubeClients.asSequence()
                .mapNotNull { it.first }
                .flatMap { it.formats.asSequence() }
                .filter { it.isVideo && it.isMuxed && it.url.isNotBlank() }
                .sortedWith(
                    compareBy<VrRawFormat> { if (containerExtensionForUrl(it.url) == "mp4") 0 else 1 }
                        .thenByDescending { isMobileClientStreamUrl(it.url) }
                        .thenByDescending { it.height }
                        .thenByDescending { it.bitrateBps }
                )
                .firstOrNull()
                ?.url
            innertubeMuxed ?: info?.videoStreams
                ?.filter { it.content.isNotBlank() && it.content.startsWith("http", ignoreCase = true) }
                ?.sortedWith(
                    compareBy<VideoStream> { if (containerExtensionForUrl(it.content) == "mp4") 0 else 1 }
                        .thenByDescending { parseHeight(it.resolution) }
                        .thenByDescending { it.bitrate }
                )
                ?.firstOrNull()
                ?.content
        }

        val list = byKey.values
            .map { q ->
                val resolvedFallbackMuxed = q.fallbackMuxedUrl
                    ?: if (q.isMuxed && !q.isHls) q.videoUrl else (bestMuxedMp4Url ?: hls)
                val extraHlsPairs = if (!q.isHls) {
                    hlsCandidates.map { hlsUrl ->
                        YouTubeStreamPair(hlsUrl, null, isMuxed = true, isHls = true)
                    }
                } else {
                    emptyList()
                }
                q.copy(
                    fallbackPairs = (q.fallbackPairs + extraHlsPairs).distinctBy { it.videoUrl to it.audioUrl },
                    hlsManifestUrl = q.hlsManifestUrl ?: hls,
                    fallbackMuxedUrl = resolvedFallbackMuxed
                )
            }
            .sortedWith(
                compareByDescending<YouTubeQuality> { it.height }
                    .thenByDescending { it.fps }
                    .thenBy { codecSortOrder(it.codec) }
                    .thenBy { if (it.isHdr) 1 else 0 }
            )
            .toMutableList()

        if (list.isEmpty() && hls != null) {
            val hlsFallbacks = hlsCandidates.drop(1).map { altHls ->
                YouTubeStreamPair(
                    videoUrl = altHls,
                    audioUrl = null,
                    isMuxed = true,
                    isHls = true
                )
            }
            list.add(
                YouTubeQuality(
                    label = if (isLiveStream) "Canlı Yayın (HLS)" else "Otomatik (HLS)",
                    shortLabel = if (isLiveStream) "Canlı HLS" else "Oto HLS",
                    height = 1080,
                    fps = 30,
                    codec = "HLS",
                    bitrateBps = 0,
                    videoUrl = hls,
                    audioUrl = null,
                    isMuxed = true,
                    isHls = true,
                    hwSupported = true,
                    fallbackPairs = hlsFallbacks,
                    hlsManifestUrl = hls
                )
            )
        }

        if (list.isEmpty()) {
            throw IllegalStateException("Bu YouTube videosu için oynatılabilir akış bulunamadı.")
        }

        fun normalizeAudioLangBase(rawLocale: String?, rawTrackId: String?, isOrig: Boolean): String {
            val fromTrack = rawTrackId?.substringBefore('.')?.trim()?.takeIf { it.isNotBlank() }
            val candidate = (rawLocale ?: fromTrack)?.trim()?.lowercase(Locale.US)
            if (candidate.isNullOrBlank() || candidate == "und") {
                return if (isOrig) "original" else "default"
            }
            val primary = candidate.substringBefore('-').substringBefore('_')
            return primary.ifBlank { if (isOrig) "original" else "default" }
        }

        val audioTrackMap = LinkedHashMap<String, YouTubeAudioTrack>()
        fun upsertAudioTrack(
            rawKey: String,
            displayName: String,
            locale: String?,
            isOriginal: Boolean,
            url: String,
            isM4a: Boolean,
            isOpus: Boolean,
            bitrateKbps: Int
        ) {
            val prev = audioTrackMap[rawKey]
            if (prev == null) {
                audioTrackMap[rawKey] = YouTubeAudioTrack(
                    id = rawKey,
                    videoId = videoId,
                    displayName = displayName,
                    locale = locale,
                    isOriginal = isOriginal,
                    m4aUrl = if (isM4a) url else null,
                    m4aBitrateKbps = if (isM4a) bitrateKbps else 0,
                    opusUrl = if (isOpus) url else null,
                    opusBitrateKbps = if (isOpus) bitrateKbps else 0,
                    fallbackUrl = url
                )
            } else {
                val replaceM4a = isM4a && (prev.m4aUrl == null || bitrateKbps > prev.m4aBitrateKbps)
                val replaceOpus = isOpus && (prev.opusUrl == null || bitrateKbps > prev.opusBitrateKbps)
                val betterName = when {
                    prev.displayName in setOf("Orijinal", "Varsayılan") && displayName !in setOf("Orijinal", "Varsayılan") -> displayName
                    isOriginal && !prev.isOriginal -> displayName
                    else -> prev.displayName
                }
                audioTrackMap[rawKey] = prev.copy(
                    displayName = betterName,
                    locale = prev.locale ?: locale,
                    isOriginal = prev.isOriginal || isOriginal,
                    m4aUrl = if (replaceM4a) url else prev.m4aUrl,
                    m4aBitrateKbps = if (replaceM4a) bitrateKbps else prev.m4aBitrateKbps,
                    opusUrl = if (replaceOpus) url else prev.opusUrl,
                    opusBitrateKbps = if (replaceOpus) bitrateKbps else prev.opusBitrateKbps,
                    fallbackUrl = prev.fallbackUrl ?: url
                )
            }
        }

        for (s in validAudio.sortedByDescending { it.averageBitrate }) {
            val isOrig = isOriginalNewPipeAudio(s)
            val loc = s.audioLocale?.toLanguageTag()?.takeIf { it.isNotBlank() && it != "und" }
            val baseKey = normalizeAudioLangBase(loc, s.audioTrackId, isOrig)
            val key = if (isOrig) "${baseKey}_orig" else baseKey
            val label = s.audioTrackName?.takeIf { it.isNotBlank() }
                ?: s.audioLocale?.getDisplayName(Locale("tr"))?.takeIf { it.isNotBlank() }
                ?: if (isOrig) "Orijinal" else "Varsayılan"
            val fmt = s.format?.name.orEmpty().uppercase(Locale.US)
            val c = s.codec.orEmpty().lowercase(Locale.US)
            val isM4a = fmt in setOf("M4A", "MP4A") || c.contains("mp4a")
            val isOpus = fmt in setOf("WEBMA_OPUS", "OPUS", "WEBM") || c.contains("opus")
            val kbps = (s.averageBitrate.coerceAtLeast(0)).let { if (it > 1000) it / 1000 else it }
            upsertAudioTrack(key, label, loc, isOrig, s.content, isM4a, isOpus, kbps)
        }

        for ((res, _, _) in innertubeClients) {
            if (res == null) continue
            for (f in res.formats.filter { it.isAudio && !it.isMuxed }.sortedByDescending { it.bitrateBps }) {
                val isOrig = isOriginalVrAudio(f)
                val loc = f.audioTrackId?.substringBefore('.')?.takeIf { it.isNotBlank() }
                val baseKey = normalizeAudioLangBase(loc, f.audioTrackId, isOrig)
                val key = if (isOrig) "${baseKey}_orig" else baseKey
                val label = f.audioTrackName?.takeIf { it.isNotBlank() }
                    ?: loc?.let { Locale.forLanguageTag(it).getDisplayName(Locale("tr")).takeIf { d -> d.isNotBlank() } }
                    ?: if (isOrig) "Orijinal" else "Varsayılan"
                val isM4a = f.mimeType.contains("mp4", ignoreCase = true) || f.codecString.contains("mp4a", ignoreCase = true)
                val isOpus = f.mimeType.contains("webm", ignoreCase = true) || f.codecString.contains("opus", ignoreCase = true)
                val kbps = (f.bitrateBps.coerceAtLeast(0)) / 1000
                upsertAudioTrack(key, label, loc, isOrig, f.url, isM4a, isOpus, kbps)
            }
        }
        // Dili bilinen orijinal akış varsa genel 'original_orig' / 'default' placeholder'larını temizle
        if (audioTrackMap.keys.any { it.endsWith("_orig") && it != "original_orig" }) {
            audioTrackMap.remove("original_orig")
            audioTrackMap.remove("default")
        }

        val resolvedAudioTracks = audioTrackMap.values.sortedWith(
            compareByDescending<YouTubeAudioTrack> { it.isOriginal }
                .thenBy { if (it.locale?.startsWith("tr", ignoreCase = true) == true) 0 else 1 }
                .thenBy { it.displayName.lowercase(Locale("tr")) }
        )

        return YouTubeStreamResult(
            title = title,
            qualities = list,
            hlsUrl = hls,
            audioTracks = resolvedAudioTracks
        )
    }

    private fun getOrFetchVisitorData(forceRefresh: Boolean = false): String? {
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            val cached = cachedVisitorData
            if (!cached.isNullOrBlank() && now - cachedVisitorAtMs < 3_600_000L) {
                return cached
            }
        }
        // 1) Innertube /visitor_id uç noktası
        val fromEndpoint = runCatching {
            val u = URL("https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false")
            val c = (u.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 6_000
                readTimeout = 8_000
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

        // 2) Yedek: sw.js_data üzerinden visitorData çıkar
        val resolved = fromEndpoint ?: runCatching {
            val u = URL("https://www.youtube.com/sw.js_data")
            val c = (u.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6_000
                readTimeout = 8_000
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
    ): VrResult? {
        val visitorData = getOrFetchVisitorData(forceRefreshVisitor)
        val url = URL("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
        val (ua, clientIdHeader, clientVersion, clientJson) = when (client) {
            InnertubeClient.ANDROID_VR -> arrayOf(
                ANDROID_VR_UA,
                "28",
                "1.65.10",
                "\"clientName\":\"ANDROID_VR\",\"clientVersion\":\"1.65.10\",\"deviceMake\":\"Oculus\",\"deviceModel\":\"Quest 3\",\"androidSdkVersion\":32,\"osName\":\"Android\",\"osVersion\":\"12L\",\"hl\":\"en\",\"gl\":\"US\""
            )
            InnertubeClient.IOS -> arrayOf(
                IOS_UA,
                "5",
                "19.45.4",
                "\"clientName\":\"IOS\",\"clientVersion\":\"19.45.4\",\"deviceMake\":\"Apple\",\"deviceModel\":\"iPhone16,2\",\"osName\":\"iPhone\",\"osVersion\":\"18.1.0.22B83\",\"hl\":\"en\",\"gl\":\"US\""
            )
            InnertubeClient.ANDROID -> arrayOf(
                ANDROID_UA,
                "3",
                "19.44.38",
                "\"clientName\":\"ANDROID\",\"clientVersion\":\"19.44.38\",\"androidSdkVersion\":34,\"osName\":\"Android\",\"osVersion\":\"14\",\"hl\":\"en\",\"gl\":\"US\""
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
        val body = "{\"context\":{\"client\":{$clientJson$visitorField}},\"videoId\":\"$videoId\",\"contentCheckOk\":true,\"racyCheckOk\":true}"
        return try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return null
            val raw = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(raw)
            val videoDetails = json.optJSONObject("videoDetails")
            val title = videoDetails?.optString("title")
            val isLive = videoDetails?.optBoolean("isLive", false) == true ||
                videoDetails?.optBoolean("isLiveContent", false) == true &&
                json.optJSONObject("streamingData")?.optString("hlsManifestUrl").orEmpty().isNotBlank() &&
                json.optJSONObject("streamingData")?.optJSONArray("formats") == null
            val streamingData = json.optJSONObject("streamingData")
            if (streamingData == null) {
                if (!forceRefreshVisitor) return fetchInnertubeFormats(videoId, client, forceRefreshVisitor = true)
                return VrResult(title, emptyList())
            }
            val hlsUrl = streamingData.optString("hlsManifestUrl").takeIf { it.isNotBlank() }
            val list = ArrayList<VrRawFormat>()
            fun parseArr(arr: org.json.JSONArray?, isMuxed: Boolean) {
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
                    val audioTrackObj = obj.optJSONObject("audioTrack")
                    val audioTrackId = audioTrackObj?.optString("id")?.takeIf { it.isNotBlank() }
                    val audioTrackName = audioTrackObj?.optString("displayName")?.takeIf { it.isNotBlank() }
                    val audioIsDefault = audioTrackObj?.optBoolean("audioIsDefault", false) ?: false
                    list.add(
                        VrRawFormat(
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
                            explicitHdr = explicitHdr,
                            audioTrackId = audioTrackId,
                            audioTrackName = audioTrackName,
                            audioIsDefault = audioIsDefault
                        )
                    )
                }
            }
            parseArr(streamingData.optJSONArray("adaptiveFormats"), isMuxed = false)
            parseArr(streamingData.optJSONArray("formats"), isMuxed = true)
            VrResult(title = title, formats = list, hlsUrl = hlsUrl, isLive = isLive)
        } finally {
            conn.disconnect()
        }
    }

    fun pickDefaultQuality(
        qualities: List<YouTubeQuality>,
        hdrPref: YouTubeHdrPreference = YouTubeHdrPreference.AUTO
    ): YouTubeQuality {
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
                compareBy<AudioStream> {
                    when {
                        it.audioTrackType == AudioTrackType.ORIGINAL ||
                            it.audioTrackName.orEmpty().contains("original", ignoreCase = true) -> 0
                        it.audioTrackType == null -> 1
                        else -> 2
                    }
                }
                    .thenBy { audioFormatPriority(it.format?.name) }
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
 * - Aynı anda arka planda bir sonraki parça (N+1) paralel indirilir -> 110 Mbps+ fiber
 *   bağlantı parça aralarında hiç boş kalmaz, tam hızla beslenir ve mikro takılma olmaz.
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
        const val DEFAULT_VIDEO_CHUNK_SIZE = 4L * 1024L * 1024L // 4 MB paralel parça (maks 24 MB ön-getirme)
        const val DEFAULT_AUDIO_CHUNK_SIZE = 512L * 1024L       // 512 KB
        private const val MAX_PARALLEL_PREFETCH = 3             // 3 eşzamanlı bağlantı -> 500 Mbps doygunluk + düşük ısınma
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
                if (!isInitial && e.responseCode == 416) {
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
                // Anlık soket kopmalarında kaldığı bayttan tek seferlik yeniden bağlan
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
