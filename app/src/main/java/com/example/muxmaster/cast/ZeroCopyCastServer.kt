package com.example.muxmaster.cast

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.StandardSocketOptions
import java.net.URL
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.charset.StandardCharsets
import java.nio.file.StandardOpenOption
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Saf Java NIO (`ServerSocketChannel`, `FileChannel.transferTo`, `TCP_NODELAY`,
 * `HTTP/1.1 Keep-Alive`, `HTTP 206 Partial Content` Byte-Range, 1 MB buffer) tabanlı
 * sıfır-transcode yüksek hızlı yerel HTTP medya ve altyazı sunucusu.
 *
 * - Yerel dosyalar (`file://` ve seekable `content://`): Kernel-to-socket `FileChannel.transferTo`
 *   (sendfile) ile sıfır kopyalama -> 80–100+ MB/sn hedeflenir.
 * - İnternet URL'leri (`http://` / `https://`): Yalnızca `Referer`, `User-Agent`, `Cookie` ve
 *   CORS başlıklarını düzenleyen hafif Reverse Proxy (sıfır video transcode).
 * - `/subtitle.vtt`: `SrtToVttConverter` çıktısını `text/vtt; charset=utf-8` + CORS ile sunar.
 */
class ZeroCopyCastServer(private val context: Context) {

    companion object {
        private const val TRANSFER_BUFFER_SIZE = 1024 * 1024 // 1 MB
        private const val SOCKET_BUFFER_SIZE = 1024 * 1024   // 1 MB
        private const val TRANSFER_CHUNK_SIZE = 8L * 1024L * 1024L // 8 MB per transferTo slice
        private const val MAX_HEADER_BYTES = 32 * 1024
        const val MEDIA_PATH = "/media"
        const val SUBTITLE_PATH = "/subtitle.vtt"
    }

    private sealed class MediaSource {
        data class LocalFile(val file: File, val mimeType: String) : MediaSource()
        data class ContentUri(val uri: Uri, val sizeBytes: Long, val mimeType: String) : MediaSource()
        data class RemoteProxy(
            val url: String,
            val headers: Map<String, String>,
            val mimeType: String
        ) : MediaSource()
    }

    private val running = AtomicBoolean(false)
    private var serverChannel: ServerSocketChannel? = null
    private var acceptExecutor: ExecutorService? = null
    private var clientExecutor: ExecutorService? = null
    private val activeClients = Collections.newSetFromMap(ConcurrentHashMap<SocketChannel, Boolean>())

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
        val mime = request.mimeType ?: guessMimeType(request.mediaUri, context)

        currentMedia = when (request.mediaUri.scheme?.lowercase()) {
            "http", "https" -> MediaSource.RemoteProxy(
                url = request.mediaUri.toString(),
                headers = request.headers,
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

        currentSubtitleVtt = request.subtitleUri?.let { subUri ->
            runCatching { SrtToVttConverter.convertFromUri(context, subUri) }.getOrNull()
        }

        val mediaUrl = "http://$ip:$port$MEDIA_PATH"
        val subtitleUrl = if (currentSubtitleVtt != null) "http://$ip:$port$SUBTITLE_PATH" else null
        return mediaUrl to subtitleUrl
    }

    fun clearMedia() {
        currentMedia = null
        currentSubtitleVtt = null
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

    private fun configureSocket(channel: SocketChannel) {
        runCatching { channel.configureBlocking(true) }
        runCatching { channel.setOption(StandardSocketOptions.TCP_NODELAY, true) }
        runCatching { channel.setOption(StandardSocketOptions.SO_SNDBUF, SOCKET_BUFFER_SIZE) }
        runCatching { channel.setOption(StandardSocketOptions.SO_RCVBUF, 64 * 1024) }
        runCatching { channel.setOption(StandardSocketOptions.SO_KEEPALIVE, true) }
    }

    private fun handleClientLoop(client: SocketChannel) {
        try {
            while (running.get() && client.isOpen) {
                val req = readHttpRequest(client) ?: break
                val keepAlive = !req.connectionHeader.equals("close", ignoreCase = true) &&
                    req.httpVersion != "HTTP/1.0"

                when {
                    req.method == "OPTIONS" -> {
                        sendOptionsResponse(client, keepAlive)
                    }
                    req.path == SUBTITLE_PATH -> {
                        serveSubtitle(client, req, keepAlive)
                    }
                    req.path == MEDIA_PATH || req.path.startsWith("$MEDIA_PATH?") -> {
                        val canKeepAlive = serveMedia(client, req, keepAlive)
                        if (!canKeepAlive) break
                    }
                    else -> {
                        sendSimpleStatus(client, 404, "Not Found", keepAlive)
                    }
                }

                if (!keepAlive) break
            }
        } catch (_: IOException) {
            // İstemci bağlantıyı kapattı veya seek sırasında iptal etti
        } catch (_: Throwable) {
        } finally {
            activeClients.remove(client)
            runCatching { client.close() }
        }
    }

    private data class HttpRequest(
        val method: String,
        val path: String,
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
        val path = rawPath.substringBefore('?')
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
        return HttpRequest(method, path, version, headers)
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
            is MediaSource.RemoteProxy -> serveRemoteProxy(client, req, media, keepAlive)
        }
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

        FileChannel.open(file.toPath(), StandardOpenOption.READ).use { fc ->
            transferFileChannelZeroCopy(fc, start, contentLength, client)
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
                    val detectedSize = runCatching { fc.size() }.getOrElse { -1L }
                    val total = if (detectedSize > 0L) detectedSize else media.sizeBytes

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

    private fun serveRemoteProxy(
        client: SocketChannel,
        req: HttpRequest,
        media: MediaSource.RemoteProxy,
        keepAlive: Boolean
    ): Boolean {
        var conn: HttpURLConnection? = null
        try {
            conn = openRemoteConnection(media.url, req.method, req.rangeHeader, media.headers)
            val status = conn.responseCode
            val contentType = conn.contentType ?: media.mimeType
            val contentLength = conn.contentLengthLong
            val contentRange = conn.getHeaderField("Content-Range")
            val acceptRanges = conn.getHeaderField("Accept-Ranges") ?: "bytes"

            val useKeepAlive = keepAlive && contentLength >= 0L
            val headerStr = buildString {
                val reason = if (status == 206) "Partial Content" else conn.responseMessage ?: "OK"
                append("HTTP/1.1 $status $reason\r\n")
                append("Content-Type: $contentType\r\n")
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

            if (req.method != "HEAD" && status in 200..299) {
                val stream = conn.inputStream
                stream.use {
                    streamWithBuffer(it, client, if (contentLength >= 0L) contentLength else Long.MAX_VALUE)
                }
            }
            return useKeepAlive
        } finally {
            conn?.disconnect()
        }
    }

    private fun openRemoteConnection(
        targetUrl: String,
        method: String,
        rangeHeader: String?,
        customHeaders: Map<String, String>,
        redirectDepth: Int = 0
    ): HttpURLConnection {
        val url = URL(targetUrl)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = if (method == "HEAD") "HEAD" else "GET"
            instanceFollowRedirects = false
            connectTimeout = 15_000
            readTimeout = 30_000
            for ((k, v) in customHeaders) {
                setRequestProperty(k, v)
            }
            if (!customHeaders.keys.any { it.equals("User-Agent", ignoreCase = true) }) {
                setRequestProperty("User-Agent", "MuxMaster/1.0 (Android)")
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
        while (remaining > 0L && running.get() && dest.isOpen) {
            val chunk = minOf(remaining, TRANSFER_CHUNK_SIZE)
            val transferred = fc.transferTo(pos, chunk, dest)
            if (transferred > 0L) {
                pos += transferred
                remaining -= transferred
            } else {
                // Geçici backpressure durumunda kısa bekleme
                Thread.sleep(1)
                if (pos >= fc.size()) break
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
            if (remaining != Long.MAX_VALUE) {
                remaining -= read
            }
        }
    }

    private fun writeAll(dest: SocketChannel, data: ByteArray, offset: Int = 0, length: Int = data.size) {
        val buf = ByteBuffer.wrap(data, offset, length)
        while (buf.hasRemaining()) {
            dest.write(buf)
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

    private fun guessMimeType(uri: Uri, context: Context): String {
        if (uri.scheme == "content") {
            context.contentResolver.getType(uri)?.let { if (it.isNotBlank()) return it }
        }
        val lower = uri.toString().lowercase()
        return when {
            lower.contains(".mkv") -> "video/x-matroska"
            lower.contains(".webm") -> "video/webm"
            lower.contains(".ts") -> "video/mp2t"
            lower.contains(".m3u8") -> "application/x-mpegURL"
            lower.contains(".mov") -> "video/quicktime"
            lower.contains(".avi") -> "video/x-msvideo"
            lower.contains(".mp3") -> "audio/mpeg"
            lower.contains(".aac") -> "audio/aac"
            lower.contains(".flac") -> "audio/flac"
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
