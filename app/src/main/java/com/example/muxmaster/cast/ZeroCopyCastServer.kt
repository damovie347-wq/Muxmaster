package com.example.muxmaster.cast

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Log
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.ReturnCode
import com.example.muxmaster.data.YouTubeResolver
import com.example.muxmaster.data.YouTubeSubtitleConverter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.PushbackInputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.StandardSocketOptions
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Saf Java NIO (`ServerSocketChannel`, `FileChannel.transferTo`, `TCP_NODELAY`,
 * `HTTP/1.1 Keep-Alive`, `HTTP 206 Partial Content` Byte-Range, 1 MB buffer) tabanlı
 * sıfır-transcode yüksek hızlı yerel HTTP medya ve altyazı sunucusu.
 *
 * - Yerel dosyalar (`file://` ve seekable `content://`): Kernel-to-socket `FileChannel.transferTo`
 *   (sendfile) ile sıfır kopyalama -> 80–100+ MB/sn hedeflenir.
 * - İnternet URL'leri (`http://` / `https://`): `Referer`, `Origin`, `User-Agent`, `Cookie` ve
 *   CORS başlıklarını düzenleyen hafif Reverse Proxy (HLS manifest yeniden yazımı dahil).
 * - Ayrık video + ses akışları (`audioUrl != null`): `FFmpegKit` pipe üzerinden `-c:v copy -c:a copy`
 *   ile sıfır-transcode canlı fragmented-MP4 remux (`/remux/<id>.mp4`).
 * - `/subtitle.vtt`: `SrtToVttConverter` çıktısını `text/vtt; charset=utf-8` + CORS ile sunar.
 */
class ZeroCopyCastServer(private val context: Context) {

    companion object {
        private const val TAG = "ZeroCopyCastServer"
        private const val TRANSFER_BUFFER_SIZE = 512 * 1024 // 512 KB fixed RAM passthrough buffer (500 Mbps ready)
        private const val SOCKET_BUFFER_SIZE = 1024 * 1024   // 1 MB Wi-Fi 6 burst buffer
        private const val TRANSFER_CHUNK_SIZE = 16L * 1024L * 1024L // 16 MB per transferTo slice
        private const val MAX_HEADER_BYTES = 32 * 1024
        private const val MAX_HLS_MANIFEST_BYTES = 4 * 1024 * 1024
        private const val PROXY_CONNECT_TIMEOUT_MS = 8_000
        private const val PROXY_READ_TIMEOUT_MS = 20_000
        private const val REMUX_FIRST_BYTE_TIMEOUT_MS = 15_000L
        private const val YT_UPSTREAM_CHUNK_BYTES = 4L * 1024L * 1024L // Telefon oynatıcısıyla aynı: 4 MiB sınırlı Range parçaları

        private fun isWebmVideoUrl(videoUrl: String?): Boolean {
            val v = Uri.decode(videoUrl.orEmpty()).lowercase(Locale.US)
            return (v.contains("mime=video/webm") ||
                v.contains("vp9") ||
                v.contains("vp09") ||
                v.contains("vp8")) && !v.contains("av01")
        }

        private fun isWebmAudioUrl(audioUrl: String?): Boolean {
            val a = Uri.decode(audioUrl.orEmpty()).lowercase(Locale.US)
            return a.contains("mime=audio/webm") || a.contains("opus") || a.contains("vorbis")
        }

        fun isWebmRemuxPair(videoUrl: String?, audioUrl: String?): Boolean {
            return isWebmVideoUrl(videoUrl) && isWebmAudioUrl(audioUrl)
        }

        fun remuxMimeType(videoUrl: String?, audioUrl: String?): String {
            val webmVideo = isWebmVideoUrl(videoUrl)
            val webmAudio = isWebmAudioUrl(audioUrl)
            // H.264+AAC ve AV1+AAC -> fMP4; VP9/Opus kombinasyonları -> Matroska (zero-transcode)
            return if (webmVideo || webmAudio) "video/x-matroska" else "video/mp4"
        }

        fun isRemuxLikelyIncompatible(
            videoUrl: String?,
            audioUrl: String?,
            protocol: CastProtocol = CastProtocol.GOOGLE_CAST
        ): Boolean {
            val v = Uri.decode(videoUrl.orEmpty()).lowercase(Locale.US)
            val webmVideo = isWebmVideoUrl(videoUrl)
            val webmAudio = isWebmAudioUrl(audioUrl)
            // Google Cast (Chromecast / Google TV): H.264, VP9 ve AV1 cihaz destekliyorsa doğrudan zero-transcode geçir
            if (protocol == CastProtocol.GOOGLE_CAST) {
                return false
            }
            // DLNA / AirPlay: WebM/Opus ve AV1 için güvenli yedek akışa düş
            if (v.contains("av01")) return true
            return webmVideo || webmAudio
        }

        fun isRemuxLikelyIncompatible(videoUrl: String?, audioUrl: String?): Boolean {
            return isRemuxLikelyIncompatible(videoUrl, audioUrl, CastProtocol.GOOGLE_CAST)
        }
        const val MEDIA_PATH = "/media"
        const val SUBTITLE_PATH = "/subtitle.vtt"
        const val REMUX_PATH_PREFIX = "/remux/"
        const val REMUX_INPUT_PATH = "/remux-input"
        const val HLS_PROXY_PATH = "/hls-proxy"
        private val URI_ATTR_REGEX = Regex("""URI="([^"]+)"""", RegexOption.IGNORE_CASE)
    }

    private sealed class MediaSource {
        data class LocalFile(val file: File, val mimeType: String) : MediaSource()
        data class ContentUri(val uri: Uri, val sizeBytes: Long, val mimeType: String) : MediaSource()
        data class RemoteProxy(
            val url: String,
            val headers: Map<String, String>,
            val mimeType: String
        ) : MediaSource()
        data class RemoteRemux(
            val path: String,
            val videoUrl: String,
            val audioUrl: String,
            val headers: Map<String, String>,
            val mimeType: String,
            val startPositionMs: Long = 0L
        ) : MediaSource()
        data class Dash(
            val manifest: ByteArray,
            val headers: Map<String, String>,
            val heads: Map<String, YouTubeDash.Head>
        ) : MediaSource()
        data class SingleSourceAudioRemux(
            val path: String,
            val sourceUri: Uri,
            val headers: Map<String, String>,
            val audioStreamIndex: Int,
            val startPositionMs: Long,
            val mimeType: String,
            val forceAacTranscode: Boolean = false
        ) : MediaSource()
    }

    private val running = AtomicBoolean(false)
    private var serverChannel: ServerSocketChannel? = null
    private var acceptExecutor: ExecutorService? = null
    private var clientExecutor: ExecutorService? = null
    private val activeClients = Collections.newSetFromMap(ConcurrentHashMap<SocketChannel, Boolean>())
    private val activeRemuxSessions = ConcurrentHashMap<Long, FFmpegSession>()
    private val remuxIdCounter = AtomicLong(0L)
    private val subtitleVersionCounter = AtomicLong(0L)
    private val lastRemuxFailed = AtomicBoolean(false)
    @Volatile
    var lastHlsIsFmp4: Boolean = false
        private set

    @Volatile
    var onRemuxFailed: (() -> Unit)? = null

    fun didLastRemuxFail(): Boolean = lastRemuxFailed.get()

    val totalBytesTransferred = AtomicLong(0L)
    private val lastRateSampleBytes = AtomicLong(0L)
    private val lastRateSampleTimeMs = AtomicLong(System.currentTimeMillis())

    @Volatile
    private var boundPort: Int = 0

    @Volatile
    private var currentMedia: MediaSource? = null

    @Volatile
    private var currentSubtitleVtt: ByteArray? = null

    fun start(preferredPort: Int = 0): Int {
        if (running.get() && boundPort > 0) return boundPort

        val server = ServerSocketChannel.open()
        server.setOption(StandardSocketOptions.SO_REUSEADDR, true)
        server.bind(InetSocketAddress("0.0.0.0", preferredPort), 64)
        server.configureBlocking(true)

        val port = (server.localAddress as InetSocketAddress).port
        serverChannel = server
        boundPort = port
        running.set(true)

        val acceptExec = Executors.newSingleThreadExecutor { r ->
            Thread(r, "ZeroCopyCast-Accept").apply { isDaemon = true }
        }
        val clientExec = Executors.newCachedThreadPool { r ->
            Thread(r, "ZeroCopyCast-Worker").apply { isDaemon = true }
        }
        acceptExecutor = acceptExec
        clientExecutor = clientExec

        acceptExec.execute {
            while (running.get()) {
                try {
                    val client = server.accept() ?: continue
                    configureSocket(client)
                    activeClients.add(client)
                    clientExec.execute { handleClientLoop(client) }
                } catch (_: IOException) {
                    if (!running.get()) break
                } catch (_: Throwable) {
                    if (!running.get()) break
                }
            }
        }
        return port
    }

    fun registerMedia(request: CastMediaRequest): Pair<String, String?> {
        val port = if (running.get() && boundPort > 0) boundPort else start()
        val ip = getLocalIpv4Address() ?: "127.0.0.1"
        val scheme = request.mediaUri.scheme?.lowercase(Locale.US)
        val isRemote = scheme == "http" || scheme == "https"
        val audioUrl = request.audioUrl?.takeIf { it.isNotBlank() }

        cancelAllRemuxSessions()
        lastRemuxFailed.set(false)
        lastHlsIsFmp4 = false

        totalBytesTransferred.set(0L)
        lastRateSampleBytes.set(0L)
        lastRateSampleTimeMs.set(System.currentTimeMillis())

        val normalizedHeaders = YouTubeResolver.buildStreamHeaders(request.mediaUri.toString(), request.headers)
        val mediaPath: String
        if (isRemote && audioUrl != null) {
            val remuxId = remuxIdCounter.incrementAndGet()
            val remuxMime = remuxMimeType(request.mediaUri.toString(), audioUrl)
            val ext = if (remuxMime == "video/x-matroska" || remuxMime == "video/webm") "mkv" else "mp4"
            mediaPath = "$REMUX_PATH_PREFIX$remuxId.$ext"
            currentMedia = MediaSource.RemoteRemux(
                path = mediaPath,
                videoUrl = request.mediaUri.toString(),
                audioUrl = audioUrl,
                headers = normalizedHeaders,
                mimeType = remuxMime
            )
        } else {
            val mime = request.mimeType ?: guessMimeType(request.mediaUri, context)
            mediaPath = MEDIA_PATH
            currentMedia = when (scheme) {
                "http", "https" -> MediaSource.RemoteProxy(
                    url = request.mediaUri.toString(),
                    headers = normalizedHeaders,
                    mimeType = mime
                )
                "file" -> {
                    val path = request.mediaUri.path
                        ?: throw IllegalArgumentException("Geçersiz dosya URI'si: ${request.mediaUri}")
                    MediaSource.LocalFile(File(path), mime)
                }
                "content" -> {
                    val size = queryContentLength(request.mediaUri)
                    MediaSource.ContentUri(request.mediaUri, size, mime)
                }
                else -> {
                    val path = request.mediaUri.path
                    if (path != null && File(path).exists()) {
                        MediaSource.LocalFile(File(path), mime)
                    } else {
                        MediaSource.ContentUri(request.mediaUri, queryContentLength(request.mediaUri), mime)
                    }
                }
            }
        }

        currentSubtitleVtt = request.subtitleUri?.let { subUri ->
            runCatching { SrtToVttConverter.convertFromUri(context, subUri) }.getOrNull()
        }

        val mediaUrl = "http://$ip:$port$mediaPath"
        val subtitleUrl = if (currentSubtitleVtt != null) "http://$ip:$port$SUBTITLE_PATH" else null
        return mediaUrl to subtitleUrl
    }

    /**
     * Aktif yayın sırasında veya Direct URL modunda yalnızca altyazı dosyasını
     * günceller ve `/subtitle.vtt` adresini döner. [subtitleUri] `null` ise altyazıyı temizler.
     */
    /** H.264+AAC YouTube çiftini DASH olarak yayınlar; mümkün değilse null. */
    fun registerDash(request: CastMediaRequest): Pair<String, String?>? {
        val audioUrl = request.audioUrl?.takeIf { it.isNotBlank() } ?: return null
        val videoUrl = request.mediaUri.toString()
        if (!isGoogleVideoPlaybackUrl(videoUrl) || !isGoogleVideoPlaybackUrl(audioUrl)) return null
        val port = if (running.get() && boundPort > 0) boundPort else start()
        val base = "http://${getLocalIpv4Address() ?: return null}:$port"
        val headers = YouTubeResolver.buildStreamHeaders(videoUrl, request.headers)
        val dash = YouTubeDash.build(videoUrl, audioUrl, headers, "$base$REMUX_INPUT_PATH?u=")
            ?: return null

        cancelAllRemuxSessions()
        lastRemuxFailed.set(false)
        lastHlsIsFmp4 = false
        totalBytesTransferred.set(0L)
        lastRateSampleBytes.set(0L)
        lastRateSampleTimeMs.set(System.currentTimeMillis())
        currentMedia = MediaSource.Dash(dash.manifest.toByteArray(StandardCharsets.UTF_8), headers, dash.heads)
        currentSubtitleVtt = request.subtitleUri?.let { subUri ->
            runCatching { SrtToVttConverter.convertFromUri(context, subUri) }.getOrNull()
        }
        return "$base$MEDIA_PATH" to currentSubtitleVtt?.let { "$base$SUBTITLE_PATH" }
    }

    private fun serveDashManifest(client: SocketChannel, req: HttpRequest, body: ByteArray, keepAlive: Boolean): Boolean {
        val header = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: application/dash+xml\r\n")
            appendCorsHeaders()
            append("Content-Length: ${body.size}\r\n")
            append("Connection: ").append(if (keepAlive) "keep-alive" else "close").append("\r\n\r\n")
        }
        writeAll(client, header.toByteArray(StandardCharsets.ISO_8859_1))
        if (req.method != "HEAD") writeAll(client, body)
        return keepAlive
    }

    /** İstenen aralık bellekteyse YouTube'a gitmeden yanıtlar. */
    private fun serveCachedHead(
        client: SocketChannel,
        req: HttpRequest,
        head: YouTubeDash.Head,
        keepAlive: Boolean
    ): Boolean {
        if (req.method != "GET" || head.total <= 0L) return false
        val (start, end) = parseOpenRange(req.rangeHeader) ?: return false
        if (end < start || end >= head.bytes.size) return false
        val length = (end - start + 1L).toInt()
        val header = buildString {
            append("HTTP/1.1 206 Partial Content\r\n")
            append("Content-Type: ${head.contentType}\r\n")
            appendCorsHeaders()
            append("Accept-Ranges: bytes\r\n")
            append("Content-Length: $length\r\n")
            append("Content-Range: bytes $start-$end/${head.total}\r\n")
            append("Connection: ").append(if (keepAlive) "keep-alive" else "close").append("\r\n\r\n")
        }
        writeAll(client, header.toByteArray(StandardCharsets.ISO_8859_1))
        writeAll(client, head.bytes, start.toInt(), length)
        totalBytesTransferred.addAndGet(length.toLong())
        return true
    }

    fun registerRemoteRemuxSeek(
        request: CastMediaRequest,
        startPositionMs: Long
    ): Pair<String, String?> {
        val port = if (running.get() && boundPort > 0) boundPort else start()
        val ip = getLocalIpv4Address() ?: "127.0.0.1"
        cancelAllRemuxSessions()
        lastRemuxFailed.set(false)

        val videoUrl = request.mediaUri.toString()
        val audioUrl = request.audioUrl?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("RemoteRemux seek için ses URL'si yok")
        val mime = remuxMimeType(videoUrl, audioUrl)
        val ext = when (mime) {
            "video/x-matroska" -> "mkv"
            "video/webm" -> "webm"
            else -> "mp4"
        }
        val remuxId = remuxIdCounter.incrementAndGet()
        val mediaPath = "$REMUX_PATH_PREFIX$remuxId.$ext"
        currentMedia = MediaSource.RemoteRemux(
            path = mediaPath,
            videoUrl = videoUrl,
            audioUrl = audioUrl,
            headers = request.headers,
            mimeType = mime,
            startPositionMs = startPositionMs.coerceAtLeast(0L)
        )
        val mediaUrl = "http://$ip:$port$mediaPath"
        val subtitleUrl = if (currentSubtitleVtt != null) "http://$ip:$port$SUBTITLE_PATH" else null
        return mediaUrl to subtitleUrl
    }

    fun registerAudioTrackRemux(
        request: CastMediaRequest,
        audioStreamIndex: Int,
        startPositionMs: Long = 0L,
        useMatroska: Boolean = false,
        forceAacTranscode: Boolean = true
    ): Pair<String, String?> {
        val port = if (running.get() && boundPort > 0) boundPort else start()
        val ip = getLocalIpv4Address() ?: "127.0.0.1"
        cancelAllRemuxSessions()
        lastRemuxFailed.set(false)

        val remuxId = remuxIdCounter.incrementAndGet()
        val ext = if (useMatroska) "mkv" else "mp4"
        val mime = if (useMatroska) "video/x-matroska" else "video/mp4"
        val mediaPath = "$REMUX_PATH_PREFIX$remuxId.$ext"
        currentMedia = MediaSource.SingleSourceAudioRemux(
            path = mediaPath,
            sourceUri = request.mediaUri,
            headers = request.headers,
            audioStreamIndex = audioStreamIndex.coerceAtLeast(0),
            startPositionMs = startPositionMs.coerceAtLeast(0L),
            mimeType = mime,
            forceAacTranscode = forceAacTranscode || !useMatroska
        )
        val mediaUrl = "http://$ip:$port$mediaPath"
        val subtitleUrl = if (currentSubtitleVtt != null) {
            "http://$ip:$port$SUBTITLE_PATH?v=${subtitleVersionCounter.get()}"
        } else null
        return mediaUrl to subtitleUrl
    }

    fun extractSubtitleToVttFile(
        mediaUri: Uri,
        subtitleStreamIndex: Int,
        headers: Map<String, String> = emptyMap()
    ): File? {
        val cacheDir = File(context.cacheDir, "cast_subs").apply { mkdirs() }
        val key = mediaUri.toString().hashCode().toUInt().toString(16)
        val outFile = File(cacheDir, "sub_${key}_$subtitleStreamIndex.vtt")
        if (outFile.exists() && outFile.length() > 10L) {
            val hasCue = runCatching { outFile.readText(Charsets.UTF_8).contains("-->") }.getOrDefault(false)
            if (hasCue) return outFile
            runCatching { outFile.delete() }
        }
        val inputSpec = resolveFfmpegInputSpec(mediaUri)
        val args = buildList {
            add("-hide_banner")
            add("-loglevel"); add("error")
            add("-nostdin")
            if (inputSpec.startsWith("http", ignoreCase = true)) {
                val ua = headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
                    ?: YouTubeResolver.userAgentForStreamUrl(inputSpec)
                add("-user_agent"); add(ua)
                val extraHeaders = buildString {
                    for ((k, v) in headers) {
                        if (!k.equals("User-Agent", ignoreCase = true)) {
                            append(k).append(": ").append(v).append("\r\n")
                        }
                    }
                }
                if (extraHeaders.isNotEmpty()) {
                    add("-headers"); add(extraHeaders)
                }
            }
            add("-i"); add(inputSpec)
            add("-map"); add("0:s:${subtitleStreamIndex.coerceAtLeast(0)}")
            add("-c:s"); add("webvtt")
            add("-y")
            add(outFile.absolutePath)
        }.toTypedArray()

        val session = FFmpegKit.executeWithArguments(args)
        return if (ReturnCode.isSuccess(session.returnCode) && outFile.exists() && outFile.length() > 0L) {
            val hasCue = runCatching { outFile.readText(Charsets.UTF_8).contains("-->") }.getOrDefault(false)
            if (hasCue) {
                outFile
            } else {
                CastDiagLogger.log("SUB", "extractSubtitle empty idx=$subtitleStreamIndex")
                runCatching { outFile.delete() }
                null
            }
        } else {
            CastDiagLogger.log("SUB", "extractSubtitle FAIL idx=$subtitleStreamIndex rc=${session.returnCode}")
            runCatching { outFile.delete() }
            null
        }
    }

    private fun resolveFfmpegInputSpec(uri: Uri): String {
        val scheme = uri.scheme?.lowercase(Locale.US)
        return when (scheme) {
            "file" -> uri.path ?: uri.toString()
            "content" -> FFmpegKitConfig.getSafParameterForRead(context, uri) ?: uri.toString()
            else -> uri.toString()
        }
    }

    fun updateSubtitle(subtitleUri: Uri?, offsetMs: Long = 0L): String? {
        if (subtitleUri == null) {
            clearSubtitle()
            return null
        }
        val rawVtt = runCatching { SrtToVttConverter.convertFromUri(context, subtitleUri) }.getOrNull()
            ?: return null
        val vtt = if (offsetMs > 0L) shiftVttTimestamps(rawVtt, offsetMs) else rawVtt
        currentSubtitleVtt = vtt
        val ver = subtitleVersionCounter.incrementAndGet()
        val port = if (running.get() && boundPort > 0) boundPort else start()
        val ip = getLocalIpv4Address() ?: "127.0.0.1"
        return "http://$ip:$port$SUBTITLE_PATH?v=$ver"
    }

    fun updateSubtitleFromUrl(subtitleUrl: String?, offsetMs: Long = 0L): String? {
        if (subtitleUrl.isNullOrBlank()) {
            clearSubtitle()
            return null
        }
        val rawVtt = fetchRemoteSubtitleVtt(subtitleUrl) ?: return null
        val vtt = if (offsetMs > 0L) shiftVttTimestamps(rawVtt, offsetMs) else rawVtt
        currentSubtitleVtt = vtt
        val ver = subtitleVersionCounter.incrementAndGet()
        val port = if (running.get() && boundPort > 0) boundPort else start()
        val ip = getLocalIpv4Address() ?: "127.0.0.1"
        return "http://$ip:$port$SUBTITLE_PATH?v=$ver"
    }

    private fun fetchRemoteSubtitleVtt(subtitleUrl: String): ByteArray? = runCatching {
        val conn = (URL(subtitleUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = true
            connectTimeout = 2_500
            readTimeout = 4_000
            useCaches = false
            for ((k, v) in YouTubeResolver.buildStreamHeaders(subtitleUrl)) {
                setRequestProperty(k, v)
            }
            setRequestProperty("Accept-Encoding", "identity")
        }
        try {
            val code = conn.responseCode
            if (code == 429) {
                CastDiagLogger.log("SUB", "Altyazı rate-limit (429) — spam yapılmadan atlandı")
                return@runCatching null
            }
            if (code !in 200..299) return@runCatching null
            val rawBytes = conn.inputStream.use { it.readBytes() }
            if (rawBytes.isEmpty()) return@runCatching null
            val rawText = rawBytes.toString(Charsets.UTF_8)
            val isAuto = subtitleUrl.contains("tlang=", ignoreCase = true) ||
                subtitleUrl.contains("kind=asr", ignoreCase = true)
            YouTubeSubtitleConverter.toVtt(rawText, trimOverlap = isAuto)
                ?.toByteArray(Charsets.UTF_8)
                ?: SrtToVttConverter.convertFromStream(rawBytes.inputStream())
        } finally {
            runCatching { conn.disconnect() }
        }
    }.getOrNull()

    /**
     * Bellekteki aktif WebVTT altyazısını temizler.
     */
    fun getRegisteredContentLengthBytes(): Long {
        return when (val m = currentMedia) {
            is MediaSource.LocalFile -> if (m.file.exists()) m.file.length() else -1L
            is MediaSource.ContentUri -> if (m.sizeBytes > 0L) m.sizeBytes else queryContentLength(m.uri)
            else -> -1L
        }
    }

    fun getRegisteredMimeType(): String? {
        return when (val m = currentMedia) {
            is MediaSource.LocalFile -> m.mimeType
            is MediaSource.ContentUri -> m.mimeType
            is MediaSource.RemoteProxy -> m.mimeType
            is MediaSource.RemoteRemux -> m.mimeType
            is MediaSource.SingleSourceAudioRemux -> m.mimeType
            is MediaSource.Dash -> "application/dash+xml"
            null -> null
        }
    }

    /**
     * Remux akışı filmin [offsetMs] noktasından 00:00 olarak başladığında WebVTT zaman damgalarını
     * geriye kaydırır; böylece altyazı TV'de hemen ve doğru zamanda görünür.
     */
    private fun shiftVttTimestamps(vttBytes: ByteArray, offsetMs: Long): ByteArray {
        if (offsetMs <= 0L) return vttBytes
        val text = vttBytes.toString(StandardCharsets.UTF_8)
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
        val timeRe = Regex("""(\d{1,2}):(\d{2}):(\d{2})[.,](\d{3})\s*-->\s*(\d{1,2}):(\d{2}):(\d{2})[.,](\d{3})(.*)""")
        fun toMs(h: String, m: String, s: String, ms: String): Long =
            ((h.toLong() * 60L + m.toLong()) * 60L + s.toLong()) * 1000L + ms.toLong()
        fun fmt(ms: Long): String {
            val t = ms.coerceAtLeast(0L)
            val h = t / 3_600_000L
            val m = (t / 60_000L) % 60L
            val s = (t / 1000L) % 60L
            val milli = t % 1000L
            return String.format(Locale.US, "%02d:%02d:%02d.%03d", h, m, s, milli)
        }
        val sb = StringBuilder(text.length + 32)
        sb.append("WEBVTT\n\n")
        val blocks = text.split(Regex("\n{2,}"))
        for (block in blocks) {
            val lines = block.lines().filter { it.isNotBlank() }
            if (lines.isEmpty()) continue
            val tIdx = lines.indexOfFirst { it.contains("-->") }
            if (tIdx < 0) continue
            val m = timeRe.matchEntire(lines[tIdx].trim()) ?: continue
            val start = toMs(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4]) - offsetMs
            val end = toMs(m.groupValues[5], m.groupValues[6], m.groupValues[7], m.groupValues[8]) - offsetMs
            if (end <= 0L) continue
            val tail = m.groupValues[9]
            sb.append(fmt(start)).append(" --> ").append(fmt(end)).append(tail).append('\n')
            for (i in (tIdx + 1) until lines.size) {
                sb.append(lines[i]).append('\n')
            }
            sb.append('\n')
        }
        return sb.toString().toByteArray(StandardCharsets.UTF_8)
    }

    fun clearSubtitle() {
        currentSubtitleVtt = null
    }

    /**
     * Son örneklemeden bu yana aktarılan byte sayısına göre anlık aktarım hızını (bytes/sec)
     * kilit veya bellek ayırma olmadan hesaplar ve pencereyi sıfırlar.
     */
    fun getAndResetTransferRateBytesPerSec(): Long {
        val now = System.currentTimeMillis()
        val total = totalBytesTransferred.get()
        val prevTime = lastRateSampleTimeMs.getAndSet(now)
        val prevBytes = lastRateSampleBytes.getAndSet(total)
        val elapsedMs = (now - prevTime).coerceAtLeast(1L)
        val deltaBytes = (total - prevBytes).coerceAtLeast(0L)
        val bps = (deltaBytes * 1000L) / elapsedMs
        if (bps > 0L) {
            val mbps = (bps * 8.0) / 1_000_000.0
            CastDiagLogger.log("PROXY", String.format(Locale.US, "Aktarım hızı ≈ %.1f Mbps", mbps))
        }
        return bps
    }

    fun clearMedia() {
        cancelAllRemuxSessions()
        lastRemuxFailed.set(false)
        lastHlsIsFmp4 = false
        currentMedia = null
        currentSubtitleVtt = null
        totalBytesTransferred.set(0L)
        lastRateSampleBytes.set(0L)
        lastRateSampleTimeMs.set(System.currentTimeMillis())
    }

    fun stop() {
        running.set(false)
        boundPort = 0
        clearMedia()
        runCatching { serverChannel?.close() }
        serverChannel = null
        for (client in activeClients) {
            runCatching { client.close() }
        }
        activeClients.clear()
        acceptExecutor?.shutdownNow()
        clientExecutor?.shutdownNow()
        acceptExecutor = null
        clientExecutor = null
    }

    private fun cancelAllRemuxSessions() {
        for (sessionId in activeRemuxSessions.keys.toList()) {
            activeRemuxSessions.remove(sessionId)
            runCatching { FFmpegKit.cancel(sessionId) }
        }
    }

    private fun configureSocket(channel: SocketChannel) {
        runCatching { channel.configureBlocking(true) }
        runCatching { channel.setOption(StandardSocketOptions.TCP_NODELAY, true) }
        runCatching { channel.setOption(StandardSocketOptions.SO_SNDBUF, SOCKET_BUFFER_SIZE) }
        runCatching { channel.setOption(StandardSocketOptions.SO_RCVBUF, SOCKET_BUFFER_SIZE) }
        runCatching { channel.setOption(StandardSocketOptions.SO_KEEPALIVE, true) }
        runCatching { channel.setOption(StandardSocketOptions.IP_TOS, 0xB8) }
    }

    private fun handleClientLoop(client: SocketChannel) {
        try {
            while (running.get() && client.isOpen) {
                val req = readHttpRequest(client) ?: break
                val keepAlive = !req.connectionHeader.equals("close", ignoreCase = true) &&
                    req.httpVersion != "HTTP/1.0"

                if (req.path == MEDIA_PATH || req.path.startsWith(REMUX_PATH_PREFIX) || req.path == HLS_PROXY_PATH) {
                    CastDiagLogger.log("PROXY", "REQ ${req.method} ${req.path} Range=${req.rangeHeader ?: "-"} keepAlive=$keepAlive")
                }
                when {
                    req.method == "OPTIONS" -> {
                        sendOptionsResponse(client, keepAlive)
                    }
                    req.path == SUBTITLE_PATH -> {
                        serveSubtitle(client, req, keepAlive)
                    }
                    req.path == REMUX_INPUT_PATH -> {
                        val canKeepAlive = serveRemuxInput(client, req, keepAlive)
                        if (!canKeepAlive) break
                    }
                    req.path == HLS_PROXY_PATH -> {
                        val canKeepAlive = serveHlsProxy(client, req, keepAlive)
                        if (!canKeepAlive) break
                    }
                    req.path == MEDIA_PATH || req.path.startsWith(REMUX_PATH_PREFIX) -> {
                        val canKeepAlive = serveMedia(client, req, keepAlive)
                        if (!canKeepAlive) break
                    }
                    else -> {
                        sendSimpleStatus(client, 404, "Not Found", keepAlive)
                    }
                }

                if (!keepAlive) break
            }
        } catch (e: IOException) {
            // İstemci bağlantıyı kapattı veya seek sırasında iptal etti
            CastDiagLogger.log("PROXY", "IOException: ${e.message ?: e.javaClass.simpleName}")
        } catch (_: Throwable) {
        } finally {
            activeClients.remove(client)
            runCatching { client.close() }
        }
    }

    private data class HttpRequest(
        val method: String,
        val path: String,
        val query: String,
        val httpVersion: String,
        val headers: Map<String, String>
    ) {
        val rangeHeader: String? get() = headers["range"]
        val connectionHeader: String? get() = headers["connection"]
    }

    private fun readHttpRequest(channel: SocketChannel): HttpRequest? {
        val baos = ByteArrayOutputStream(1024)
        val oneByte = ByteBuffer.allocate(1)
        var tail = 0
        var total = 0

        while (total < MAX_HEADER_BYTES) {
            oneByte.clear()
            val n = channel.read(oneByte)
            if (n <= 0) return null
            val b = oneByte.get(0).toInt() and 0xFF
            baos.write(b)
            total++
            tail = ((tail shl 8) or b)
            if (tail == 0x0D0A0D0A) break // \r\n\r\n
            if ((tail and 0xFFFF) == 0x0A0A) break // \n\n
        }

        val raw = baos.toString(StandardCharsets.ISO_8859_1.name())
        val lines = raw.split(Regex("""\r?\n""")).filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null

        val requestParts = lines[0].trim().split(Regex("""\s+"""))
        if (requestParts.size < 2) return null
        val method = requestParts[0].uppercase()
        val rawPath = requestParts[1]
        val qIdx = rawPath.indexOf('?')
        val path = if (qIdx >= 0) rawPath.substring(0, qIdx) else rawPath
        val query = if (qIdx >= 0) rawPath.substring(qIdx + 1) else ""
        val version = if (requestParts.size >= 3) requestParts[2].uppercase() else "HTTP/1.1"

        val headers = HashMap<String, String>()
        for (i in 1 until lines.size) {
            val idx = lines[i].indexOf(':')
            if (idx > 0) {
                val k = lines[i].substring(0, idx).trim().lowercase()
                val v = lines[i].substring(idx + 1).trim()
                headers[k] = v
            }
        }
        return HttpRequest(method, path, query, version, headers)
    }

    private fun sendOptionsResponse(client: SocketChannel, keepAlive: Boolean) {
        val headers = buildString {
            append("HTTP/1.1 204 No Content\r\n")
            appendCorsHeaders()
            append("Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n")
            append("Access-Control-Allow-Headers: Range, Content-Type, Origin, Accept\r\n")
            append("Content-Length: 0\r\n")
            append("Connection: ").append(if (keepAlive) "keep-alive" else "close").append("\r\n\r\n")
        }
        writeAll(client, headers.toByteArray(StandardCharsets.ISO_8859_1))
    }

    private fun sendSimpleStatus(client: SocketChannel, code: Int, reason: String, keepAlive: Boolean) {
        val headers = buildString {
            append("HTTP/1.1 $code $reason\r\n")
            appendCorsHeaders()
            append("Content-Length: 0\r\n")
            append("Connection: ").append(if (keepAlive) "keep-alive" else "close").append("\r\n\r\n")
        }
        writeAll(client, headers.toByteArray(StandardCharsets.ISO_8859_1))
    }

    private fun serveSubtitle(client: SocketChannel, req: HttpRequest, keepAlive: Boolean) {
        val vtt = currentSubtitleVtt
        if (vtt == null) {
            sendSimpleStatus(client, 404, "Not Found", keepAlive)
            return
        }
        val total = vtt.size.toLong()
        val range = parseRangeHeader(req.rangeHeader, total)
        if (req.rangeHeader != null && range == null) {
            send416(client, total, keepAlive)
            return
        }

        val start = range?.first ?: 0L
        val end = range?.second ?: (total - 1L).coerceAtLeast(0L)
        val contentLength = if (total == 0L) 0L else (end - start + 1L)
        val isPartial = range != null

        val headerStr = buildString {
            append(if (isPartial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
            append("Content-Type: ${SrtToVttConverter.VTT_CONTENT_TYPE}\r\n")
            appendCorsHeaders()
            append("Cache-Control: no-store, no-cache, must-revalidate\r\n")
            append("Pragma: no-cache\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Content-Length: $contentLength\r\n")
            if (isPartial) {
                append("Content-Range: bytes $start-$end/$total\r\n")
            }
            append("Connection: ").append(if (keepAlive) "keep-alive" else "close").append("\r\n\r\n")
        }
        writeAll(client, headerStr.toByteArray(StandardCharsets.ISO_8859_1))

        if (req.method != "HEAD" && contentLength > 0) {
            writeAll(client, vtt, start.toInt(), contentLength.toInt())
        }
    }

    private fun serveMedia(client: SocketChannel, req: HttpRequest, keepAlive: Boolean): Boolean {
        val media = currentMedia
        if (media == null) {
            sendSimpleStatus(client, 404, "Not Found", keepAlive)
            return keepAlive
        }

        return when (media) {
            is MediaSource.LocalFile -> serveLocalFile(client, req, media.file, media.mimeType, keepAlive)
            is MediaSource.ContentUri -> serveContentUri(client, req, media, keepAlive)
            is MediaSource.RemoteProxy -> serveRemoteUrl(client, req, media.url, media.headers, media.mimeType, keepAlive)
            is MediaSource.RemoteRemux -> serveRemoteRemux(client, req, media)
            is MediaSource.SingleSourceAudioRemux -> serveSingleSourceAudioRemux(client, req, media)
            is MediaSource.Dash -> serveDashManifest(client, req, media.manifest, keepAlive)
        }
    }

    private fun serveRemoteRemux(
        client: SocketChannel,
        req: HttpRequest,
        media: MediaSource.RemoteRemux
    ): Boolean {
        if (req.path != media.path) {
            sendSimpleStatus(client, 404, "Not Found", false)
            return false
        }

        if (req.method == "HEAD") {
            val headerStr = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: ${media.mimeType}\r\n")
                appendCorsHeaders()
                append("Accept-Ranges: none\r\n")
                append("transferMode.dlna.org: Streaming\r\n")
                append("contentFeatures.dlna.org: DLNA.ORG_OP=00;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000\r\n")
                append("Connection: close\r\n\r\n")
            }
            writeAll(client, headerStr.toByteArray(StandardCharsets.ISO_8859_1))
            return false
        }

        if (!running.get() || !client.isOpen) {
            return false
        }

        if (isRemuxLikelyIncompatible(media.videoUrl, media.audioUrl, CastProtocol.GOOGLE_CAST)) {
            lastRemuxFailed.set(true)
            onRemuxFailed?.invoke()
            sendSimpleStatus(client, 502, "Bad Gateway", false)
            return false
        }

        val pipePath = FFmpegKitConfig.registerNewFFmpegPipe(context)
        val pipeOpened = AtomicBoolean(false)

        val port = boundPort
        val localVideoUrl = "http://127.0.0.1:$port$REMUX_INPUT_PATH?u=${URLEncoder.encode(media.videoUrl, StandardCharsets.UTF_8.name())}"
        val localAudioUrl = "http://127.0.0.1:$port$REMUX_INPUT_PATH?u=${URLEncoder.encode(media.audioUrl, StandardCharsets.UTF_8.name())}"
        val isWebm = media.mimeType.equals("video/webm", ignoreCase = true) || media.mimeType.equals("video/x-matroska", ignoreCase = true)

        val args = buildList {
            add("-hide_banner")
            add("-loglevel"); add("warning")
            add("-nostdin")
            add("-threads"); add("2")
            add("-analyzeduration"); add("1500000")
            add("-probesize"); add("1500000")
            val seekSec = if (media.startPositionMs > 500L) {
                String.format(Locale.US, "%.3f", media.startPositionMs / 1000.0)
            } else null
            if (seekSec != null) {
                add("-ss"); add(seekSec)
            }
            add("-reconnect"); add("1")
            add("-reconnect_streamed"); add("1")
            add("-reconnect_delay_max"); add("2")
            add("-rw_timeout"); add("15000000")
            add("-i"); add(localVideoUrl)
            if (seekSec != null) {
                add("-ss"); add(seekSec)
            }
            add("-reconnect"); add("1")
            add("-reconnect_streamed"); add("1")
            add("-reconnect_delay_max"); add("2")
            add("-rw_timeout"); add("15000000")
            add("-i"); add(localAudioUrl)
            add("-map"); add("0:v:0")
            add("-map"); add("1:a:0")
            add("-c:v"); add("copy")
            add("-c:a"); add("copy")
            if (isWebm) {
                add("-fflags"); add("+genpts")
                add("-f"); add("matroska")
            } else {
                add("-f"); add("mp4")
                add("-movflags"); add("frag_keyframe+empty_moov+default_base_moof")
            }
            add("-y")
            add(pipePath)
        }.toTypedArray()

        var sessionId = -1L
        var pipeIn: FileInputStream? = null

        try {
            val session = FFmpegKit.executeWithArgumentsAsync(args) {
                if (!pipeOpened.get()) {
                    // FFmpeg pipe'ı açmadan sonlandıysa open(FIFO) kilidini hemen aç
                    runCatching { FileOutputStream(pipePath).close() }
                }
            }
            sessionId = session.sessionId
            activeRemuxSessions[sessionId] = session

            val firstBuf = ByteArray(64 * 1024)
            val firstReadResult = readFirstRemuxBytesWithTimeout(pipePath, pipeOpened, firstBuf) { openedStream ->
                pipeIn = openedStream
            }
            if (firstReadResult <= 0) {
                val tailLogs = session.allLogsAsString.orEmpty()
                    .replace('\n', ' ')
                    .replace('\r', ' ')
                    .takeLast(320)
                    .trim()
                CastDiagLogger.log(
                    "REMUX",
                    "FAIL mime=${media.mimeType} firstRead=$firstReadResult rc=${session.returnCode} video=[${CastDiagLogger.maskStreamMeta(media.videoUrl)}] audio=[${CastDiagLogger.maskStreamMeta(media.audioUrl)}] ffmpeg=${tailLogs.ifBlank { "-" }}"
                )
                Log.w(
                    TAG,
                    "RemoteRemux failed (firstRead=$firstReadResult, rc=${session.returnCode}). " +
                        "failStackTrace=${session.failStackTrace}\nlogs=${session.allLogsAsString}"
                )
                lastRemuxFailed.set(true)
                onRemuxFailed?.invoke()
                if (running.get() && client.isOpen) {
                    sendSimpleStatus(client, 502, "Bad Gateway", false)
                }
                return false
            }
            val firstRead = firstReadResult

            val headerStr = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: ${media.mimeType}\r\n")
                appendCorsHeaders()
                append("Accept-Ranges: none\r\n")
                append("transferMode.dlna.org: Streaming\r\n")
                append("contentFeatures.dlna.org: DLNA.ORG_OP=00;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000\r\n")
                append("Connection: close\r\n\r\n")
            }
            writeAll(client, headerStr.toByteArray(StandardCharsets.ISO_8859_1))

            writeAll(client, firstBuf, 0, firstRead)
            totalBytesTransferred.addAndGet(firstRead.toLong())
            pipeIn?.let { streamWithBuffer(it, client, Long.MAX_VALUE) }
        } finally {
            if (sessionId >= 0L) {
                activeRemuxSessions.remove(sessionId)
                runCatching { FFmpegKit.cancel(sessionId) }
            }
            runCatching { pipeIn?.close() }
            runCatching { FFmpegKitConfig.closeFFmpegPipe(pipePath) }
        }
        return false
    }

    private fun readFirstRemuxBytesWithTimeout(
        pipePath: String,
        pipeOpened: AtomicBoolean,
        firstBuf: ByteArray,
        onOpened: (FileInputStream) -> Unit
    ): Int {
        val exec = clientExecutor ?: return -1
        val fut = exec.submit<Int> {
            val stream = FileInputStream(pipePath)
            onOpened(stream)
            pipeOpened.set(true)
            stream.read(firstBuf)
        }
        return try {
            fut.get(REMUX_FIRST_BYTE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (_: Throwable) {
            fut.cancel(true)
            if (!pipeOpened.get()) {
                runCatching { FileOutputStream(pipePath).close() }
            }
            -1
        }
    }

    private fun serveSingleSourceAudioRemux(
        client: SocketChannel,
        req: HttpRequest,
        media: MediaSource.SingleSourceAudioRemux
    ): Boolean {
        if (req.path != media.path) {
            sendSimpleStatus(client, 404, "Not Found", false)
            return false
        }

        if (req.method == "HEAD") {
            val headerStr = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: ${media.mimeType}\r\n")
                appendCorsHeaders()
                append("Accept-Ranges: none\r\n")
                append("transferMode.dlna.org: Streaming\r\n")
                append("contentFeatures.dlna.org: DLNA.ORG_OP=00;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000\r\n")
                append("Connection: close\r\n\r\n")
            }
            writeAll(client, headerStr.toByteArray(StandardCharsets.ISO_8859_1))
            return false
        }

        if (!running.get() || !client.isOpen) {
            return false
        }

        val freshInputSpec = resolveFfmpegInputSpec(media.sourceUri)
        val isRemoteInput = freshInputSpec.startsWith("http", ignoreCase = true)
        val effectiveInputSpec = if (isRemoteInput) {
            "http://127.0.0.1:$boundPort$REMUX_INPUT_PATH?u=${URLEncoder.encode(freshInputSpec, StandardCharsets.UTF_8.name())}"
        } else {
            freshInputSpec
        }

        fun buildArgs(targetPipe: String, transcodeAac: Boolean, asMkv: Boolean): Array<String> = buildList {
            add("-hide_banner")
            add("-loglevel"); add("warning")
            add("-nostdin")
            add("-threads"); add("2")
            add("-fflags"); add("+genpts")
            if (isRemoteInput) {
                add("-analyzeduration"); add("1500000")
                add("-probesize"); add("1500000")
            } else {
                add("-analyzeduration"); add("800000")
                add("-probesize"); add("800000")
            }
            if (media.startPositionMs > 500L) {
                add("-noaccurate_seek")
                add("-ss"); add(String.format(Locale.US, "%.3f", media.startPositionMs / 1000.0))
            }
            if (isRemoteInput) {
                add("-reconnect"); add("1")
                add("-reconnect_streamed"); add("1")
                add("-reconnect_delay_max"); add("2")
                add("-rw_timeout"); add("15000000")
            }
            add("-i"); add(effectiveInputSpec)
            add("-map"); add("0:v:0")
            add("-map"); add("0:a:${media.audioStreamIndex}?")
            add("-c:v"); add("copy")
            if (transcodeAac || !asMkv) {
                add("-c:a"); add("aac")
                add("-b:a"); add("192k")
                add("-ac"); add("2")
                add("-ar"); add("48000")
                add("-af"); add("aresample=async=1")
                add("-avoid_negative_ts"); add("make_zero")
                if (asMkv) {
                    add("-f"); add("matroska")
                } else {
                    add("-f"); add("mp4")
                    add("-movflags"); add("frag_keyframe+empty_moov+default_base_moof")
                }
            } else {
                add("-c:a"); add("copy")
                add("-avoid_negative_ts"); add("make_zero")
                add("-f"); add("matroska")
            }
            add("-flush_packets"); add("1")
            add("-y")
            add(targetPipe)
        }.toTypedArray()

        var pipePath = FFmpegKitConfig.registerNewFFmpegPipe(context)
        val pipeOpened = AtomicBoolean(false)
        val asMkv = media.mimeType == "video/x-matroska"
        val args = buildArgs(pipePath, media.forceAacTranscode, asMkv)

        var sessionId = -1L
        var pipeIn: FileInputStream? = null

        try {
            var session = FFmpegKit.executeWithArgumentsAsync(args) {
                if (!pipeOpened.get()) {
                    runCatching { FileOutputStream(pipePath).close() }
                }
            }
            sessionId = session.sessionId
            activeRemuxSessions[sessionId] = session

            val firstBuf = ByteArray(16 * 1024)
            var firstRead = readFirstRemuxBytesWithTimeout(pipePath, pipeOpened, firstBuf) { openedStream ->
                pipeIn = openedStream
            }
            // If direct copy failed on an incompatible audio codec (DTS/TrueHD/EAC3/etc.), retry with AAC transcode
            if (firstRead <= 0 && !media.forceAacTranscode && running.get() && client.isOpen) {
                activeRemuxSessions.remove(sessionId)
                runCatching { FFmpegKit.cancel(sessionId) }
                runCatching { pipeIn?.close() }
                pipeIn = null
                runCatching { FFmpegKitConfig.closeFFmpegPipe(pipePath) }

                pipePath = FFmpegKitConfig.registerNewFFmpegPipe(context)
                val retryOpened = AtomicBoolean(false)
                val retrySpec = resolveFfmpegInputSpec(media.sourceUri)
                val retryArgs = buildArgs(pipePath, transcodeAac = true, asMkv = asMkv).map {
                    if (!isRemoteInput && it == effectiveInputSpec) retrySpec else it
                }.toTypedArray()
                session = FFmpegKit.executeWithArgumentsAsync(retryArgs) {
                    if (!retryOpened.get()) {
                        runCatching { FileOutputStream(pipePath).close() }
                    }
                }
                sessionId = session.sessionId
                activeRemuxSessions[sessionId] = session
                firstRead = readFirstRemuxBytesWithTimeout(pipePath, retryOpened, firstBuf) { openedStream ->
                    pipeIn = openedStream
                }
            }
            if (firstRead <= 0) {
                Log.w(
                    TAG,
                    "SingleSourceAudioRemux failed (firstRead=$firstRead, rc=${session.returnCode}). " +
                        "failStackTrace=${session.failStackTrace}\nlogs=${session.allLogsAsString}"
                )
                if (running.get() && client.isOpen) {
                    sendSimpleStatus(client, 502, "Bad Gateway", false)
                }
                return false
            }

            val headerStr = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: ${media.mimeType}\r\n")
                appendCorsHeaders()
                append("Accept-Ranges: none\r\n")
                append("transferMode.dlna.org: Streaming\r\n")
                append("contentFeatures.dlna.org: DLNA.ORG_OP=00;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000\r\n")
                append("Connection: close\r\n\r\n")
            }
            writeAll(client, headerStr.toByteArray(StandardCharsets.ISO_8859_1))
            writeAll(client, firstBuf, 0, firstRead)
            totalBytesTransferred.addAndGet(firstRead.toLong())
            pipeIn?.let { streamWithBuffer(it, client, Long.MAX_VALUE) }
        } finally {
            if (sessionId >= 0L) {
                activeRemuxSessions.remove(sessionId)
                runCatching { FFmpegKit.cancel(sessionId) }
            }
            runCatching { pipeIn?.close() }
            runCatching { FFmpegKitConfig.closeFFmpegPipe(pipePath) }
        }
        return false
    }

    private fun serveRemuxInput(client: SocketChannel, req: HttpRequest, keepAlive: Boolean): Boolean {
        val encodedTarget = parseQueryParam(req.query, "u")
        if (encodedTarget.isNullOrBlank()) {
            sendSimpleStatus(client, 400, "Bad Request", keepAlive)
            return keepAlive
        }
        val targetUrl = runCatching {
            URLDecoder.decode(encodedTarget, StandardCharsets.UTF_8.name())
        }.getOrNull()
        if (targetUrl.isNullOrBlank() || (!targetUrl.startsWith("http://", true) && !targetUrl.startsWith("https://", true))) {
            sendSimpleStatus(client, 400, "Bad Request", keepAlive)
            return keepAlive
        }
        val head = (currentMedia as? MediaSource.Dash)?.heads?.get(targetUrl)
        if (head != null && serveCachedHead(client, req, head, keepAlive)) return keepAlive
        val headers = when (val m = currentMedia) {
            is MediaSource.RemoteRemux -> m.headers
            is MediaSource.SingleSourceAudioRemux -> m.headers
            is MediaSource.RemoteProxy -> m.headers
            is MediaSource.Dash -> m.headers
            else -> emptyMap()
        }
        return serveRemoteUrl(
            client = client,
            req = req,
            targetUrl = targetUrl,
            customHeaders = headers,
            fallbackMimeType = "application/octet-stream",
            keepAlive = keepAlive,
            checkHlsManifest = false
        )
    }

    private fun serveHlsProxy(client: SocketChannel, req: HttpRequest, keepAlive: Boolean): Boolean {
        val encodedTarget = parseQueryParam(req.query, "u")
        if (encodedTarget.isNullOrBlank()) {
            sendSimpleStatus(client, 400, "Bad Request", keepAlive)
            return keepAlive
        }
        val targetUrl = runCatching {
            URLDecoder.decode(encodedTarget, StandardCharsets.UTF_8.name())
        }.getOrNull()
        if (targetUrl.isNullOrBlank() || (!targetUrl.startsWith("http://", true) && !targetUrl.startsWith("https://", true))) {
            sendSimpleStatus(client, 400, "Bad Request", keepAlive)
            return keepAlive
        }

        val headers = (currentMedia as? MediaSource.RemoteProxy)?.headers ?: emptyMap()
        return serveRemoteUrl(client, req, targetUrl, headers, "application/octet-stream", keepAlive)
    }

    private fun serveLocalFile(
        client: SocketChannel,
        req: HttpRequest,
        file: File,
        mimeType: String,
        keepAlive: Boolean
    ): Boolean {
        if (!file.exists() || !file.canRead()) {
            sendSimpleStatus(client, 404, "Not Found", keepAlive)
            return keepAlive
        }
        val total = file.length()
        val range = parseRangeHeader(req.rangeHeader, total)
        if (req.rangeHeader != null && range == null) {
            send416(client, total, keepAlive)
            return keepAlive
        }

        val start = range?.first ?: 0L
        val end = range?.second ?: (total - 1L).coerceAtLeast(0L)
        val contentLength = if (total == 0L) 0L else (end - start + 1L)
        val isPartial = range != null

        sendMediaHeaders(
            client = client,
            isPartial = isPartial,
            mimeType = mimeType,
            contentLength = contentLength,
            start = start,
            end = end,
            total = total,
            keepAlive = keepAlive
        )

        if (req.method == "HEAD" || contentLength <= 0L) return keepAlive

        FileInputStream(file).use { fis ->
            transferFileChannelZeroCopy(fis.channel, start, contentLength, client)
        }
        return keepAlive
    }

    private fun serveContentUri(
        client: SocketChannel,
        req: HttpRequest,
        media: MediaSource.ContentUri,
        keepAlive: Boolean
    ): Boolean {
        val pfd: ParcelFileDescriptor? = runCatching {
            context.contentResolver.openFileDescriptor(media.uri, "r")
        }.getOrNull()

        if (pfd != null) {
            pfd.use { descriptor ->
                FileInputStream(descriptor.fileDescriptor).use { fis ->
                    val fc = fis.channel
                    val total = if (media.sizeBytes > 0L) {
                        media.sizeBytes
                    } else {
                        runCatching { fc.size() }.getOrElse { -1L }
                    }

                    if (total > 0L) {
                        val range = parseRangeHeader(req.rangeHeader, total)
                        if (req.rangeHeader != null && range == null) {
                            send416(client, total, keepAlive)
                            return keepAlive
                        }
                        val start = range?.first ?: 0L
                        val end = range?.second ?: (total - 1L)
                        val contentLength = end - start + 1L
                        val isPartial = range != null

                        val zeroCopyWorked = runCatching {
                            sendMediaHeaders(
                                client = client,
                                isPartial = isPartial,
                                mimeType = media.mimeType,
                                contentLength = contentLength,
                                start = start,
                                end = end,
                                total = total,
                                keepAlive = keepAlive
                            )
                            if (req.method != "HEAD" && contentLength > 0L) {
                                transferFileChannelZeroCopy(fc, start, contentLength, client)
                            }
                            true
                        }.getOrElse { e ->
                            if (e is IOException) throw e
                            false
                        }
                        if (zeroCopyWorked) return keepAlive
                    }
                }
            }
        }

        // Fallback: non-seekable InputStream with 1 MB buffer
        val inputStream = context.contentResolver.openInputStream(media.uri)
        if (inputStream == null) {
            sendSimpleStatus(client, 404, "Not Found", keepAlive)
            return keepAlive
        }
        inputStream.use { stream ->
            val total = media.sizeBytes
            if (total > 0L) {
                val range = parseRangeHeader(req.rangeHeader, total)
                if (req.rangeHeader != null && range == null) {
                    send416(client, total, keepAlive)
                    return keepAlive
                }
                val start = range?.first ?: 0L
                val end = range?.second ?: (total - 1L)
                val contentLength = end - start + 1L
                val isPartial = range != null

                sendMediaHeaders(client, isPartial, media.mimeType, contentLength, start, end, total, keepAlive)
                if (req.method != "HEAD" && contentLength > 0L) {
                    skipFully(stream, start)
                    streamWithBuffer(stream, client, contentLength)
                }
                return keepAlive
            } else {
                val headerStr = buildString {
                    append("HTTP/1.1 200 OK\r\n")
                    append("Content-Type: ${media.mimeType}\r\n")
                    appendCorsHeaders()
                    append("Connection: close\r\n\r\n")
                }
                writeAll(client, headerStr.toByteArray(StandardCharsets.ISO_8859_1))
                if (req.method != "HEAD") {
                    streamWithBuffer(stream, client, Long.MAX_VALUE)
                }
                return false
            }
        }
    }

    private fun serveRemoteUrl(
        client: SocketChannel,
        req: HttpRequest,
        targetUrl: String,
        customHeaders: Map<String, String>,
        fallbackMimeType: String,
        keepAlive: Boolean,
        checkHlsManifest: Boolean = true
    ): Boolean {
        // googlevideo DASH/progressive akışları: açık uçlu (bytes=N-) Range yerine, telefondaki oynatıcının
        // yaptığı gibi sınırlı parçalarla çek. Beklenmeyen durumda (null) eski yola düşülür.
        if (req.method == "GET" && isGoogleVideoPlaybackUrl(targetUrl)) {
            val handled = serveYouTubeChunked(client, req, targetUrl, customHeaders, fallbackMimeType, keepAlive)
            if (handled != null) return handled
        }
        var conn: HttpURLConnection? = null
        try {
            var activeConn: HttpURLConnection = openRemoteConnection(targetUrl, req.method, req.rangeHeader, customHeaders)
            conn = activeConn
            var finalUrl = activeConn.url?.toString() ?: targetUrl
            var status = activeConn.responseCode
            if (status == 403 && YouTubeResolver.isYouTubeStreamUrl(finalUrl)) {
                val diagClient = Regex("""[?&]c=([^&]+)""").find(finalUrl)?.groupValues?.getOrNull(1)
                    ?: Regex("""/c/([^/]+)""").find(finalUrl)?.groupValues?.getOrNull(1)
                    ?: "none"
                val initHdr = YouTubeResolver.buildStreamHeaders(finalUrl, customHeaders)
                val initUa = shortUaTag(initHdr["User-Agent"])
                val initRef = initHdr.keys.any { it.equals("Referer", ignoreCase = true) }
                CastDiagLogger.log("PROXY", "403 DIAG meta=[${CastDiagLogger.maskStreamMeta(finalUrl)}] ua=$initUa ref=$initRef range=${req.rangeHeader ?: "-"}")

                val retryRange = if (req.rangeHeader.equals("bytes=0-", ignoreCase = true)) "bytes=0-4194303" else req.rangeHeader
                val candidates: List<Pair<String, Pair<String?, Map<String, String>>>> = listOf(
                    "noRange" to (null to initHdr),
                    "bounded" to (retryRange to initHdr),
                    "vr" to (req.rangeHeader to mapOf("User-Agent" to YouTubeResolver.ANDROID_VR_UA)),
                    "ios" to (req.rangeHeader to mapOf("User-Agent" to YouTubeResolver.IOS_UA)),
                    "web" to (req.rangeHeader to mapOf(
                        "User-Agent" to YouTubeResolver.USER_AGENT,
                        "Referer" to "https://www.youtube.com/",
                        "Origin" to "https://www.youtube.com"
                    ))
                )
                for ((label, pair) in candidates) {
                    val (rHdr, hdrMap) = pair
                    if (label == "noRange" && req.rangeHeader.isNullOrBlank()) continue
                    if (label == "bounded" && rHdr == req.rangeHeader) continue
                    val attemptConn = runCatching {
                        openRemoteConnectionRaw(targetUrl, req.method, rHdr, hdrMap)
                    }.getOrNull() ?: continue
                    val attemptCode = runCatching { attemptConn.responseCode }.getOrDefault(0)
                    if (attemptCode in 200..299) {
                        activeConn.disconnect()
                        activeConn = attemptConn
                        conn = activeConn
                        finalUrl = attemptConn.url?.toString() ?: targetUrl
                        status = attemptCode
                        CastDiagLogger.log("PROXY", "403 RECOVERED via=$label status=$status c=$diagClient")
                        break
                    } else {
                        CastDiagLogger.log("PROXY", "403 RETRY label=$label -> code=$attemptCode")
                        attemptConn.disconnect()
                    }
                }
            }
            var rawContentType = activeConn.contentType ?: fallbackMimeType
            var contentLength = activeConn.contentLengthLong
            var contentRange = activeConn.getHeaderField("Content-Range")
            var acceptRanges = activeConn.getHeaderField("Accept-Ranges") ?: "bytes"

            if (req.method == "HEAD" && status !in 200..299) {
                activeConn.disconnect()
                activeConn = openRemoteConnection(targetUrl, "GET", "bytes=0-0", customHeaders)
                conn = activeConn
                finalUrl = activeConn.url?.toString() ?: targetUrl
                val probeStatus = activeConn.responseCode
                if (probeStatus in 200..299) {
                    status = 200
                    rawContentType = activeConn.contentType ?: fallbackMimeType
                    contentRange = activeConn.getHeaderField("Content-Range")
                    acceptRanges = activeConn.getHeaderField("Accept-Ranges") ?: "bytes"
                    val totalFromRange = contentRange?.substringAfterLast('/')?.trim()?.toLongOrNull()
                    contentLength = totalFromRange ?: activeConn.contentLengthLong
                } else {
                    status = probeStatus
                }
            }

            if (status == 206 && contentLength < 0L && !contentRange.isNullOrBlank()) {
                val rangeBounds = contentRange.substringAfter("bytes ", "").substringBefore('/').trim()
                val dash = rangeBounds.indexOf('-')
                if (dash > 0) {
                    val s = rangeBounds.substring(0, dash).toLongOrNull()
                    val e = rangeBounds.substring(dash + 1).toLongOrNull()
                    if (s != null && e != null && e >= s) {
                        contentLength = e - s + 1L
                    }
                }
            }

            if (req.method == "HEAD" || status !in 200..299) {
                val isErrorStatus = status !in 200..299
                val isHeadManifest = isHlsUrl(finalUrl) || rawContentType.contains("mpegurl", ignoreCase = true)
                val headCt = resolveProxyContentType(finalUrl, rawContentType, isManifest = isHeadManifest)
                val effectiveAcceptRanges = if (isHeadManifest) "none" else acceptRanges
                val useKeepAlive = !isErrorStatus && keepAlive && (req.method == "HEAD" || contentLength >= 0L)
                val headerStr = buildString {
                    val reason = if (status == 206) "Partial Content" else activeConn.responseMessage ?: "OK"
                    append("HTTP/1.1 $status $reason\r\n")
                    append("Content-Type: $headCt\r\n")
                    appendCorsHeaders()
                    append("Accept-Ranges: $effectiveAcceptRanges\r\n")
                    if (isErrorStatus) {
                        append("Content-Length: 0\r\n")
                    } else if (contentLength >= 0L) {
                        append("Content-Length: $contentLength\r\n")
                    }
                    if (!isErrorStatus && !contentRange.isNullOrBlank()) {
                        append("Content-Range: $contentRange\r\n")
                    }
                    if (!isErrorStatus && !isHeadManifest) {
                        val opFlag = if (acceptRanges.equals("bytes", ignoreCase = true)) "01" else "00"
                        append("transferMode.dlna.org: Streaming\r\n")
                        append("contentFeatures.dlna.org: DLNA.ORG_OP=$opFlag;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000\r\n")
                    }
                    append("Connection: ").append(if (useKeepAlive) "keep-alive" else "close").append("\r\n\r\n")
                }
                writeAll(client, headerStr.toByteArray(StandardCharsets.ISO_8859_1))
                val errSnippet = if (isErrorStatus) {
                    runCatching {
                        activeConn.errorStream?.use { es ->
                            val buf = ByteArray(256)
                            val n = es.read(buf)
                            if (n > 0) String(buf, 0, n, StandardCharsets.UTF_8)
                                .replace('\n', ' ')
                                .replace('\r', ' ')
                                .trim()
                            else ""
                        }.orEmpty()
                    }.getOrDefault("")
                } else ""
                val errPart = if (errSnippet.isNotBlank()) " err=${errSnippet.take(180)}" else ""
                val metaPart = if (isErrorStatus) " meta=[${CastDiagLogger.maskStreamMeta(finalUrl)}]" else ""
                CastDiagLogger.log("PROXY", "RES ${req.method} ${req.path} ext=${guessExtForLog(finalUrl)} status=$status ct=$headCt len=$contentLength tag=${safeUrlTag(finalUrl)}$metaPart$errPart")
                return useKeepAlive
            }

            val shouldCheckHls = checkHlsManifest && (
                isHlsUrl(finalUrl) ||
                    rawContentType.contains("mpegurl", ignoreCase = true) ||
                    rawContentType.startsWith("text/", ignoreCase = true) ||
                    (contentLength in 1L..MAX_HLS_MANIFEST_BYTES.toLong())
                )

            val pushback = PushbackInputStream(activeConn.inputStream, 32)
            var isManifest = false
            if (shouldCheckHls) {
                val peekBuf = ByteArray(32)
                val peekLen = pushback.read(peekBuf)
                if (peekLen > 0) {
                    val peekStr = String(peekBuf, 0, peekLen, StandardCharsets.UTF_8)
                        .trimStart('\uFEFF', ' ', '\t', '\r', '\n')
                    if (peekStr.startsWith("#EXTM3U")) {
                        isManifest = true
                    }
                    pushback.unread(peekBuf, 0, peekLen)
                }
            }

            if (isManifest) {
                val manifestBytes = readUpTo(pushback, MAX_HLS_MANIFEST_BYTES)
                val manifestText = String(manifestBytes, StandardCharsets.UTF_8)
                val hasMap = manifestText.contains("#EXT-X-MAP:", ignoreCase = true)
                val hasTs = manifestText.contains(".ts", ignoreCase = true)
                val hasMp4 = manifestText.contains(".m4s", ignoreCase = true) || manifestText.contains(".mp4", ignoreCase = true)
                val isMaster = manifestText.contains("#EXT-X-STREAM-INF:", ignoreCase = true)
                if (hasMap ||
                    manifestText.contains(".m4s", ignoreCase = true) ||
                    manifestText.contains("format=fmp4", ignoreCase = true)
                ) {
                    lastHlsIsFmp4 = true
                }
                val normalizedManifest = if (isMaster && YouTubeResolver.isYouTubeStreamUrl(finalUrl)) {
                    filterYouTubeMasterPlaylistForCast(manifestText)
                } else {
                    manifestText
                }
                val rewritten = rewriteHlsManifest(normalizedManifest, finalUrl)
                val outBytes = rewritten.toByteArray(StandardCharsets.UTF_8)
                val lineCount = manifestText.count { it == '\n' } + 1
                CastDiagLogger.log(
                    "PROXY",
                    "RES GET ${req.path} ext=.m3u8 status=200 ct=application/vnd.apple.mpegurl master=$isMaster fmp4=$lastHlsIsFmp4 map=$hasMap ts=$hasTs mp4=$hasMp4 lines=$lineCount bytes=${outBytes.size} tag=${safeUrlTag(finalUrl)}"
                )
                val headerStr = buildString {
                    append("HTTP/1.1 200 OK\r\n")
                    append("Content-Type: application/vnd.apple.mpegurl\r\n")
                    appendCorsHeaders()
                    append("Accept-Ranges: none\r\n")
                    append("Content-Length: ${outBytes.size}\r\n")
                    append("Connection: ").append(if (keepAlive) "keep-alive" else "close").append("\r\n\r\n")
                }
                writeAll(client, headerStr.toByteArray(StandardCharsets.ISO_8859_1))
                writeAll(client, outBytes)
                totalBytesTransferred.addAndGet(outBytes.size.toLong())
                return keepAlive
            }

            val finalContentType = resolveProxyContentType(finalUrl, rawContentType, isManifest = false)
            CastDiagLogger.log("PROXY", "RES GET ${req.path} ext=${guessExtForLog(finalUrl)} status=$status ct=$finalContentType len=$contentLength")
            val useKeepAlive = keepAlive && contentLength >= 0L
            val headerStr = buildString {
                val reason = if (status == 206) "Partial Content" else activeConn.responseMessage ?: "OK"
                append("HTTP/1.1 $status $reason\r\n")
                append("Content-Type: $finalContentType\r\n")
                appendCorsHeaders()
                append("Accept-Ranges: $acceptRanges\r\n")
                if (contentLength >= 0L) {
                    append("Content-Length: $contentLength\r\n")
                }
                if (!contentRange.isNullOrBlank()) {
                    append("Content-Range: $contentRange\r\n")
                }
                append("Connection: ").append(if (useKeepAlive) "keep-alive" else "close").append("\r\n\r\n")
            }
            writeAll(client, headerStr.toByteArray(StandardCharsets.ISO_8859_1))

            pushback.use {
                streamWithBuffer(it, client, if (contentLength >= 0L) contentLength else Long.MAX_VALUE)
            }
            return useKeepAlive
        } finally {
            conn?.disconnect()
        }
    }

    /** googlevideo DASH/progressive akış adresi mi? (HLS segment yolları `/videoplayback/...` ile devam eder; onlar hariç.) */
    private fun isGoogleVideoPlaybackUrl(url: String): Boolean {
        val host = runCatching { Uri.parse(url).host?.lowercase(Locale.US) }.getOrNull() ?: return false
        if (host != "googlevideo.com" && !host.endsWith(".googlevideo.com")) return false
        val pathOnly = url.substringBefore('?').substringBefore('#').lowercase(Locale.US)
        return pathOnly.endsWith("/videoplayback")
    }

    /** `bytes=START-` veya `bytes=START-END` -> (START, END | -1). Sonek (`bytes=-N`) ve bozuk değerlerde null. */
    private fun parseOpenRange(header: String?): Pair<Long, Long>? {
        if (header.isNullOrBlank()) return null
        val spec = header.trim()
        if (!spec.startsWith("bytes=", ignoreCase = true)) return null
        val part = spec.substring(6).substringBefore(',').trim()
        val dash = part.indexOf('-')
        if (dash <= 0) return null
        val start = part.substring(0, dash).trim().toLongOrNull() ?: return null
        val endStr = part.substring(dash + 1).trim()
        val end = if (endStr.isEmpty()) -1L else (endStr.toLongOrNull() ?: return null)
        if (start < 0L || (end >= 0L && end < start)) return null
        return start to end
    }

    private fun openYouTubeChunk(
        targetUrl: String,
        pos: Long,
        chunkEnd: Long,
        customHeaders: Map<String, String>
    ): HttpURLConnection {
        val c = openRemoteConnection(targetUrl, "GET", "bytes=$pos-$chunkEnd", customHeaders)
        val st = c.responseCode
        if (st != 206) {
            c.disconnect()
            throw IOException("YouTube parça isteği HTTP $st (pos=$pos)")
        }
        return c
    }

    /**
     * googlevideo `/videoplayback` isteğini sınırlı `Range` parçalarıyla (4 MiB) çekip istemciye (TV / FFmpeg)
     * tek ve kesintisiz bir yanıt olarak sunar. İstemci semantiği değişmez: istenen aralık aynen döner.
     * İlk parça beklenmedik biçimde 206 dönmezse (403, 200, 416...) `null` döner; çağıran eski yola düşer,
     * hata orada günlüğe yazılıp istemciye iletilir.
     */
    private fun serveYouTubeChunked(
        client: SocketChannel,
        req: HttpRequest,
        targetUrl: String,
        customHeaders: Map<String, String>,
        fallbackMimeType: String,
        keepAlive: Boolean
    ): Boolean? {
        val hasRange = !req.rangeHeader.isNullOrBlank()
        val range = if (hasRange) parseOpenRange(req.rangeHeader) else (0L to -1L)
        if (range == null) return null
        val start = range.first
        val requestedEnd = range.second
        val firstEnd = if (requestedEnd >= 0L) {
            minOf(requestedEnd, start + YT_UPSTREAM_CHUNK_BYTES - 1L)
        } else {
            start + YT_UPSTREAM_CHUNK_BYTES - 1L
        }

        val startedAt = System.currentTimeMillis()
        var firstConn: HttpURLConnection? = null
        try {
            firstConn = openRemoteConnection(targetUrl, "GET", "bytes=$start-$firstEnd", customHeaders)
            val status = firstConn.responseCode
            if (status != 206) {
                CastDiagLogger.log("PROXY", "YT-CHUNK ilk istek http=$status start=$start -> standart yol tag=${safeUrlTag(targetUrl)}")
                return null
            }
            val contentRange = firstConn.getHeaderField("Content-Range")
            val total = contentRange?.substringAfterLast('/')?.trim()?.toLongOrNull()
            if (total == null || total <= 0L || start >= total) {
                CastDiagLogger.log("PROXY", "YT-CHUNK toplam boyut okunamadı (Content-Range=${contentRange ?: "-"}) -> standart yol")
                return null
            }
            val endInclusive = if (requestedEnd >= 0L && requestedEnd < total) requestedEnd else total - 1L
            val contentLength = endInclusive - start + 1L
            val finalUrl = firstConn.url?.toString() ?: targetUrl
            val contentType = resolveProxyContentType(finalUrl, firstConn.contentType ?: fallbackMimeType, isManifest = false)

            val headerStr = buildString {
                append(if (hasRange) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
                append("Content-Type: $contentType\r\n")
                appendCorsHeaders()
                append("Accept-Ranges: bytes\r\n")
                append("Content-Length: $contentLength\r\n")
                if (hasRange) {
                    append("Content-Range: bytes $start-$endInclusive/$total\r\n")
                }
                append("Connection: ").append(if (keepAlive) "keep-alive" else "close").append("\r\n\r\n")
            }
            writeAll(client, headerStr.toByteArray(StandardCharsets.ISO_8859_1))
            CastDiagLogger.log(
                "PROXY",
                "TTFB start=$start ${System.currentTimeMillis() - startedAt}ms"
            )
            CastDiagLogger.log(
                "PROXY",
                "RES GET ${req.path} YT-CHUNK status=${if (hasRange) 206 else 200} ct=$contentType len=$contentLength total=$total tag=${safeUrlTag(finalUrl)}"
            )

            val buf = ByteArray(TRANSFER_BUFFER_SIZE)
            var pos = start
            var pending: HttpURLConnection? = firstConn
            firstConn = null
            var prefetcher: ExecutorService? = null
            var nextOpen: java.util.concurrent.Future<HttpURLConnection>? = null
            var nextOpenStart = -1L
            try {
                while (pos <= endInclusive && running.get() && client.isOpen) {
                    val chunkEnd = minOf(endInclusive, pos + YT_UPSTREAM_CHUNK_BYTES - 1L)
                    var prefetched: HttpURLConnection? = nextOpen?.let { f ->
                        nextOpen = null
                        try {
                            f.get(15, java.util.concurrent.TimeUnit.SECONDS)
                        } catch (_: Exception) {
                            f.cancel(true)
                            null
                        }
                    }
                    if (prefetched != null && nextOpenStart != pos) {
                        runCatching { prefetched?.disconnect() }
                        prefetched = null
                    }
                    val c: HttpURLConnection = pending ?: prefetched ?: try {
                        openYouTubeChunk(finalUrl, pos, chunkEnd, customHeaders)
                    } catch (_: IOException) {
                        openYouTubeChunk(targetUrl, pos, chunkEnd, customHeaders)
                    }
                    pending = null

                    val nextStart = chunkEnd + 1L
                    if (nextStart <= endInclusive && running.get() && client.isOpen) {
                        val nextEnd = minOf(endInclusive, nextStart + YT_UPSTREAM_CHUNK_BYTES - 1L)
                        val ex = prefetcher ?: Executors.newSingleThreadExecutor { r ->
                            Thread(r, "yt-chunk-prefetch").apply { isDaemon = true }
                        }.also { prefetcher = it }
                        nextOpenStart = nextStart
                        nextOpen = try {
                            ex.submit(java.util.concurrent.Callable<HttpURLConnection> {
                                try {
                                    openYouTubeChunk(finalUrl, nextStart, nextEnd, customHeaders)
                                } catch (_: IOException) {
                                    openYouTubeChunk(targetUrl, nextStart, nextEnd, customHeaders)
                                }
                            })
                        } catch (_: Exception) {
                            null
                        }
                    }
                val before = pos
                try {
                    val input = c.inputStream
                    var chunkRemaining = chunkEnd - pos + 1L
                    while (chunkRemaining > 0L && running.get() && client.isOpen) {
                        val n = input.read(buf, 0, minOf(buf.size.toLong(), chunkRemaining).toInt())
                        if (n <= 0) break
                        writeAll(client, buf, 0, n)
                        totalBytesTransferred.addAndGet(n.toLong())
                        pos += n
                        chunkRemaining -= n
                    }
                } finally {
                    // Tamamen okunan bağlantı havuza döner; sonraki istek yeni TLS el sıkışması beklemez
                    if (pos > chunkEnd) runCatching { c.inputStream.close() } else c.disconnect()
                }
                if (pos == before && running.get() && client.isOpen) {
                    throw IOException("YouTube parça yanıtı boş (pos=$pos)")
                }
            }
            } finally {
                nextOpen?.let { f ->
                    runCatching {
                        if (f.isDone) f.get().disconnect() else f.cancel(true)
                    }
                }
                prefetcher?.shutdownNow()
                // Tanı: ileri sarmada zamanın nerede geçtiğini görmek için
                CastDiagLogger.log(
                    "PROXY",
                    "DONE start=$start sent=${pos - start}/$contentLength sure=${System.currentTimeMillis() - startedAt}ms"
                )
            }
            return keepAlive
        } finally {
            firstConn?.disconnect()
        }
    }

    private fun readUpTo(input: InputStream, maxBytes: Int): ByteArray {
        val baos = ByteArrayOutputStream(8192)
        val buf = ByteArray(8192)
        var total = 0
        while (total < maxBytes) {
            val n = input.read(buf, 0, minOf(buf.size, maxBytes - total))
            if (n <= 0) break
            baos.write(buf, 0, n)
            total += n
        }
        return baos.toByteArray()
    }

    /**
     * YouTube HLS master playlist'i aynı anda TS (H.264/AAC) ve fMP4/VP9 (itag=60x) varyantlarını
     * karıştırdığında Chromecast Default Media Receiver `IDLE_REASON_ERROR` veriyor.
     * H.264 (`avc1`) varyantları mevcutsa yalnızca onları ve ses/meta satırlarını bırakır.
     */
    private fun filterYouTubeMasterPlaylistForCast(manifest: String): String {
        val lines = manifest.lines()
        val hasAvc1 = lines.any { line ->
            line.startsWith("#EXT-X-STREAM-INF:", ignoreCase = true) &&
                line.contains("avc1", ignoreCase = true)
        }
        if (!hasAvc1) return manifest
        val out = ArrayList<String>(lines.size)
        var skipNextUri = false
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.startsWith("#EXT-X-STREAM-INF:", ignoreCase = true)) {
                val isAvc1 = trimmed.contains("avc1", ignoreCase = true)
                val isIncompatible = trimmed.contains("vp09", ignoreCase = true) ||
                    trimmed.contains("vp9", ignoreCase = true) ||
                    trimmed.contains("av01", ignoreCase = true)
                if (isAvc1 && !isIncompatible) {
                    out.add(line)
                    skipNextUri = false
                } else {
                    skipNextUri = true
                }
                continue
            }
            if (skipNextUri && trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                skipNextUri = false
                continue
            }
            out.add(line)
        }
        return out.joinToString("\n")
    }

    private fun rewriteHlsManifest(manifest: String, baseUrl: String): String {
        val ip = getLocalIpv4Address() ?: "127.0.0.1"
        val port = boundPort
        val proxyPrefix = "http://$ip:$port$HLS_PROXY_PATH?u="
        val base = runCatching { URL(baseUrl) }.getOrNull()

        fun toProxyUrl(rawRef: String): String {
            val trimmed = rawRef.trim()
            if (trimmed.isEmpty()) return rawRef
            val abs = if (base != null) {
                runCatching { URL(base, trimmed).toString() }.getOrElse { trimmed }
            } else {
                trimmed
            }
            return proxyPrefix + URLEncoder.encode(abs, StandardCharsets.UTF_8.name())
        }

        return manifest.lines().joinToString("\n") { line ->
            val trimmed = line.trim()
            when {
                trimmed.isEmpty() -> line
                trimmed.startsWith("#") -> {
                    if (line.contains("URI=\"", ignoreCase = true)) {
                        URI_ATTR_REGEX.replace(line) { m ->
                            "URI=\"${toProxyUrl(m.groupValues[1])}\""
                        }
                    } else {
                        line
                    }
                }
                else -> toProxyUrl(trimmed)
            }
        }
    }

    private fun parseQueryParam(query: String, key: String): String? {
        if (query.isBlank()) return null
        for (pair in query.split('&')) {
            val idx = pair.indexOf('=')
            if (idx > 0 && pair.substring(0, idx) == key) {
                return pair.substring(idx + 1)
            }
        }
        return null
    }

    private fun shortUaTag(ua: String?): String = when {
        ua.isNullOrBlank() -> "EMPTY"
        ua.contains("vr.oculus", ignoreCase = true) -> "VR"
        ua.contains("ios.youtube", ignoreCase = true) -> "IOS"
        ua.contains("android.youtube", ignoreCase = true) -> "AND"
        else -> "WEB"
    }

    private fun openRemoteConnectionRaw(
        targetUrl: String,
        method: String,
        rangeHeader: String?,
        exactHeaders: Map<String, String>,
        redirectDepth: Int = 0
    ): HttpURLConnection {
        val url = URL(targetUrl)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = if (method == "HEAD") "HEAD" else "GET"
            instanceFollowRedirects = false
            connectTimeout = PROXY_CONNECT_TIMEOUT_MS
            readTimeout = PROXY_READ_TIMEOUT_MS
            for ((k, v) in exactHeaders) {
                setRequestProperty(k, v)
            }
            if (!exactHeaders.keys.any { it.equals("Accept-Encoding", ignoreCase = true) }) {
                setRequestProperty("Accept-Encoding", "identity")
            }
            if (!rangeHeader.isNullOrBlank()) {
                setRequestProperty("Range", rangeHeader)
            }
        }
        val code = conn.responseCode
        if (code in 301..308 && code != 304 && redirectDepth < 5) {
            val location = conn.getHeaderField("Location")
            conn.disconnect()
            if (!location.isNullOrBlank()) {
                val resolved = URL(url, location).toString()
                return openRemoteConnectionRaw(resolved, method, rangeHeader, exactHeaders, redirectDepth + 1)
            }
        }
        return conn
    }

    private fun openRemoteConnection(
        targetUrl: String,
        method: String,
        rangeHeader: String?,
        customHeaders: Map<String, String>,
        redirectDepth: Int = 0
    ): HttpURLConnection {
        val effectiveHeaders = YouTubeResolver.buildStreamHeaders(targetUrl, customHeaders)
        val url = URL(targetUrl)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = if (method == "HEAD") "HEAD" else "GET"
            instanceFollowRedirects = false
            connectTimeout = PROXY_CONNECT_TIMEOUT_MS
            readTimeout = PROXY_READ_TIMEOUT_MS
            for ((k, v) in effectiveHeaders) {
                setRequestProperty(k, v)
            }
            if (!effectiveHeaders.keys.any { it.equals("User-Agent", ignoreCase = true) }) {
                setRequestProperty("User-Agent", "MuxMaster/1.0 (Android)")
            }
            if (!effectiveHeaders.keys.any { it.equals("Accept-Encoding", ignoreCase = true) }) {
                setRequestProperty("Accept-Encoding", "identity")
            }
            if (!rangeHeader.isNullOrBlank()) {
                setRequestProperty("Range", rangeHeader)
            }
        }

        val code = conn.responseCode
        if (code in 301..308 && code != 304 && redirectDepth < 5) {
            val location = conn.getHeaderField("Location")
            conn.disconnect()
            if (!location.isNullOrBlank()) {
                val resolved = URL(url, location).toString()
                return openRemoteConnection(resolved, method, rangeHeader, customHeaders, redirectDepth + 1)
            }
        }
        return conn
    }

    private fun sendMediaHeaders(
        client: SocketChannel,
        isPartial: Boolean,
        mimeType: String,
        contentLength: Long,
        start: Long,
        end: Long,
        total: Long,
        keepAlive: Boolean
    ) {
        val headerStr = buildString {
            append(if (isPartial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
            append("Content-Type: $mimeType\r\n")
            appendCorsHeaders()
            append("Accept-Ranges: bytes\r\n")
            append("Content-Length: $contentLength\r\n")
            if (isPartial) {
                append("Content-Range: bytes $start-$end/$total\r\n")
            }
            append("transferMode.dlna.org: Streaming\r\n")
            append("contentFeatures.dlna.org: DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000\r\n")
            append("Connection: ").append(if (keepAlive) "keep-alive" else "close").append("\r\n\r\n")
        }
        writeAll(client, headerStr.toByteArray(StandardCharsets.ISO_8859_1))
        CastDiagLogger.log(
            "PROXY",
            "RESP ${if (isPartial) 206 else 200} mime=$mimeType len=$contentLength${if (isPartial) " range=$start-$end/$total" else ""} transferMode=Streaming DLNA.ORG_OP=01"
        )
    }

    private fun send416(client: SocketChannel, total: Long, keepAlive: Boolean) {
        val headers = buildString {
            append("HTTP/1.1 416 Range Not Satisfiable\r\n")
            appendCorsHeaders()
            append("Content-Range: bytes */$total\r\n")
            append("Content-Length: 0\r\n")
            append("Connection: ").append(if (keepAlive) "keep-alive" else "close").append("\r\n\r\n")
        }
        writeAll(client, headers.toByteArray(StandardCharsets.ISO_8859_1))
    }

    private fun StringBuilder.appendCorsHeaders() {
        append("Access-Control-Allow-Origin: ${SrtToVttConverter.CORS_ALLOW_ORIGIN}\r\n")
        append("Access-Control-Allow-Headers: Range, Content-Type, Origin, Accept\r\n")
        append("Access-Control-Expose-Headers: Content-Length, Content-Range, Accept-Ranges\r\n")
    }

    private fun transferFileChannelZeroCopy(
        fc: FileChannel,
        startOffset: Long,
        bytesToSend: Long,
        dest: SocketChannel
    ) {
        var pos = startOffset
        var remaining = bytesToSend
        var zeroCount = 0
        val fcSize = runCatching { fc.size() }.getOrDefault(Long.MAX_VALUE)
        while (remaining > 0L && running.get() && dest.isOpen) {
            val chunk = minOf(remaining, TRANSFER_CHUNK_SIZE)
            val transferred = fc.transferTo(pos, chunk, dest)
            if (transferred > 0L) {
                pos += transferred
                remaining -= transferred
                zeroCount = 0
                totalBytesTransferred.addAndGet(transferred)
            } else {
                if (pos >= fcSize) break
                zeroCount++
                // Isınmayı önlemek için tekrar eden backpressure durumunda mikro uyku
                if (zeroCount <= 4) Thread.yield() else Thread.sleep(2L)
            }
        }
    }

    private fun streamWithBuffer(input: InputStream, dest: SocketChannel, maxBytes: Long) {
        val rawBuf = ByteArray(TRANSFER_BUFFER_SIZE)
        var remaining = maxBytes
        while (remaining > 0L && running.get() && dest.isOpen) {
            val toRead = minOf(rawBuf.size.toLong(), remaining).toInt()
            val read = input.read(rawBuf, 0, toRead)
            if (read <= 0) break
            writeAll(dest, rawBuf, 0, read)
            totalBytesTransferred.addAndGet(read.toLong())
            if (remaining != Long.MAX_VALUE) {
                remaining -= read
            }
        }
    }

    private fun writeAll(dest: SocketChannel, data: ByteArray, offset: Int = 0, length: Int = data.size) {
        val buf = ByteBuffer.wrap(data, offset, length)
        while (buf.hasRemaining()) {
            val written = dest.write(buf)
            if (written == 0) {
                Thread.yield()
            }
        }
    }

    private fun skipFully(stream: InputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        val skipBuf = ByteArray(64 * 1024)
        while (remaining > 0L) {
            val skipped = stream.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                val read = stream.read(skipBuf, 0, minOf(skipBuf.size.toLong(), remaining).toInt())
                if (read <= 0) break
                remaining -= read
            }
        }
    }

    private fun parseRangeHeader(header: String?, totalLength: Long): Pair<Long, Long>? {
        if (header.isNullOrBlank() || totalLength <= 0L) return null
        val spec = header.trim()
        if (!spec.startsWith("bytes=", ignoreCase = true)) return null
        val rangePart = spec.substring(6).substringBefore(',').trim()
        val dashIdx = rangePart.indexOf('-')
        if (dashIdx < 0) return null

        val startStr = rangePart.substring(0, dashIdx).trim()
        val endStr = rangePart.substring(dashIdx + 1).trim()

        return if (startStr.isEmpty()) {
            val suffix = endStr.toLongOrNull() ?: return null
            if (suffix <= 0L) return null
            val start = (totalLength - suffix).coerceAtLeast(0L)
            start to (totalLength - 1L)
        } else {
            val start = startStr.toLongOrNull() ?: return null
            if (start < 0L || start >= totalLength) return null
            val end = if (endStr.isEmpty()) {
                totalLength - 1L
            } else {
                (endStr.toLongOrNull() ?: return null).coerceAtMost(totalLength - 1L)
            }
            if (end < start) return null
            start to end
        }
    }

    private fun queryContentLength(uri: Uri): Long {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !c.isNull(idx)) {
                        val size = c.getLong(idx)
                        if (size > 0L) return size
                    }
                }
            }
        }
        runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                if (pfd.statSize > 0L) return pfd.statSize
            }
        }
        return -1L
    }

    private fun resolveProxyContentType(url: String, rawContentType: String, isManifest: Boolean): String {
        if (isManifest || isHlsUrl(url) || rawContentType.contains("mpegurl", ignoreCase = true)) {
            return "application/vnd.apple.mpegurl"
        }
        val clean = rawContentType.substringBefore(';').trim().lowercase(Locale.US)
        if (clean.isNotEmpty() && clean != "application/octet-stream" && clean != "binary/octet-stream") {
            return rawContentType
        }
        val decoded = Uri.decode(url).lowercase(Locale.US)
        val pathOnly = url.lowercase(Locale.US).substringBefore('?').substringBefore('#')
        return when {
            pathOnly.endsWith(".ts") || decoded.contains("mime=video/mp2t") -> "video/mp2t"
            pathOnly.endsWith(".m4a") || decoded.contains("mime=audio/mp4") -> "audio/mp4"
            pathOnly.endsWith(".m4s") || pathOnly.endsWith(".mp4") || pathOnly.endsWith(".m4v") || decoded.contains("mime=video/mp4") -> "video/mp4"
            pathOnly.endsWith(".webm") || decoded.contains("mime=video/webm") -> "video/webm"
            else -> rawContentType.ifBlank { "application/octet-stream" }
        }
    }

    private fun guessExtForLog(url: String): String {
        val lower = url.lowercase(Locale.US)
        val pathOnly = lower.substringBefore('?').substringBefore('#')
        return when {
            isHlsUrl(lower) -> ".m3u8"
            pathOnly.endsWith(".ts") -> ".ts"
            pathOnly.endsWith(".m4s") -> ".m4s"
            pathOnly.endsWith(".m4a") -> ".m4a"
            pathOnly.endsWith(".mp4") -> ".mp4"
            pathOnly.endsWith(".mkv") -> ".mkv"
            pathOnly.endsWith(".webm") -> ".webm"
            else -> "stream"
        }
    }

    private fun safeUrlTag(url: String): String {
        val noQuery = url.substringBefore('?').substringBefore('#')
        val host = runCatching { Uri.parse(url).host.orEmpty() }.getOrDefault("")
        val itag = Regex("""/itag/(\d+)""").find(noQuery)?.groupValues?.getOrNull(1)
        val tail = noQuery.substringAfterLast('/').take(24).ifBlank { "-" }
        return buildString {
            append(host.take(28).ifBlank { "-" })
            if (itag != null) append("/itag=").append(itag)
            append('/').append(tail)
        }
    }

    private fun isHlsUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        val pathOnly = lower.substringBefore('?').substringBefore('#')
        if (pathOnly.endsWith(".ts") ||
            pathOnly.endsWith(".m4s") ||
            pathOnly.endsWith(".mp4") ||
            pathOnly.endsWith(".m4a") ||
            pathOnly.endsWith(".m4v") ||
            pathOnly.endsWith(".aac") ||
            pathOnly.endsWith(".webm") ||
            pathOnly.endsWith(".mkv") ||
            pathOnly.endsWith(".key")
        ) {
            return false
        }
        return pathOnly.contains(".m3u8") ||
            lower.contains("/hls/") ||
            lower.contains("master.txt") ||
            lower.contains("playlist.txt") ||
            lower.contains("index.txt") ||
            lower.contains("chunklist")
    }

    private fun guessMimeType(uri: Uri, context: Context): String {
        if (uri.scheme == "content") {
            context.contentResolver.getType(uri)?.let { if (it.isNotBlank()) return it }
        }
        val raw = uri.toString()
        if (isHlsUrl(raw)) return "application/x-mpegURL"
        val pathOnly = raw.lowercase(Locale.US).substringBefore('?').substringBefore('#')
        return when {
            pathOnly.contains(".mkv") -> "video/x-matroska"
            pathOnly.contains(".webm") -> "video/webm"
            pathOnly.endsWith(".ts") -> "video/mp2t"
            pathOnly.contains(".mov") -> "video/quicktime"
            pathOnly.contains(".avi") -> "video/x-msvideo"
            pathOnly.contains(".mp3") -> "audio/mpeg"
            pathOnly.contains(".aac") -> "audio/aac"
            pathOnly.contains(".flac") -> "audio/flac"
            else -> "video/mp4"
        }
    }

    fun getLocalIpv4Address(): String? {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            var fallback: String? = null
            for (iface in Collections.list(interfaces)) {
                if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                val name = iface.name.lowercase()
                val isWifi = name.startsWith("wlan") || name.startsWith("eth") || name.startsWith("ap")
                for (addr in Collections.list(iface.inetAddresses)) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (isWifi) return ip
                        if (fallback == null) fallback = ip
                    }
                }
            }
            fallback
        }.getOrNull()
    }
}
