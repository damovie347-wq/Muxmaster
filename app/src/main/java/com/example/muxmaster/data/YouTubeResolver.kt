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
import java.net.URLEncoder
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
     *
     * Telefon oynatıcısının kanıtlanmış (NewPipe birincil) akışını kullanır. ANDROID_VR / IOS
     * çiftleri artık birincil seçilmez: YouTube 2026-08-17'den beri ANDROID_VR 1.65.10 URL'lerine
     * (PO token olmadan) 403 döndürüyor; IOS URL'leri de ilk ~1 MiB sonrası 403 verebiliyor.
     * Bu çiftler yalnızca [castAlternateStreams] içinde yedek olarak (doğrulanarak) denenir.
     */
    fun resolveCastStream(
        pref: YouTubeAudioPreference = YouTubeAudioPreference.M4A,
        opusSupported: Boolean = false,
        selectedTrack: YouTubeAudioTrack? = null
    ): Pair<String, String?> {
        if (isMuxed || isHls) return videoUrl to null
        val chosenVideoUrl = videoUrl
        val trackAudio = selectedTrack?.resolveCastUrl()
        if (trackAudio != null) {
            return chosenVideoUrl to trackAudio
        }
        val isWebmVideo = codec == "VP9" || codec == "VP8" ||
            YouTubeResolver.containerExtensionForUrl(chosenVideoUrl) == "webm"
        if (isWebmVideo && codec != "AV1" && opusAudioUrl != null) {
            return chosenVideoUrl to opusAudioUrl
        }
        val (resolvedAudio, _, _) = resolveAudio(pref, opusSupported)
        return chosenVideoUrl to (resolvedAudio ?: m4aAudioUrl ?: audioUrl ?: opusAudioUrl)
    }

    /**
     * Cast için, [resolveCastStream] sonucunun yedekleri: `(videoUrl, audioUrl?)`, `audioUrl == null` -> muxed.
     * Sıra: aynı kalitenin diğer istemci çiftleri (ANDROID_VR / IOS en sona) -> muxed (360p/720p) yedekler.
     * Hepsi Cast başlamadan önce [com.example.muxmaster.cast.YouTubeCastProbe] ile doğrulanır; böylece
     * YouTube'un bir istemciyi kapatması (403) Cast'i bozmaz.
     */
    fun castAlternateStreams(
        primaryVideoUrl: String,
        primaryAudioUrl: String?,
        muxedUrls: List<String> = emptyList()
    ): List<Pair<String, String?>> {
        if (isHls) return emptyList()
        fun isBrokenProne(url: String): Boolean =
            YouTubeResolver.isAndroidVrStreamUrl(url) || url.contains("c=IOS", ignoreCase = true)

        val sameQuality = ArrayList<Pair<String, String?>>()
        for (p in fallbackPairs) {
            if (p.isHls) continue
            if (p.isMuxed) {
                sameQuality.add(p.videoUrl to null)
            } else {
                val a = p.m4aAudioUrl ?: p.audioUrl ?: p.opusAudioUrl
                if (a != null) sameQuality.add(p.videoUrl to a)
            }
        }
        val healthyFirst = sameQuality.filter { !isBrokenProne(it.first) } +
            sameQuality.filter { isBrokenProne(it.first) }
        val primary = primaryVideoUrl to primaryAudioUrl
        val ownAudioVariants: List<Pair<String, String?>> = if (isMuxed || primaryAudioUrl == null) {
            emptyList()
        } else {
            listOfNotNull(m4aAudioUrl, audioUrl, opusAudioUrl)
                .filter { it.isNotBlank() && it != primaryAudioUrl }
                .distinct()
                .map { audio -> Pair<String, String?>(primaryVideoUrl, audio) }
        }
        return (healthyFirst + ownAudioVariants + muxedUrls.filter { it.isNotBlank() }.map { it to null })
            .filter { it != primary && it.first.isNotBlank() }
            .distinct()
    }

    /**
     * Bir video akışı doğrulandığında ancak eşleştirilen ses akışı 403 verdiğinde
     * denenecek alternatif ses URL'leri (M4A + Opus + diğer istemcilerin sesleri).
     */
    fun castAlternateAudioUrls(primaryAudioUrl: String?): List<String> {
        fun isBrokenProneAudio(url: String): Boolean =
            YouTubeResolver.isAndroidVrStreamUrl(url) || url.contains("c=IOS", ignoreCase = true)

        val candidates = ArrayList<String>()
        fun add(u: String?) {
            if (!u.isNullOrBlank() && u != primaryAudioUrl && u !in candidates) {
                candidates.add(u)
            }
        }
        add(m4aAudioUrl)
        add(opusAudioUrl)
        add(audioUrl)
        for (p in fallbackPairs) {
            if (p.isMuxed || p.isHls) continue
            add(p.m4aAudioUrl)
            add(p.opusAudioUrl)
            add(p.audioUrl)
        }
        return candidates.filter { !isBrokenProneAudio(it) } +
            candidates.filter { isBrokenProneAudio(it) }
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
    val displayName: String,
    val locale: String? = null,
    val isOriginal: Boolean = false,
    val m4aUrl: String? = null,
    val opusUrl: String? = null,
    val fallbackUrl: String? = null
) {
    fun resolveUrl(pref: YouTubeAudioPreference, opusSupported: Boolean): String? = when (pref) {
        YouTubeAudioPreference.OPUS ->
            (if (opusSupported) opusUrl else null) ?: m4aUrl ?: fallbackUrl
        YouTubeAudioPreference.M4A, YouTubeAudioPreference.AUTO ->
            m4aUrl ?: (if (opusSupported) opusUrl else null) ?: fallbackUrl
    }

    fun resolveCastUrl(): String? = m4aUrl ?: fallbackUrl ?: opusUrl
}

data class YouTubeSubtitleTrack(
    val id: String,
    val displayName: String,
    val languageCode: String,
    val url: String,
    val isAutoGenerated: Boolean = false,
    val isAutoTranslated: Boolean = false,
    val mimeType: String = MimeTypes.TEXT_VTT
)

data class YouTubeTranslationLang(
    val code: String,
    val name: String
)

data class YouTubeStreamResult(
    val title: String,
    val qualities: List<YouTubeQuality>,
    val hlsUrl: String?,
    val audioTracks: List<YouTubeAudioTrack> = emptyList(),
    val subtitles: List<YouTubeSubtitleTrack> = emptyList(),
    val translationBaseUrl: String? = null,
    val translationLanguages: List<YouTubeTranslationLang> = emptyList()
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

    fun userAgentForStreamUrl(url: String?): String = when {
        url == null -> USER_AGENT
        isAndroidVrStreamUrl(url) -> ANDROID_VR_UA
        url.contains("c=IOS", ignoreCase = true) || url.contains("/c/IOS", ignoreCase = true) -> IOS_UA
        url.contains("c=ANDROID", ignoreCase = true) || url.contains("/c/ANDROID", ignoreCase = true) -> ANDROID_UA
        else -> USER_AGENT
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
        for ((k, v) in existingHeaders) {
            if (!k.equals("User-Agent", ignoreCase = true) &&
                !k.equals("Referer", ignoreCase = true) &&
                !k.equals("Origin", ignoreCase = true)
            ) {
                merged[k] = v
            }
        }
        merged["User-Agent"] = userAgentForStreamUrl(url)
        if (needsYoutubeReferer(url)) {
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

    private data class ParsedCaptions(
        val tracks: List<YouTubeSubtitleTrack>,
        val translationBaseUrl: String? = null,
        val translationLanguages: List<YouTubeTranslationLang> = emptyList()
    )

    private data class VrResult(
        val title: String?,
        val formats: List<VrRawFormat>,
        val hlsUrl: String? = null,
        val subtitles: List<YouTubeSubtitleTrack> = emptyList(),
        val translationBaseUrl: String? = null,
        val translationLanguages: List<YouTubeTranslationLang> = emptyList()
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

        fun isOriginalVrAudio(f: VrRawFormat): Boolean {
            val tag = audioContentTag(f.url)
            if (tag != null) return tag.startsWith("original")
            return f.audioIsDefault ||
                f.audioTrackName.orEmpty().contains("original", ignoreCase = true) ||
                f.audioTrackName.orEmpty().contains("orijinal", ignoreCase = true)
        }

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

        val hls = info?.hlsUrl?.takeIf { it.isNotBlank() }
            ?: ios?.hlsUrl?.takeIf { it.isNotBlank() }
            ?: vr?.hlsUrl?.takeIf { it.isNotBlank() }
            ?: androidFallback?.hlsUrl?.takeIf { it.isNotBlank() }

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
                if (!hls.isNullOrBlank() && !q.isHls) {
                    q.copy(
                        fallbackPairs = q.fallbackPairs + YouTubeStreamPair(hls, null, isMuxed = true, isHls = true),
                        hlsManifestUrl = q.hlsManifestUrl ?: hls,
                        fallbackMuxedUrl = resolvedFallbackMuxed
                    )
                } else {
                    q.copy(
                        hlsManifestUrl = q.hlsManifestUrl ?: hls,
                        fallbackMuxedUrl = resolvedFallbackMuxed
                    )
                }
            }
            .sortedWith(
                compareByDescending<YouTubeQuality> { it.height }
                    .thenByDescending { it.fps }
                    .thenBy { codecSortOrder(it.codec) }
                    .thenBy { if (it.isHdr) 1 else 0 }
            )
            .toMutableList()

        if (list.isEmpty() && hls != null) {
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
                    hwSupported = true,
                    hlsManifestUrl = hls
                )
            )
        }

        if (list.isEmpty()) {
            throw IllegalStateException("Bu YouTube videosu için oynatılabilir akış bulunamadı.")
        }

        val audioTrackMap = LinkedHashMap<String, YouTubeAudioTrack>()
        val dubbedAudioTrackIds = HashSet<String>()
        fun upsertAudioTrack(
            rawKey: String,
            displayName: String,
            locale: String?,
            isOriginal: Boolean,
            url: String,
            isM4a: Boolean,
            isOpus: Boolean
        ) {
            val prev = audioTrackMap[rawKey]
            if (prev == null) {
                audioTrackMap[rawKey] = YouTubeAudioTrack(
                    id = rawKey,
                    displayName = displayName,
                    locale = locale,
                    isOriginal = isOriginal,
                    m4aUrl = if (isM4a) url else null,
                    opusUrl = if (isOpus) url else null,
                    fallbackUrl = url
                )
            } else {
                audioTrackMap[rawKey] = prev.copy(
                    displayName = if (isOriginal && !prev.isOriginal) displayName else prev.displayName,
                    isOriginal = prev.isOriginal || isOriginal,
                    m4aUrl = prev.m4aUrl ?: (if (isM4a) url else null),
                    opusUrl = prev.opusUrl ?: (if (isOpus) url else null),
                    fallbackUrl = prev.fallbackUrl ?: url
                )
            }
        }

        for (s in validAudio.sortedByDescending { it.averageBitrate }) {
            val isOrig = isOriginalNewPipeAudio(s)
            val loc = s.audioLocale?.toLanguageTag()?.takeIf { it.isNotBlank() && it != "und" }
            val baseKey = loc?.lowercase(Locale.US)
                ?: s.audioTrackId?.substringBefore('.')?.lowercase(Locale.US)
                ?: if (isOrig) "original" else "default"
            val key = if (isOrig) "${baseKey}_orig" else baseKey
            val label = s.audioTrackName?.takeIf { it.isNotBlank() }
                ?: s.audioLocale?.getDisplayName(Locale("tr"))?.takeIf { it.isNotBlank() }
                ?: if (isOrig) "Orijinal" else "Varsayılan"
            val fmt = s.format?.name.orEmpty().uppercase(Locale.US)
            val c = s.codec.orEmpty().lowercase(Locale.US)
            val isM4a = fmt in setOf("M4A", "MP4A") || c.contains("mp4a")
            val isOpus = fmt in setOf("WEBMA_OPUS", "OPUS", "WEBM") || c.contains("opus")
            if (!isOrig && isDubbedContentTag(audioContentTag(s.content))) dubbedAudioTrackIds.add(key)
            upsertAudioTrack(key, label, loc, isOrig, s.content, isM4a, isOpus)
        }

        for ((res, _, _) in innertubeClients) {
            if (res == null) continue
            for (f in res.formats.filter { it.isAudio && !it.isMuxed }.sortedByDescending { it.bitrateBps }) {
                val isOrig = isOriginalVrAudio(f)
                val loc = f.audioTrackId?.substringBefore('.')?.takeIf { it.isNotBlank() }
                val baseKey = loc?.lowercase(Locale.US) ?: if (isOrig) "original" else "default"
                val key = if (isOrig) "${baseKey}_orig" else baseKey
                val label = f.audioTrackName?.takeIf { it.isNotBlank() }
                    ?: loc?.let { Locale.forLanguageTag(it).getDisplayName(Locale("tr")).takeIf { d -> d.isNotBlank() } }
                    ?: if (isOrig) "Orijinal" else "Varsayılan"
                val isM4a = f.mimeType.contains("mp4", ignoreCase = true) || f.codecString.contains("mp4a", ignoreCase = true)
                val isOpus = f.mimeType.contains("webm", ignoreCase = true) || f.codecString.contains("opus", ignoreCase = true)
                if (!isOrig && isDubbedContentTag(audioContentTag(f.url))) dubbedAudioTrackIds.add(key)
                upsertAudioTrack(key, label, loc, isOrig, f.url, isM4a, isOpus)
            }
        }

        val resolvedAudioTracks = audioTrackMap.values.sortedWith(
            compareByDescending<YouTubeAudioTrack> { it.isOriginal }
                .thenBy { if (it.id in dubbedAudioTrackIds) 1 else 0 }
                .thenBy {
                    when {
                        it.locale?.startsWith("tr", ignoreCase = true) == true -> 0
                        it.locale?.startsWith("en", ignoreCase = true) == true -> 1
                        else -> 2
                    }
                }
                .thenBy { it.displayName.lowercase(Locale("tr")) }
        )

        val subtitleMap = LinkedHashMap<String, YouTubeSubtitleTrack>()
        var resolvedTranslationBaseUrl: String? = null
        val translationLangMap = LinkedHashMap<String, YouTubeTranslationLang>()
        for (res in listOf(vr, ios, androidFallback)) {
            for (sub in res?.subtitles.orEmpty()) {
                subtitleMap.putIfAbsent(sub.id, sub)
            }
            if (resolvedTranslationBaseUrl.isNullOrBlank() && !res?.translationBaseUrl.isNullOrBlank()) {
                resolvedTranslationBaseUrl = res?.translationBaseUrl
            }
            for (lang in res?.translationLanguages.orEmpty()) {
                translationLangMap.putIfAbsent(lang.code.lowercase(Locale.US), lang)
            }
        }
        val resolvedSubtitles = subtitleMap.values.sortedWith(
            compareBy<YouTubeSubtitleTrack> {
                when {
                    it.languageCode.startsWith("tr", ignoreCase = true) && !it.isAutoTranslated -> 0
                    it.languageCode.startsWith("tr", ignoreCase = true) && it.isAutoTranslated -> 1
                    !it.isAutoGenerated && !it.isAutoTranslated -> 2
                    it.languageCode.startsWith("en", ignoreCase = true) -> 3
                    else -> 4
                }
            }.thenBy { it.displayName.lowercase(Locale("tr")) }
        )
        val resolvedTranslationLanguages = translationLangMap.values.sortedWith(
            compareBy<YouTubeTranslationLang> {
                when {
                    it.code.equals("tr", ignoreCase = true) -> 0
                    it.code.equals("en", ignoreCase = true) -> 1
                    else -> 2
                }
            }.thenBy { it.name.lowercase(Locale("tr")) }
        )

        return YouTubeStreamResult(
            title = title,
            qualities = list,
            hlsUrl = hls,
            audioTracks = resolvedAudioTracks,
            subtitles = resolvedSubtitles,
            translationBaseUrl = resolvedTranslationBaseUrl,
            translationLanguages = resolvedTranslationLanguages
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
            val title = json.optJSONObject("videoDetails")?.optString("title")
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
            val parsedCaps = parseInnertubeSubtitles(json)
            VrResult(
                title = title,
                formats = list,
                hlsUrl = hlsUrl,
                subtitles = parsedCaps.tracks,
                translationBaseUrl = parsedCaps.translationBaseUrl,
                translationLanguages = parsedCaps.translationLanguages
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun ensureVttFormat(rawUrl: String, tlang: String? = null): String {
        val base = runCatching {
            val u = Uri.parse(rawUrl)
            val b = u.buildUpon().clearQuery()
            for (name in u.queryParameterNames) {
                if (name.equals("fmt", ignoreCase = true)) continue
                if (tlang != null && name.equals("tlang", ignoreCase = true)) continue
                val value = u.getQueryParameter(name)
                if (value != null) b.appendQueryParameter(name, value)
            }
            b.appendQueryParameter("fmt", "vtt")
            if (!tlang.isNullOrBlank()) b.appendQueryParameter("tlang", tlang)
            b.build().toString()
        }.getOrNull()
        return base ?: rawUrl
    }

    private fun buildTimedTextUrl(rawUrl: String, fmt: String?, tlang: String? = null): String {
        val base = runCatching {
            val u = Uri.parse(rawUrl)
            val b = u.buildUpon().clearQuery()
            for (name in u.queryParameterNames) {
                if (name.equals("fmt", ignoreCase = true)) continue
                if (tlang != null && name.equals("tlang", ignoreCase = true)) continue
                val value = u.getQueryParameter(name)
                if (value != null) b.appendQueryParameter(name, value)
            }
            if (!fmt.isNullOrBlank()) b.appendQueryParameter("fmt", fmt)
            if (!tlang.isNullOrBlank()) b.appendQueryParameter("tlang", tlang)
            b.build().toString()
        }.getOrNull()
        return base ?: rawUrl
    }

    private val defaultTranslationLanguages: List<YouTubeTranslationLang> by lazy {
        val codes = listOf(
            "tr", "en", "de", "fr", "es", "it", "ru", "ar", "az", "pt", "nl", "pl",
            "uk", "ja", "ko", "zh-Hans", "zh-Hant", "hi", "fa", "he", "id", "vi",
            "th", "sv", "no", "da", "fi", "el", "cs", "ro", "hu", "bg", "hr", "sk",
            "sr", "kk", "uz", "ku", "ka", "ur", "bn", "ms", "fil", "ca"
        )
        val trLocale = Locale("tr")
        codes.map { code ->
            val display = Locale.forLanguageTag(code).getDisplayName(trLocale)
                .takeIf { it.isNotBlank() && !it.equals(code, ignoreCase = true) }
                ?: code.uppercase(Locale.US)
            YouTubeTranslationLang(code = code, name = display)
        }
    }

    fun fetchAutoTranslatedVtt(baseUrl: String, targetLang: String): String? {
        val normalizedTarget = targetLang.trim().ifBlank { "tr" }
        val translatedCandidates = listOf(
            buildTimedTextUrl(baseUrl, fmt = "json3", tlang = normalizedTarget),
            buildTimedTextUrl(baseUrl, fmt = "srv3", tlang = normalizedTarget),
            buildTimedTextUrl(baseUrl, fmt = "vtt", tlang = normalizedTarget),
            buildTimedTextUrl(baseUrl, fmt = null, tlang = normalizedTarget)
        ).distinct()

        // 1) Önce YouTube'un kendi tlang çevirisini (hem stream hem web başlıklarıyla) dene.
        for (url in translatedCandidates) {
            for (useWebHeaders in listOf(false, true)) {
                val raw = fetchTimedTextBody(url, useWebHeaders) ?: continue
                val vtt = YouTubeSubtitleConverter.toVtt(raw, trimOverlap = true)
                if (!vtt.isNullOrBlank() && vtt.contains("-->")) return vtt
            }
        }

        // 2) YouTube tlang boş/403/429 döndürürse orijinal altyazıyı indirip zaman damgalarını koruyarak çevir.
        val sourceCandidates = listOf(
            buildTimedTextUrl(baseUrl, fmt = "json3", tlang = null),
            buildTimedTextUrl(baseUrl, fmt = "srv3", tlang = null),
            buildTimedTextUrl(baseUrl, fmt = "vtt", tlang = null),
            buildTimedTextUrl(baseUrl, fmt = null, tlang = null)
        ).distinct()

        var sourceVtt: String? = null
        for (url in sourceCandidates) {
            for (useWebHeaders in listOf(false, true)) {
                val raw = fetchTimedTextBody(url, useWebHeaders) ?: continue
                val vtt = YouTubeSubtitleConverter.toVtt(raw, trimOverlap = true)
                if (!vtt.isNullOrBlank() && vtt.contains("-->")) {
                    sourceVtt = vtt
                    break
                }
            }
            if (sourceVtt != null) break
        }
        val baseVtt = sourceVtt ?: return null
        return translateVttViaGoogle(baseVtt, normalizedTarget)
    }

    private fun fetchTimedTextBody(url: String, useWebHeaders: Boolean): String? = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = true
            connectTimeout = 4_500
            readTimeout = 8_000
            useCaches = false
            if (useWebHeaders) {
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Referer", "https://www.youtube.com/")
                setRequestProperty("Origin", "https://www.youtube.com")
                setRequestProperty("Accept-Language", "tr-TR,tr;q=0.9,en-US;q=0.8,en;q=0.7")
            } else {
                for ((k, v) in buildStreamHeaders(url)) {
                    setRequestProperty(k, v)
                }
            }
            setRequestProperty("Accept-Encoding", "identity")
        }
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            val raw = conn.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8)
            raw.takeIf { it.isNotBlank() }
        } finally {
            runCatching { conn.disconnect() }
        }
    }.getOrNull()

    private fun translateVttViaGoogle(vtt: String, targetLang: String): String? {
        val cues = ArrayList<Pair<String, String>>() // (timestampLine, cueText)
        val blocks = vtt.replace("\r\n", "\n").replace('\r', '\n').split(Regex("\n{2,}"))
        for (block in blocks) {
            val lines = block.lines().filter { it.isNotBlank() }
            if (lines.isEmpty()) continue
            val tIdx = lines.indexOfFirst { it.contains("-->") }
            if (tIdx < 0) continue
            val timeLine = lines[tIdx].trim()
            val body = lines.drop(tIdx + 1).joinToString(" ").trim()
            if (body.isNotEmpty()) cues.add(timeLine to body)
        }
        if (cues.isEmpty()) return null

        val marker = " ||| "
        val translatedTexts = ArrayList<String>(cues.size)
        var idx = 0
        while (idx < cues.size) {
            val batch = ArrayList<String>()
            var totalChars = 0
            while (idx < cues.size && (batch.isEmpty() || totalChars + cues[idx].second.length < 1800) && batch.size < 25) {
                val t = cues[idx].second
                batch.add(t)
                totalChars += t.length + marker.length
                idx++
            }
            val joined = batch.joinToString(marker)
            val translatedJoined = requestGoogleTranslate(joined, targetLang)
            if (translatedJoined != null) {
                val parts = translatedJoined.split(Regex("\s*\|\|\|\s*"))
                if (parts.size == batch.size) {
                    translatedTexts.addAll(parts.map { it.trim() })
                } else {
                    for (single in batch) {
                        translatedTexts.add(requestGoogleTranslate(single, targetLang)?.trim() ?: single)
                    }
                }
            } else {
                // İlk batch bile tamamen başarısızsa tüm işlemi iptal et (orijinali çevrilmiş gibi gösterme)
                if (translatedTexts.isEmpty()) return null
                translatedTexts.addAll(batch)
            }
        }

        val sb = StringBuilder(vtt.length + 64)
        sb.append("WEBVTT\n\n")
        for (i in cues.indices) {
            val textLine = translatedTexts.getOrNull(i)?.takeIf { it.isNotBlank() } ?: cues[i].second
            sb.append(cues[i].first).append('\n').append(textLine).append("\n\n")
        }
        return sb.toString()
    }

    private fun requestGoogleTranslate(text: String, targetLang: String): String? = runCatching {
        val encoded = URLEncoder.encode(text, "UTF-8")
        val url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=$targetLang&dt=t&q=$encoded"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = true
            connectTimeout = 4_500
            readTimeout = 8_000
            useCaches = false
            setRequestProperty("User-Agent", USER_AGENT)
        }
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            val body = conn.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8)
            val arr = org.json.JSONArray(body)
            val sentences = arr.optJSONArray(0) ?: return@runCatching null
            val sb = StringBuilder()
            for (i in 0 until sentences.length()) {
                val seg = sentences.optJSONArray(i) ?: continue
                val piece = seg.optString(0, "")
                if (piece.isNotEmpty()) sb.append(piece)
            }
            sb.toString().takeIf { it.isNotBlank() }
        } finally {
            runCatching { conn.disconnect() }
        }
    }.getOrNull()

    private fun parseInnertubeSubtitles(json: JSONObject): ParsedCaptions {
        val renderer = json.optJSONObject("captions")
            ?.optJSONObject("playerCaptionsTracklistRenderer")
            ?: return ParsedCaptions(emptyList())
        val tracksArr = renderer.optJSONArray("captionTracks")
            ?: return ParsedCaptions(emptyList())

        val result = ArrayList<YouTubeSubtitleTrack>()
        var hasNativeTurkish = false
        var bestTranslatableUrl: String? = null
        var bestTranslatablePriority = Int.MAX_VALUE

        for (i in 0 until tracksArr.length()) {
            val obj = tracksArr.optJSONObject(i) ?: continue
            val rawBaseUrl = obj.optString("baseUrl").takeIf { it.startsWith("http", ignoreCase = true) } ?: continue
            val lang = obj.optString("languageCode").trim().ifBlank { "und" }
            val kind = obj.optString("kind").trim()
            val isAuto = kind.equals("asr", ignoreCase = true)
            val isTranslatable = obj.optBoolean("isTranslatable", true)
            val nameObj = obj.optJSONObject("name")
            val rawLabel = nameObj?.optString("simpleText")?.takeIf { it.isNotBlank() }
                ?: nameObj?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")?.takeIf { it.isNotBlank() }
                ?: Locale.forLanguageTag(lang).getDisplayName(Locale("tr")).takeIf { it.isNotBlank() }
                ?: lang.uppercase(Locale.US)
            val label = if (isAuto && !rawLabel.contains("otomatik", ignoreCase = true) && !rawLabel.contains("auto", ignoreCase = true)) {
                "$rawLabel (Otomatik)"
            } else {
                rawLabel
            }
            val id = "${lang.lowercase(Locale.US)}_${if (isAuto) "asr" else "cc"}"
            val vttUrl = ensureVttFormat(rawBaseUrl)
            result.add(
                YouTubeSubtitleTrack(
                    id = id,
                    displayName = label,
                    languageCode = lang,
                    url = vttUrl,
                    isAutoGenerated = isAuto,
                    isAutoTranslated = false
                )
            )
            if (lang.startsWith("tr", ignoreCase = true)) {
                hasNativeTurkish = true
            }
            if (isTranslatable) {
                val prio = when {
                    !isAuto && lang.startsWith("en", ignoreCase = true) -> 0
                    !isAuto -> 1
                    lang.startsWith("en", ignoreCase = true) -> 2
                    else -> 3
                }
                if (prio < bestTranslatablePriority) {
                    bestTranslatablePriority = prio
                    bestTranslatableUrl = rawBaseUrl
                }
            }
        }

        val parsedLangs = ArrayList<YouTubeTranslationLang>()
        val trLocale = Locale("tr")
        val tArr = renderer.optJSONArray("translationLanguages")
        if (tArr != null) {
            for (i in 0 until tArr.length()) {
                val o = tArr.optJSONObject(i) ?: continue
                val code = o.optString("languageCode").trim()
                if (code.isBlank()) continue
                val nameObj = o.optJSONObject("languageName")
                val localized = Locale.forLanguageTag(code).getDisplayName(trLocale)
                    .takeIf { it.isNotBlank() && !it.equals(code, ignoreCase = true) }
                val rawName = localized
                    ?: nameObj?.optString("simpleText")?.takeIf { it.isNotBlank() }
                    ?: nameObj?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")?.takeIf { it.isNotBlank() }
                    ?: code.uppercase(Locale.US)
                parsedLangs.add(YouTubeTranslationLang(code = code, name = rawName))
            }
        }
        val finalLangs = if (parsedLangs.isNotEmpty()) parsedLangs else {
            if (!bestTranslatableUrl.isNullOrBlank()) defaultTranslationLanguages else emptyList()
        }

        if (!hasNativeTurkish && !bestTranslatableUrl.isNullOrBlank()) {
            result.add(
                YouTubeSubtitleTrack(
                    id = "tr_auto_translate",
                    displayName = "Türkçe (Otomatik Çeviri)",
                    languageCode = "tr",
                    url = ensureVttFormat(bestTranslatableUrl, tlang = "tr"),
                    isAutoGenerated = true,
                    isAutoTranslated = true
                )
            )
        }
        return ParsedCaptions(
            tracks = result,
            translationBaseUrl = bestTranslatableUrl,
            translationLanguages = finalLangs
        )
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

    internal fun audioContentTag(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val q = url.indexOf('?')
        if (q < 0) return null
        for (part in url.substring(q + 1).split('&')) {
            if (!part.startsWith("xtags=")) continue
            val decoded = runCatching { java.net.URLDecoder.decode(part.substring(6), "UTF-8") }.getOrNull() ?: continue
            for (kv in decoded.split(':')) {
                if (kv.startsWith("acont=")) return kv.substring(6).lowercase(Locale.US).ifBlank { null }
            }
        }
        return null
    }

    private fun isDubbedContentTag(tag: String?): Boolean =
        tag != null && !tag.startsWith("original")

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
        private const val INITIAL_FAST_CHUNK_SIZE = 512L * 1024L // İlk açılış/seek için 512 KB (anında kare)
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
    private val activeGen = java.util.concurrent.atomic.AtomicLong(0L)

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    @Throws(IOException::class)
    override fun open(dataSpec: DataSpec): Long {
        activeGen.incrementAndGet()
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
            val myGen = activeGen.get()
            val fut = prefetchPool.submit<PrefetchedChunk?> {
                if (activeGen.get() != myGen) return@submit null
                val ds = upstreamFactory.createDataSource()
                try {
                    val len = ds.open(chunkSpec)
                    if (activeGen.get() != myGen) return@submit null
                    val expected = if (len != C.LENGTH_UNSET.toLong()) len.toInt().coerceAtMost(reqLen.toInt()) else reqLen.toInt()
                    val out = ByteArray(expected)
                    var off = 0
                    var eof = false
                    while (off < expected && !Thread.currentThread().isInterrupted && activeGen.get() == myGen) {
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
        val targetSize = if (isInitial && chunkSizeBytes >= 1024L * 1024L) {
            minOf(INITIAL_FAST_CHUNK_SIZE, chunkSizeBytes)
        } else {
            chunkSizeBytes
        }
        val reqLen = if (totalRemaining != C.LENGTH_UNSET.toLong()) {
            minOf(targetSize, totalRemaining)
        } else {
            targetSize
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
