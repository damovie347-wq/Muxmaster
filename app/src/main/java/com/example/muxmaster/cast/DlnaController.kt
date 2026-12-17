package com.example.muxmaster.cast

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * SSDP (`239.255.255.250:1900`) üzerinden DLNA/UPnP MediaRenderer cihazlarını
 * anında akış (streaming) yöntemiyle keşfeder ve Vestel PF9090 dahil Smart TV'lerle
 * uyumlu SOAP `AVTransport` / `RenderingControl` komutları ile oynatmayı yönetir.
 */
class DlnaController(private val context: Context) {

    companion object {
        private const val SSDP_ADDRESS = "239.255.255.250"
        private const val SSDP_PORT = 1900
        private const val AV_TRANSPORT_SERVICE = "urn:schemas-upnp-org:service:AVTransport:1"
        private const val RENDERING_CONTROL_SERVICE = "urn:schemas-upnp-org:service:RenderingControl:1"
        private const val DLNA_PROTOCOL_FEATURES =
            "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"
    }

    private data class SoapResult(
        val success: Boolean,
        val responseXml: String? = null,
        val errorReason: String? = null
    )

    /**
     * SSDP M-SEARCH paketlerini 2 hızlı burst (0ms ve 250ms) olarak gönderir;
     * gelen her `LOCATION` yanıtını beklemeden paralel IO coroutine'lerinde ayrıştırır
     * ve `MediaRenderer`/`AVTransport` desteği olan cihazları bulunduğu anda [onDeviceFound] ile yayınlar.
     */
    suspend fun discoverDevicesStreaming(
        timeoutMs: Int = 2500,
        onDeviceFound: suspend (CastDevice) -> Unit
    ) = withContext(Dispatchers.IO) {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val multicastLock = runCatching {
            wm?.createMulticastLock("MuxMaster:SsdpLock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()

        val seenLocations = ConcurrentHashMap.newKeySet<String>()
        val seenIds = HashSet<String>()
        val emitMutex = Mutex()
        var socket: DatagramSocket? = null

        try {
            socket = DatagramSocket().apply {
                reuseAddress = true
                soTimeout = 350
            }

            val group = InetAddress.getByName(SSDP_ADDRESS)
            val targets = listOf(
                "urn:schemas-upnp-org:device:MediaRenderer:1",
                AV_TRANSPORT_SERVICE,
                "upnp:rootdevice",
                "ssdp:all"
            )
            val packets = targets.map { st ->
                val query = buildString {
                    append("M-SEARCH * HTTP/1.1\r\n")
                    append("HOST: $SSDP_ADDRESS:$SSDP_PORT\r\n")
                    append("MAN: \"ssdp:discover\"\r\n")
                    append("MX: 2\r\n")
                    append("ST: $st\r\n")
                    append("\r\n")
                }.toByteArray(StandardCharsets.UTF_8)
                DatagramPacket(query, query.size, group, SSDP_PORT)
            }

            coroutineScope {
                // Burst 1 (0ms) + Burst 2 (250ms)
                val activeSocket = socket
                launch(Dispatchers.IO) {
                    for (packet in packets) {
                        runCatching { activeSocket.send(packet) }
                    }
                    delay(250L)
                    for (packet in packets) {
                        if (activeSocket.isClosed) break
                        runCatching { activeSocket.send(packet) }
                    }
                }

                val buf = ByteArray(4096)
                val deadline = System.currentTimeMillis() + timeoutMs
                while (isActive && System.currentTimeMillis() < deadline) {
                    try {
                        val resp = DatagramPacket(buf, buf.size)
                        socket.receive(resp)
                        val text = String(resp.data, 0, resp.length, StandardCharsets.UTF_8)
                        val location = parseLocationHeader(text)
                        if (!location.isNullOrBlank() && seenLocations.add(location)) {
                            launch(Dispatchers.IO) {
                                val dev = fetchAndParseDeviceDescription(location) ?: return@launch
                                emitMutex.withLock {
                                    if (seenIds.add(dev.id)) {
                                        onDeviceFound(dev)
                                    }
                                }
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                        // Timeout dilimi bitti, deadline kontrolüne devam et
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            runCatching { socket?.close() }
            runCatching { multicastLock?.let { if (it.isHeld) it.release() } }
        }
    }

    /**
     * Geriye dönük uyumluluk için tüm keşfedilen DLNA cihazlarını liste olarak döner.
     */
    suspend fun discoverDevices(timeoutMs: Int = 3500): List<CastDevice> {
        val devices = ArrayList<CastDevice>()
        val mutex = Mutex()
        discoverDevicesStreaming(timeoutMs = timeoutMs) { device ->
            mutex.withLock { devices.add(device) }
        }
        return devices
    }

    suspend fun setAVTransportURI(
        device: CastDevice,
        mediaUrl: String,
        title: String,
        mimeType: String,
        subtitleUrl: String? = null,
        contentLengthBytes: Long = -1L
    ): Boolean = setAVTransportURIResult(device, mediaUrl, title, mimeType, subtitleUrl, contentLengthBytes).isSuccess

    /**
     * Vestel PF9090 ve diğer DLNA TV'ler için önce sessizce `Stop` dener,
     * ardından DLNA `protocolInfo` bayraklarıyla `SetAVTransportURI` gönderir.
     * Hata durumunda UPnP hata kodunu içeren net bir [Result.failure] döner.
     */
    suspend fun setAVTransportURIResult(
        device: CastDevice,
        mediaUrl: String,
        title: String,
        mimeType: String,
        subtitleUrl: String? = null,
        contentLengthBytes: Long = -1L
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val controlUrl = device.controlUrl
            ?: return@withContext Result.failure(IllegalStateException("DLNA kontrol adresi (controlURL) bulunamadı"))

        // Önceki oturumdan kalan kilidi temizlemek için sessizce Stop dene
        val stopStartMs = System.currentTimeMillis()
        val stopOk = runCatching { stop(device) }.getOrDefault(false)
        CastDiagLogger.log("DLNA", "Stop (${device.name}) -> ok=$stopOk (${System.currentTimeMillis() - stopStartMs} ms) | controlURL=$controlUrl")

        // Vestel PF9090 ve katı UPnP TV'ler için kademeli DIDL-Lite uyumluluk denemeleri:
        // 1) Tam DLNA bayrakları + altyazı, 2) Basit MIME + altyazısız, 3) Genel wildcard (*), 4) Boş metadata
        val metadataCandidates = listOf(
            buildDidlLiteMetadata(title, mediaUrl, mimeType, subtitleUrl, includeDlnaFeatures = true, contentLengthBytes = contentLengthBytes),
            buildDidlLiteMetadata(title, mediaUrl, mimeType, subtitleUrl = null, includeDlnaFeatures = false, contentLengthBytes = contentLengthBytes),
            buildDidlLiteMetadata(title, mediaUrl, mimeType = "*", subtitleUrl = null, includeDlnaFeatures = false, contentLengthBytes = contentLengthBytes),
            ""
        ).distinct()

        var lastError: String? = null
        val safeMediaUrl = escapeXml(mediaUrl)
        for (didl in metadataCandidates) {
            val body = buildString {
                append("<u:SetAVTransportURI xmlns:u=\"$AV_TRANSPORT_SERVICE\">")
                append("<InstanceID>0</InstanceID>")
                append("<CurrentURI>$safeMediaUrl</CurrentURI>")
                append("<CurrentURIMetaData>${escapeXml(didl)}</CurrentURIMetaData>")
                append("</u:SetAVTransportURI>")
            }
            val t0 = System.currentTimeMillis()
            val res = sendSoapActionDetailed(controlUrl, AV_TRANSPORT_SERVICE, "SetAVTransportURI", body)
            val elapsedMs = System.currentTimeMillis() - t0
            CastDiagLogger.log(
                "DLNA",
                "SetAVTransportURI (${device.name}) ok=${res.success} (${elapsedMs} ms) | URI=$mediaUrl | metaLen=${didl.length} | DIDL=${didl.replace("\n", " ").take(600)}${if (!res.success) " | err=${res.errorReason}" else ""}"
            )
            if (res.success) {
                return@withContext Result.success(Unit)
            }
            lastError = res.errorReason
            Log.w(
                "DlnaController",
                "SetAVTransportURI failed on ${device.name} (metadataLen=${didl.length}, mime=$mimeType, size=$contentLengthBytes): ${res.errorReason}"
            )
        }
        Result.failure(
            IllegalStateException("DLNA SetAVTransportURI başarısız: ${lastError ?: "Bilinmeyen SOAP hatası"}")
        )
    }

    suspend fun play(device: CastDevice): Boolean = playResult(device).isSuccess

    /**
     * `<Speed>1</Speed>` ile Play gönderir; bazı TV'lerin reddetmesi durumunda
     * `GetTransportInfo` durumunu kontrol eder veya `<Speed>` etiketi olmadan tekrar dener.
     */
    suspend fun playResult(device: CastDevice): Result<Unit> = withContext(Dispatchers.IO) {
        val controlUrl = device.controlUrl
            ?: return@withContext Result.failure(IllegalStateException("DLNA kontrol adresi (controlURL) bulunamadı"))

        val bodyWithSpeed = """
            <u:Play xmlns:u="$AV_TRANSPORT_SERVICE">
                <InstanceID>0</InstanceID>
                <Speed>1</Speed>
            </u:Play>
        """.trimIndent()
        val playT0 = System.currentTimeMillis()
        val first = sendSoapActionDetailed(controlUrl, AV_TRANSPORT_SERVICE, "Play", bodyWithSpeed)
        CastDiagLogger.log(
            "DLNA",
            "Play Speed=1 (${device.name}) ok=${first.success} (${System.currentTimeMillis() - playT0} ms)${if (!first.success) " | err=${first.errorReason}" else ""}"
        )
        if (first.success) return@withContext Result.success(Unit)

        // Bazı TV'ler Play'e hata dönse bile akışı başlatmış olabiliyor -> GetTransportInfo ile kontrol et
        val transportState = getTransportInfo(device)
        if (transportState.equals("PLAYING", ignoreCase = true) ||
            transportState.equals("TRANSITIONING", ignoreCase = true)
        ) {
            return@withContext Result.success(Unit)
        }

        // Bazı eski renderer'lar <Speed>1</Speed> yerine Speed etiketsiz Play kabul eder
        val bodyNoSpeed = """
            <u:Play xmlns:u="$AV_TRANSPORT_SERVICE">
                <InstanceID>0</InstanceID>
            </u:Play>
        """.trimIndent()
        val second = sendSoapActionDetailed(controlUrl, AV_TRANSPORT_SERVICE, "Play", bodyNoSpeed)
        if (second.success) return@withContext Result.success(Unit)

        val reason = first.errorReason ?: second.errorReason ?: "Bilinmeyen SOAP hatası"
        Result.failure(IllegalStateException("DLNA Play komutu başarısız: $reason"))
    }

    suspend fun getTransportInfo(device: CastDevice): String? = withContext(Dispatchers.IO) {
        val controlUrl = device.controlUrl ?: return@withContext null
        val body = """
            <u:GetTransportInfo xmlns:u="$AV_TRANSPORT_SERVICE">
                <InstanceID>0</InstanceID>
            </u:GetTransportInfo>
        """.trimIndent()
        val response = sendSoapAction(controlUrl, AV_TRANSPORT_SERVICE, "GetTransportInfo", body)
            ?: return@withContext null
        extractXmlTag(response, "CurrentTransportState")
    }

    suspend fun pause(device: CastDevice): Boolean = withContext(Dispatchers.IO) {
        val controlUrl = device.controlUrl ?: return@withContext false
        val body = """
            <u:Pause xmlns:u="$AV_TRANSPORT_SERVICE">
                <InstanceID>0</InstanceID>
            </u:Pause>
        """.trimIndent()
        sendSoapAction(controlUrl, AV_TRANSPORT_SERVICE, "Pause", body) != null
    }

    suspend fun stop(device: CastDevice): Boolean = withContext(Dispatchers.IO) {
        val controlUrl = device.controlUrl ?: return@withContext false
        val body = """
            <u:Stop xmlns:u="$AV_TRANSPORT_SERVICE">
                <InstanceID>0</InstanceID>
            </u:Stop>
        """.trimIndent()
        sendSoapAction(controlUrl, AV_TRANSPORT_SERVICE, "Stop", body) != null
    }

    suspend fun seek(device: CastDevice, positionMs: Long): Boolean = withContext(Dispatchers.IO) {
        val controlUrl = device.controlUrl ?: return@withContext false
        val target = formatDlnaTime(positionMs.coerceAtLeast(0L))
        val body = """
            <u:Seek xmlns:u="$AV_TRANSPORT_SERVICE">
                <InstanceID>0</InstanceID>
                <Unit>REL_TIME</Unit>
                <Target>$target</Target>
            </u:Seek>
        """.trimIndent()
        sendSoapAction(controlUrl, AV_TRANSPORT_SERVICE, "Seek", body) != null
    }

    suspend fun setVolume(device: CastDevice, volume0to1: Float): Boolean = withContext(Dispatchers.IO) {
        val rcUrl = device.renderingControlUrl ?: return@withContext false
        val volInt = (volume0to1.coerceIn(0f, 1f) * 100f).toInt()
        val body = """
            <u:SetVolume xmlns:u="$RENDERING_CONTROL_SERVICE">
                <InstanceID>0</InstanceID>
                <Channel>Master</Channel>
                <DesiredVolume>$volInt</DesiredVolume>
            </u:SetVolume>
        """.trimIndent()
        sendSoapAction(rcUrl, RENDERING_CONTROL_SERVICE, "SetVolume", body) != null
    }

    suspend fun getPositionInfo(device: CastDevice): Pair<Long, Long>? = withContext(Dispatchers.IO) {
        val controlUrl = device.controlUrl ?: return@withContext null
        val body = """
            <u:GetPositionInfo xmlns:u="$AV_TRANSPORT_SERVICE">
                <InstanceID>0</InstanceID>
            </u:GetPositionInfo>
        """.trimIndent()
        val response = sendSoapAction(controlUrl, AV_TRANSPORT_SERVICE, "GetPositionInfo", body)
            ?: return@withContext null

        val relTime = extractXmlTag(response, "RelTime")?.let(::parseDlnaTimeMs) ?: 0L
        val duration = extractXmlTag(response, "TrackDuration")?.let(::parseDlnaTimeMs) ?: 0L
        relTime to duration
    }

    private fun parseLocationHeader(ssdpResponse: String): String? {
        for (line in ssdpResponse.lines()) {
            val idx = line.indexOf(':')
            if (idx > 0) {
                val key = line.substring(0, idx).trim()
                if (key.equals("LOCATION", ignoreCase = true)) {
                    return line.substring(idx + 1).trim()
                }
            }
        }
        return null
    }

    private fun fetchAndParseDeviceDescription(locationUrl: String): CastDevice? {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(locationUrl)
            conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 2000
                readTimeout = 2000
                requestMethod = "GET"
            }
            if (conn.responseCode !in 200..299) return null
            val xml = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }

            var friendlyName: String? = null
            var manufacturer: String? = null
            var modelName: String? = null
            var udn: String? = null
            var avControlPath: String? = null
            var rcControlPath: String? = null

            var currentServiceType: String? = null
            var currentTag: String? = null

            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(StringReader(xml))

            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        currentTag = parser.name
                        if (currentTag == "service") {
                            currentServiceType = null
                        }
                    }
                    XmlPullParser.TEXT -> {
                        val text = parser.text?.trim().orEmpty()
                        if (text.isNotEmpty()) {
                            when (currentTag) {
                                "friendlyName" -> if (friendlyName == null) friendlyName = text
                                "manufacturer" -> if (manufacturer == null) manufacturer = text
                                "modelName" -> if (modelName == null) modelName = text
                                "UDN" -> if (udn == null) udn = text
                                "serviceType" -> currentServiceType = text
                                "controlURL" -> {
                                    when {
                                        currentServiceType?.contains("AVTransport", ignoreCase = true) == true -> {
                                            avControlPath = text
                                        }
                                        currentServiceType?.contains("RenderingControl", ignoreCase = true) == true -> {
                                            rcControlPath = text
                                        }
                                    }
                                }
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        if (parser.name == "service") {
                            currentServiceType = null
                        }
                        currentTag = null
                    }
                }
                eventType = parser.next()
            }

            if (avControlPath.isNullOrBlank()) return null

            val resolvedAvUrl = URL(url, avControlPath).toString()
            val resolvedRcUrl = rcControlPath?.let { URL(url, it).toString() }
            CastDiagLogger.log("DLNA", "Keşfedildi: ${friendlyName ?: modelName ?: url.host} | AVTransport=$resolvedAvUrl")
            val id = udn ?: locationUrl
            val name = friendlyName ?: modelName ?: url.host

            CastDevice(
                id = "dlna:$id",
                name = name,
                protocol = CastProtocol.DLNA,
                address = url.host,
                port = if (url.port > 0) url.port else 80,
                modelName = modelName,
                manufacturer = manufacturer,
                controlUrl = resolvedAvUrl,
                renderingControlUrl = resolvedRcUrl,
                locationUrl = locationUrl
            )
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun sendSoapAction(
        controlUrl: String,
        serviceType: String,
        actionName: String,
        bodyContent: String
    ): String? {
        val result = sendSoapActionDetailed(controlUrl, serviceType, actionName, bodyContent)
        return if (result.success) result.responseXml.orEmpty() else null
    }

    private fun sendSoapActionDetailed(
        controlUrl: String,
        serviceType: String,
        actionName: String,
        bodyContent: String
    ): SoapResult {
        val envelope = """
            <?xml version="1.0" encoding="utf-8"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
                <s:Body>
                    $bodyContent
                </s:Body>
            </s:Envelope>
        """.trimIndent()

        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(controlUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 4000
                readTimeout = 4000
                doOutput = true
                setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
                setRequestProperty("SOAPACTION", "\"$serviceType#$actionName\"")
                setRequestProperty("Connection", "close")
            }
            conn.outputStream.use { os ->
                os.write(envelope.toByteArray(StandardCharsets.UTF_8))
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val respText = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }
            if (code in 200..299) {
                SoapResult(success = true, responseXml = respText.orEmpty())
            } else {
                val upnpCode = respText?.let { extractXmlTag(it, "errorCode") }
                val upnpDesc = respText?.let { extractXmlTag(it, "errorDescription") }
                val faultStr = respText?.let { extractXmlTag(it, "faultstring") }
                val detail = buildString {
                    append("HTTP $code")
                    if (!upnpCode.isNullOrBlank()) append(", UPnP $upnpCode")
                    if (!upnpDesc.isNullOrBlank()) append(": $upnpDesc")
                    else if (!faultStr.isNullOrBlank()) append(": $faultStr")
                }
                if (!respText.isNullOrBlank()) {
                    Log.w("DlnaController", "SOAP Fault ($actionName) $detail -> ${respText.take(1024)}")
                    CastDiagLogger.log("DLNA", "SOAP Fault ($actionName) HTTP $code | $detail | BODY=${respText.replace("\n", " ").take(1200)}")
                } else {
                    CastDiagLogger.log("DLNA", "SOAP Error ($actionName) $detail | empty body")
                }
                SoapResult(success = false, errorReason = detail)
            }
        } catch (e: Exception) {
            SoapResult(success = false, errorReason = e.message ?: e.javaClass.simpleName)
        } finally {
            conn?.disconnect()
        }
    }

    private fun buildDidlLiteMetadata(
        title: String,
        mediaUrl: String,
        mimeType: String,
        subtitleUrl: String?,
        includeDlnaFeatures: Boolean = true,
        contentLengthBytes: Long = -1L
    ): String {
        val safeTitle = escapeXml(title)
        val safeUrl = escapeXml(mediaUrl)
        val fourthField = if (includeDlnaFeatures) DLNA_PROTOCOL_FEATURES else "*"
        val sizeAttr = if (contentLengthBytes > 0L) " size=\"$contentLengthBytes\"" else ""
        val hasSub = !subtitleUrl.isNullOrBlank()
        val secNs = if (hasSub) "\n                       xmlns:sec=\"http://www.sec.co.kr/\"" else ""
        val subTag = if (hasSub) {
            val safeSub = escapeXml(subtitleUrl!!)
            """
            <res protocolInfo="http-get:*:text/vtt:*">$safeSub</res>
            <sec:CaptionInfoEx sec:type="vtt">$safeSub</sec:CaptionInfoEx>
            """.trimIndent()
        } else {
            ""
        }

        return """
            <DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/"
                       xmlns:dc="http://purl.org/dc/elements/1.1/"
                       xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/"$secNs>
                <item id="0" parentID="-1" restricted="1">
                    <dc:title>$safeTitle</dc:title>
                    <upnp:class>object.item.videoItem</upnp:class>
                    <res protocolInfo="http-get:*:$mimeType:$fourthField"$sizeAttr>$safeUrl</res>
                    $subTag
                </item>
            </DIDL-Lite>
        """.trimIndent()
    }

    private fun escapeXml(value: String): String {
        return value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }

    private fun formatDlnaTime(ms: Long): String {
        val totalSec = ms / 1000L
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    }

    private fun parseDlnaTimeMs(timeStr: String): Long {
        val parts = timeStr.trim().substringBefore('.').split(':')
        if (parts.size != 3) return 0L
        val h = parts[0].toLongOrNull() ?: 0L
        val m = parts[1].toLongOrNull() ?: 0L
        val s = parts[2].toLongOrNull() ?: 0L
        return (h * 3600L + m * 60L + s) * 1000L
    }

    private fun extractXmlTag(xml: String, tagName: String): String? {
        val regex = Regex("<(?:[a-zA-Z0-9_]+:)?$tagName>([^<]*)</(?:[a-zA-Z0-9_]+:)?$tagName>")
        return regex.find(xml)?.groupValues?.getOrNull(1)?.trim()
    }
}
