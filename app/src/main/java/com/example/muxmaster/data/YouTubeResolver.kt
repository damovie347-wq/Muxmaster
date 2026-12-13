package com.example.muxmaster.data

import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class YouTubeQuality(
    val label: String,
    val shortLabel: String,
    val height: Int,
    val fps: Int,
    val codec: String,
    val videoUrl: String,
    val audioUrl: String?,
    val isMuxed: Boolean,
    val isHls: Boolean = false
)

data class YouTubeStreamResult(
    val title: String,
    val qualities: List<YouTubeQuality>,
    val hlsUrl: String?
)

object YouTubeResolver {

    @Volatile
    private var initialized = false

    private val HOST_REGEX = Regex(
        """^(?:https?://)?(?:www\.|m\.|music\.)?(?:youtube\.com|youtu\.be|youtube-nocookie\.com)/""",
        RegexOption.IGNORE_CASE
    )

    private val RES_HEIGHT_REGEX = Regex("""(\d{3,4})p""")

    fun isYouTubeUrl(raw: String): Boolean = HOST_REGEX.containsMatchIn(raw.trim())

    private fun ensureInit() {
        if (initialized) return
        synchronized(this) {
            if (!initialized) {
                NewPipe.init(HttpUrlConnectionDownloader, Localization.DEFAULT)
                initialized = true
            }
        }
    }

    fun resolve(rawUrl: String): YouTubeStreamResult {
        ensureInit()
        val normalized = rawUrl.trim().let { if (it.contains("://")) it else "https://$it" }
        val info = StreamInfo.getInfo(ServiceList.YouTube, normalized)
        val title = info.name.orEmpty().ifBlank { "YouTube Video" }

        val bestAudioUrl = pickBestAudio(info.audioStreams)
        val byKey = LinkedHashMap<String, YouTubeQuality>()

        // 1) Adaptif video-only akışlar (144p -> 4K 2160p): her çözünürlük + FPS + kodek (AV1 / VP9 / H.264) ayrı seçenek olarak sunulur.
        if (bestAudioUrl != null) {
            val sortedVideoOnly = info.videoOnlyStreams
                .filter { it.content.isNotBlank() }
                .sortedWith(
                    compareByDescending<VideoStream> { parseHeight(it.resolution) }
                        .thenByDescending { it.fps }
                        .thenBy { codecSortOrder(readableCodec(it.codec, it.format?.name)) }
                )
            for (vs in sortedVideoOnly) {
                val h = parseHeight(vs.resolution)
                if (h <= 0) continue
                val fps = vs.fps
                val codecName = readableCodec(vs.codec, vs.format?.name)
                val label = formatQualityLabel(h, fps, codecName)
                if (!byKey.containsKey(label)) {
                    byKey[label] = YouTubeQuality(
                        label = label,
                        shortLabel = formatShortLabel(h, fps, codecName),
                        height = h,
                        fps = fps,
                        codec = codecName,
                        videoUrl = vs.content,
                        audioUrl = bestAudioUrl,
                        isMuxed = false
                    )
                }
            }
        }

        // 2) Muxed akışlar (360p/720p vb.): aynı çözünürlük+kodek yoksa yedek olarak eklenir.
        val sortedMuxed = info.videoStreams
            .filter { it.content.isNotBlank() }
            .sortedWith(
                compareByDescending<VideoStream> { parseHeight(it.resolution) }
                    .thenByDescending { it.fps }
                    .thenBy { codecSortOrder(readableCodec(it.codec, it.format?.name)) }
            )
        for (vs in sortedMuxed) {
            val h = parseHeight(vs.resolution)
            if (h <= 0) continue
            val fps = vs.fps
            val codecName = readableCodec(vs.codec, vs.format?.name)
            val label = formatQualityLabel(h, fps, codecName)
            if (!byKey.containsKey(label)) {
                byKey[label] = YouTubeQuality(
                    label = label,
                    shortLabel = formatShortLabel(h, fps, codecName),
                    height = h,
                    fps = fps,
                    codec = codecName,
                    videoUrl = vs.content,
                    audioUrl = null,
                    isMuxed = true
                )
            }
        }

        val hls = info.hlsUrl?.takeIf { it.isNotBlank() }
        val list = byKey.values
            .sortedWith(
                compareByDescending<YouTubeQuality> { it.height }
                    .thenByDescending { it.fps }
                    .thenBy { codecSortOrder(it.codec) }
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
                    videoUrl = hls,
                    audioUrl = null,
                    isMuxed = true,
                    isHls = true
                )
            )
        }

        if (list.isEmpty()) {
            throw IllegalStateException("Bu YouTube videosu için oynatılabilir akış bulunamadı.")
        }

        return YouTubeStreamResult(title = title, qualities = list, hlsUrl = hls)
    }

    fun pickDefaultQuality(qualities: List<YouTubeQuality>): YouTubeQuality {
        // Başlangıçta hızlı ve donanım uyumlu açılış için 1080p (tercihen H.264/VP9) seçilir;
        // kullanıcı sağ üstten 4K AV1 dahil istediği kodek ve çözünürlüğe geçebilir.
        val hdCandidates = qualities.filter { it.height in 720..1080 }
        return hdCandidates.firstOrNull { it.codec == "H.264" || it.codec == "VP9" }
            ?: hdCandidates.firstOrNull()
            ?: qualities.firstOrNull { it.height <= 1080 }
            ?: qualities.first()
    }

    private fun pickBestAudio(streams: List<AudioStream>): String? {
        return streams
            .filter { it.content.isNotBlank() }
            .sortedWith(
                compareBy<AudioStream> { audioFormatPriority(it.format?.name) }
                    .thenByDescending { it.averageBitrate }
            )
            .firstOrNull()
            ?.content
    }

    private fun parseHeight(res: String?): Int {
        if (res.isNullOrBlank()) return 0
        val m = RES_HEIGHT_REGEX.find(res.lowercase(Locale.US))
        return m?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: res.filter { it.isDigit() }.toIntOrNull()
            ?: 0
    }

    private fun readableCodec(rawCodec: String?, formatName: String?): String {
        val c = rawCodec?.lowercase(Locale.US).orEmpty()
        return when {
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
        "AV1" -> 0
        "VP9" -> 1
        "HEVC" -> 2
        "H.264" -> 3
        else -> 4
    }

    private fun formatQualityLabel(height: Int, fps: Int, codec: String): String {
        val base = when {
            height >= 2160 -> "4K (2160p)"
            height >= 1440 -> "2K (1440p)"
            else -> "${height}p"
        }
        val fpsPart = if (fps >= 50) " ${fps}fps" else ""
        return "$base$fpsPart · $codec"
    }

    private fun formatShortLabel(height: Int, fps: Int, codec: String): String {
        val base = when {
            height >= 2160 -> "4K"
            height >= 1440 -> "2K"
            else -> "${height}p"
        }
        val fpsPart = if (fps >= 50) "$fps" else ""
        return "$base$fpsPart $codec"
    }

    private fun audioFormatPriority(fmtName: String?): Int = when (fmtName?.uppercase(Locale.US)) {
        "M4A", "MP4A" -> 0
        "WEBMA_OPUS", "WEBM", "OPUS" -> 1
        else -> 2
    }

    private object HttpUrlConnectionDownloader : Downloader() {
        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

        override fun execute(request: Request): Response {
            val url = URL(request.url())
            val conn = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 15_000
                readTimeout = 20_000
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
