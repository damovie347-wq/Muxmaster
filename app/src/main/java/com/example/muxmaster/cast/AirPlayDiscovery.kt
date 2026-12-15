package com.example.muxmaster.cast

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

/**
 * Android `NsdManager` (`_airplay._tcp.`) ile yerel ağdaki AirPlay alıcılarını keşfeder
 * ve temel AirPlay HTTP kontrol komutlarını (`/play`, `/rate`, `/scrub`, `/stop`, `/volume`) gönderir.
 */
class AirPlayDiscovery(context: Context) {

    companion object {
        private const val SERVICE_TYPE = "_airplay._tcp."
    }

    private val nsdManager = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val discoveredMap = ConcurrentHashMap<String, CastDevice>()

    private val _devices = MutableStateFlow<List<CastDevice>>(emptyList())
    val devices: StateFlow<List<CastDevice>> = _devices.asStateFlow()

    private var discoveryListener: NsdManager.DiscoveryListener? = null

    fun startDiscovery() {
        val mgr = nsdManager ?: return
        stopDiscovery()
        discoveredMap.clear()
        _devices.value = emptyList()

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceType?.contains("airplay", ignoreCase = true) == true) {
                    resolveServiceInfo(mgr, serviceInfo)
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val id = "airplay:${serviceInfo.serviceName}"
                discoveredMap.remove(id)
                _devices.value = discoveredMap.values.toList()
            }

            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                stopDiscovery()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }

        discoveryListener = listener
        runCatching {
            mgr.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    fun stopDiscovery() {
        val mgr = nsdManager ?: return
        val listener = discoveryListener ?: return
        discoveryListener = null
        runCatching { mgr.stopServiceDiscovery(listener) }
    }

    @Suppress("DEPRECATION")
    private fun resolveServiceInfo(mgr: NsdManager, serviceInfo: NsdServiceInfo) {
        runCatching {
            mgr.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {}

                override fun onServiceResolved(info: NsdServiceInfo) {
                    val host = info.host?.hostAddress ?: return
                    val port = info.port
                    val name = info.serviceName ?: host
                    val id = "airplay:$name"
                    val device = CastDevice(
                        id = id,
                        name = name,
                        protocol = CastProtocol.AIRPLAY,
                        address = host,
                        port = port,
                        modelName = "AirPlay Receiver"
                    )
                    discoveredMap[id] = device
                    _devices.value = discoveredMap.values.toList()
                }
            })
        }
    }

    suspend fun playUrl(
        device: CastDevice,
        mediaUrl: String,
        startPositionFraction: Double = 0.0
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val body = "Content-Location: $mediaUrl\nStart-Position: $startPositionFraction\n"
        sendAirPlayRequest(
            device = device,
            method = "POST",
            path = "/play",
            contentType = "text/parameters",
            body = body
        )
    }

    suspend fun setRate(device: CastDevice, rate: Float): Result<Unit> = withContext(Dispatchers.IO) {
        sendAirPlayRequest(device, "POST", "/rate?value=$rate")
    }

    suspend fun seek(device: CastDevice, positionSeconds: Double): Result<Unit> = withContext(Dispatchers.IO) {
        sendAirPlayRequest(device, "POST", "/scrub?position=$positionSeconds")
    }

    suspend fun stop(device: CastDevice): Result<Unit> = withContext(Dispatchers.IO) {
        sendAirPlayRequest(device, "POST", "/stop")
    }

    suspend fun setVolume(device: CastDevice, volume0to1: Float): Result<Unit> = withContext(Dispatchers.IO) {
        val v = volume0to1.coerceIn(0f, 1f)
        sendAirPlayRequest(device, "POST", "/volume?volume=$v")
    }

    suspend fun getPlaybackInfo(device: CastDevice): Pair<Long, Long>? = withContext(Dispatchers.IO) {
        val base = "http://${device.address}:${device.port}"
        var conn: HttpURLConnection? = null
        try {
            conn = (URL("$base/playback-info").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 2500
                readTimeout = 2500
            }
            if (conn.responseCode !in 200..299) return@withContext null
            val xml = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            val durationSec = extractPlistReal(xml, "duration") ?: 0.0
            val positionSec = extractPlistReal(xml, "position") ?: 0.0
            (positionSec * 1000.0).toLong() to (durationSec * 1000.0).toLong()
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun sendAirPlayRequest(
        device: CastDevice,
        method: String,
        path: String,
        contentType: String? = null,
        body: String? = null
    ): Result<Unit> {
        val target = "http://${device.address}:${device.port}$path"
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(target).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 4000
                readTimeout = 4000
                setRequestProperty("User-Agent", "MediaControl/1.0")
                if (contentType != null) {
                    setRequestProperty("Content-Type", contentType)
                }
                if (body != null) {
                    doOutput = true
                    outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
                }
            }
            val code = conn.responseCode
            when {
                code in 200..299 -> Result.success(Unit)
                code == 401 || code == 403 -> Result.failure(
                    IllegalStateException("AirPlay cihazı PIN/HomeKit eşleştirmesi gerektiriyor (HTTP $code)")
                )
                else -> Result.failure(
                    IllegalStateException("AirPlay isteği başarısız oldu (HTTP $code)")
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    private fun extractPlistReal(plist: String, key: String): Double? {
        val regex = Regex("""<key>$key</key>\s*<real>([0-9.]+)</real>""")
        return regex.find(plist)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
    }
}
