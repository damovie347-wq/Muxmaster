package com.example.muxmaster.cast

import android.content.Context
import android.net.Uri
import com.example.muxmaster.data.AppPreferences
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Cast / DLNA / Yerel Proxy için hafif, bellek içi halka tampon (RingBuffer) tanı kaydedicisi.
 *
 * - En fazla [MAX_ENTRIES] satır tutar; taşmada en eski satırı O(1) sürede atar.
 * - Kapalıyken hiçbir biçimlendirme veya bellek ayırma yapmaz (sıfır CPU/RAM/pil yükü).
 * - Hassas URL sorgu parametrelerini (sig/signature/token/key/auth) maskeler.
 */
object CastDiagLogger {
    private const val MAX_ENTRIES = 400
    private val SENSITIVE_PARAMS = setOf(
        "sig", "signature", "lsig", "s", "token", "access_token",
        "key", "api_key", "auth", "cookie", "session"
    )

    private val lock = Any()
    private val buffer = ArrayDeque<String>(MAX_ENTRIES)
    private val timeFmt = ThreadLocal.withInitial {
        SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    }

    @Volatile
    private var enabledFlag: Boolean = false

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    fun init(context: Context) {
        val saved = runCatching { AppPreferences(context).castDiagLogsEnabled }.getOrDefault(false)
        enabledFlag = saved
        _enabled.value = saved
    }

    fun setEnabled(context: Context, isEnabled: Boolean) {
        enabledFlag = isEnabled
        _enabled.value = isEnabled
        runCatching { AppPreferences(context).castDiagLogsEnabled = isEnabled }
        if (isEnabled) {
            log("SYS", "Cast / DLNA tanı logları etkinleştirildi")
        }
    }

    fun isEnabled(): Boolean = enabledFlag

    fun log(tag: String, message: String) {
        if (!enabledFlag) return
        val ts = timeFmt.get()?.format(Date()) ?: ""
        val line = "[$ts] [$tag] $message"
        synchronized(lock) {
            if (buffer.size >= MAX_ENTRIES) {
                buffer.removeFirst()
            }
            buffer.addLast(line)
        }
        _version.value = _version.value + 1L
    }

    fun snapshot(): List<String> = synchronized(lock) {
        buffer.toList()
    }

    fun dumpText(): String = synchronized(lock) {
        if (buffer.isEmpty()) "" else buffer.joinToString("\n")
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
        }
        _version.value = _version.value + 1L
    }

    /**
     * URL'deki hassas imza/token parametrelerini maskeler; domain, path ve
     * teşhis için gerekli parametreleri (mime/itag/ext vb.) korur.
     */
    fun maskUrl(rawUrl: String?): String {
        if (rawUrl.isNullOrBlank()) return "-"
        return try {
            val uri = Uri.parse(rawUrl)
            val host = uri.host ?: return rawUrl.take(120)
            val scheme = uri.scheme ?: "http"
            val portPart = if (uri.port > 0) ":${uri.port}" else ""
            val path = uri.encodedPath.orEmpty().take(80)
            val queryNames = runCatching { uri.queryParameterNames }.getOrDefault(emptySet())
            if (queryNames.isEmpty()) {
                "$scheme://$host$portPart$path"
            } else {
                val safeQuery = queryNames.take(8).joinToString("&") { name ->
                    val lower = name.lowercase(Locale.US)
                    if (lower in SENSITIVE_PARAMS) {
                        "$name=***"
                    } else {
                        val v = uri.getQueryParameter(name).orEmpty().take(24)
                        "$name=$v"
                    }
                }
                val more = if (queryNames.size > 8) "&..." else ""
                "$scheme://$host$portPart$path?$safeQuery$more"
            }
        } catch (_: Exception) {
            rawUrl.take(120)
        }
    }
}
