package com.example.muxmaster.cast

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Xml
import kotlinx.coroutines.Dispatchers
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

/**
 * SSDP (`239.255.255.250:1900`) üzerinden DLNA/UPnP MediaRenderer cihazlarını keşfeder
 * ve SOAP `AVTransport` / `RenderingControl` komutları ile oynatmayı yönetir.
 */
class DlnaController(private val context: Context) {

    companion object {
        private const val SSDP_ADDRESS = "239.255.255.250"
        private const val SSDP_PORT = 1900
        private const val AV_TRANSPORT_SERVICE = "urn:schemas-upnp-org:service:AVTransport:1"
        private const val RENDERING_CONTROL_SERVICE = "urn:schemas-upnp-org:service:RenderingControl:1"
    }

    suspend fun discoverDevices(timeoutMs: Int = 3500): List<CastDevice> = withContext(Dispatchers.IO) {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val multicastLock = runCatching {
            wm?.createMulticastLock("MuxMaster:SsdpLock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()

        val locations = LinkedHashSet<String>()
        var socket: DatagramSocket? = null

        try {
            socket = DatagramSocket().apply {
                reuseAddress = true
                soTimeout = 700
            }

            val group = InetAddress.getByName(SSDP_ADDRESS)
            val targets = listOf(
                "urn:schemas-upnp-org:device:MediaRenderer:1",
                AV_TRANSPORT_SERVICE
            )
            for (st in targets) {
                val query = buildString {
                    append("M-SEARCH * HTTP/1.1\r\n")
                    append("HOST: $SSDP_ADDRESS:$SSDP_PORT\r\n")
                    append("MAN: \"ssdp:discover\"\r\n")
                    append("MX: 2\r\n")
                    append("ST: $st\r\n")
                    append("\r\n")
                }.toByteArray(StandardCharsets.UTF_8)
                val packet = DatagramPacket(query, query.size, group, SSDP_PORT)
                runCatching { socket.send(packet) }
            }

            val buf = ByteArray(4096)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                try {
                    val resp = DatagramPacket(buf, buf.size)
                    socket.receive(resp)
                    val text = String(resp.data, 0, resp.length, StandardCharsets.UTF_8)
                    val location = parseLocationHeader(text)
                    if (!location.isNullOrBlank()) {
                        locations.add(location)
                    }
                } catch (_: SocketTimeoutException) {
                    // Timeout dilimi bitti, deadline kontrolüne devam et
                }
            }
        } catch (_: Exception) {
        } finally {
            runCatching { socket?.close() }
            runCatching { multicastLock?.let { if (it.isHeld) it.release() } }
        }

        val devices = ArrayList<CastDevice>()
        val seenIds = HashSet<String>()
        for (loc in locations) {
            val dev = fetchAndParseDeviceDescription(loc) ?: continue
            if (seenIds.add(dev.id)) {
                devices.add(dev)
            }
        }
        devices
    }

    suspend fun setAVTransportURI(
        device: CastDevice,
        mediaUrl: String,
        title: String,
        mimeType: String,
        subtitleUrl: String? = null
    ): Boolean = withContext(Dispatchers.IO) {
        val controlUrl = device.controlUrl ?: return@withContext false
        val didl = buildDidlLiteMetadata(title, mediaUrl, mimeType, subtitleUrl)
        val body = buildString {
            append("<u:SetAVTransportURI xmlns:u=\"$AV_TRANSPORT_SERVICE\">")
            append("<InstanceID>0</InstanceID>")
            append("<CurrentURI>${escapeXml(mediaUrl)}</CurrentURI>")
            append("<CurrentURIMetaData>${escapeXml(didl)}</CurrentURIMetaData>")
            append("</u:SetAVTransportURI>")
        }
        sendSoapAction(controlUrl, AV_TRANSPORT_SERVICE, "SetAVTransportURI", body) != null
    }

    suspend fun play(device: CastDevice): Boolean = withContext(Dispatchers.IO) {
        val controlUrl = device.controlUrl ?: return@withContext false
        val body = """
            <u:Play xmlns:u="$AV_TRANSPORT_SERVICE">
                <InstanceID>0</InstanceID>
                <Speed>1</Speed>
            </u:Play>
        """.trimIndent()
        sendSoapAction(controlUrl, AV_TRANSPORT_SERVICE, "Play", body) != null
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
                connectTimeout = 2500
                readTimeout = 2500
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
            }
            conn.outputStream.use { os ->
                os.write(envelope.toByteArray(StandardCharsets.UTF_8))
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val respText = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }
            if (code in 200..299) respText.orEmpty() else null
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun buildDidlLiteMetadata(
        title: String,
        mediaUrl: String,
        mimeType: String,
        subtitleUrl: String?
    ): String {
        val safeTitle = escapeXml(title)
        val safeUrl = escapeXml(mediaUrl)
        val dlnaFeatures = "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"
        val subTag = if (!subtitleUrl.isNullOrBlank()) {
            val safeSub = escapeXml(subtitleUrl)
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
                       xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/"
                       xmlns:sec="http://www.sec.co.kr/">
                <item id="0" parentID="-1" restricted="1">
                    <dc:title>$safeTitle</dc:title>
                    <upnp:class>object.item.videoItem</upnp:class>
                    <res protocolInfo="http-get:*:$mimeType:$dlnaFeatures">$safeUrl</res>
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
