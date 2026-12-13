package com.example.muxmaster.data

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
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
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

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
    val hwSupported: Boolean = true,
    val isHdr: Boolean = false,
    val isDolbyVision: Boolean = false,
    val videoCacheKey: String? = null,
    val audioCacheKey: String? = null,
    val opusAudioUrl: String? = null,
    val opusAudioCacheKey: String? = null,
    val m4aAudioUrl: String? = null,
    val m4aAudioCacheKey: String? = null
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
    val hlsUrl: String?
)

object YouTubeResolver {

    @Volatile
    private var initialized = false

    @Volatile
    private var cachedOpusSupported: Boolean? = null

    const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    private val HOST_REGEX = Regex(
        """^(?:https?://)?(?:www\.|m\.|music\.)?(?:youtube\.com|youtu\.be|youtube-nocookie\.com)/""",
        RegexOption.IGNORE_CASE
    )

    private val RES_HEIGHT_REGEX = Regex("""(\d{3,4})p""")
    private val hwSupportCache = ConcurrentHashMap<String, Boolean>()

    fun isYouTubeUrl(raw: String): Boolean = HOST_REGEX.containsMatchIn(raw.trim())

    fun isOpusSupported(): Boolean {
        cachedOpusSupported?.let { return it }
        val ok = runCatching {
            MediaCodecUtil.getDecoderInfos(MimeTypes.AUDIO_OPUS, false, false).isNotEmpty()
        }.getOrDefault(true)
        cachedOpusSupported = ok
        return ok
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

    fun resolve(rawUrl: String): YouTubeStreamResult {
        ensureInit()
        val normalized = rawUrl.trim().let { if (it.contains("://")) it else "https://$it" }
        val info = StreamInfo.getInfo(ServiceList.YouTube, normalized)
        val title = info.name.orEmpty().ifBlank { "YouTube Video" }
        val videoId = info.id.orEmpty().ifBlank { normalized.hashCode().toString() }

        val validAudio = info.audioStreams
            .filter { it.content.isNotBlank() && it.content.startsWith("http", ignoreCase = true) }
        val bestM4a = validAudio
            .filter { it.format?.name.orEmpty().uppercase(Locale.US) in setOf("M4A", "MP4A") }
            .maxByOrNull { it.averageBitrate }
        val bestOpus = validAudio
            .filter {
                val fmt = it.format?.name.orEmpty().uppercase(Locale.US)
                val c = it.codec.orEmpty().lowercase(Locale.US)
                fmt in setOf("WEBMA_OPUS", "OPUS", "WEBM") || c.contains("opus")
            }
            .maxByOrNull { it.averageBitrate }
        val bestFallbackAudio = pickBestAudio(validAudio)

        val m4aUrl = bestM4a?.content
        val m4aKey = bestM4a?.let { "yt:$videoId:a:m4a_${it.averageBitrate.coerceAtLeast(0)}" }
        val opusUrl = bestOpus?.content
        val opusKey = bestOpus?.let { "yt:$videoId:a:opus_${it.averageBitrate.coerceAtLeast(0)}" }
        val defaultAudioUrl = m4aUrl ?: opusUrl ?: bestFallbackAudio?.content
        val defaultAudioKey = m4aKey ?: opusKey ?: bestFallbackAudio?.let {
            "yt:$videoId:a:${it.format?.name.orEmpty()}_${it.averageBitrate.coerceAtLeast(0)}"
        }

        val byKey = LinkedHashMap<String, YouTubeQuality>()

        // 1) Adaptif video-only akışlar (144p -> 4K -> 8K 4320p): HDR / Dolby Vision / SDR ayrı tutulur.
        if (defaultAudioUrl != null) {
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
                val fps = vs.fps
                val codecName = readableCodec(vs.codec, vs.format?.name)
                val hdrType = detectHdrType(vs.codec)
                val isDv = hdrType == "DV"
                val isHdr = hdrType == "HDR" || isDv
                val key = "${h}_${fps}_${codecName}_$hdrType"
                if (!byKey.containsKey(key)) {
                    val bps = vs.bitrate.coerceAtLeast(0)
                    val hwOk = isHardwareSupportedFor(
                        codecName = codecName,
                        isDolbyVision = isDv,
                        width = (h * 16) / 9,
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
                        videoUrl = vs.content,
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
                        m4aAudioCacheKey = m4aKey
                    )
                }
            }
        }

        // 2) Muxed akışlar (360p/720p vb.): aynı çözünürlük+kodek yoksa yedek olarak eklenir.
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
            val fps = vs.fps
            val codecName = readableCodec(vs.codec, vs.format?.name)
            val hdrType = detectHdrType(vs.codec)
            val isDv = hdrType == "DV"
            val isHdr = hdrType == "HDR" || isDv
            val key = "${h}_${fps}_${codecName}_$hdrType"
            if (!byKey.containsKey(key)) {
                val bps = vs.bitrate.coerceAtLeast(0)
                val hwOk = isHardwareSupportedFor(
                    codecName = codecName,
                    isDolbyVision = isDv,
                    width = (h * 16) / 9,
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
                    videoUrl = vs.content,
                    audioUrl = null,
                    isMuxed = true,
                    hwSupported = hwOk,
                    isHdr = isHdr,
                    isDolbyVision = isDv,
                    videoCacheKey = "yt:$videoId:m:${h}_${fps}_${codecName}_${hdrType}_$bps",
                    audioCacheKey = null
                )
            }
        }

        val hls = info.hlsUrl?.takeIf { it.isNotBlank() }
        val list = byKey.values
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
                    hwSupported = true
                )
            )
        }

        if (list.isEmpty()) {
            throw IllegalStateException("Bu YouTube videosu için oynatılabilir akış bulunamadı.")
        }

        return YouTubeStreamResult(title = title, qualities = list, hlsUrl = hls)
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

    private fun detectHdrType(rawCodec: String?): String {
        val c = rawCodec?.lowercase(Locale.US).orEmpty()
        if (c.isBlank()) return "SDR"
        if (c.startsWith("dvh1") || c.startsWith("dvhe") || c.startsWith("dav1")) {
            return "DV"
        }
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
        val m = RES_HEIGHT_REGEX.find(res.lowercase(Locale.US))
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
                connectTimeout = 12_000
                readTimeout = 15_000
                useCaches = false
                requestMethod = request.httpMethod()
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Connection", "close")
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
 * YouTube CDN (googlevideo.com) açık uçlu Range isteklerini bant genişliği kısıtlamasına
 * sokabildiği için (özellikle 4K60/8K AV1 ve ileri sarmada donma), her isteği sınırlı
 * Range parçalarına böler (video: 4 MB, ses: 512 KB).
 */
class YouTubeChunkedDataSource private constructor(
    private val upstream: HttpDataSource,
    private val chunkSizeBytes: Long
) : DataSource {

    class Factory(
        private val upstreamFactory: HttpDataSource.Factory,
        private val chunkSizeBytes: Long = DEFAULT_VIDEO_CHUNK_SIZE
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            YouTubeChunkedDataSource(upstreamFactory.createDataSource(), chunkSizeBytes)
    }

    companion object {
        const val DEFAULT_VIDEO_CHUNK_SIZE = 4L * 1024L * 1024L // 4 MB
        const val DEFAULT_AUDIO_CHUNK_SIZE = 512L * 1024L       // 512 KB
        private val CONTENT_RANGE_TOTAL = Regex("""/(\d+)$""")
    }

    private var baseSpec: DataSpec? = null
    private var currentPos: Long = 0L
    private var totalRemaining: Long = C.LENGTH_UNSET.toLong()
    private var currentChunkRemaining: Long = 0L
    private var upstreamOpened = false

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    @Throws(IOException::class)
    override fun open(dataSpec: DataSpec): Long {
        closeUpstreamQuietly()
        baseSpec = dataSpec
        currentPos = dataSpec.position
        totalRemaining = dataSpec.length
        currentChunkRemaining = 0L
        return openNextChunk(isInitial = true)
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

        val returnedLen = try {
            upstream.open(chunkSpec)
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            if (!isInitial && e.responseCode == 416) {
                currentChunkRemaining = 0L
                totalRemaining = 0L
                return 0L
            }
            throw e
        }
        upstreamOpened = true

        currentChunkRemaining = if (returnedLen != C.LENGTH_UNSET.toLong()) returnedLen else reqLen

        if (totalRemaining == C.LENGTH_UNSET.toLong()) {
            val contentRange = upstream.responseHeaders["Content-Range"]?.firstOrNull()
                ?: upstream.responseHeaders["content-range"]?.firstOrNull()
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
            if (currentChunkRemaining == 0L) {
                closeUpstreamQuietly()
                if (totalRemaining == 0L) return C.RESULT_END_OF_INPUT
                val nextLen = openNextChunk(isInitial = false)
                if (nextLen == 0L) return C.RESULT_END_OF_INPUT
            }

            val toRead = if (currentChunkRemaining > 0L) {
                minOf(length.toLong(), currentChunkRemaining).toInt()
            } else {
                length
            }
            val n = upstream.read(buffer, offset, toRead)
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
        closeUpstreamQuietly()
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
