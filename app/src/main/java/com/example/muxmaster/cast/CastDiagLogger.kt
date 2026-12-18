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
    private const val MAX_ENTRIES = 800
    private val SENSITIVE_PARAMS = setOf(
        "sig", "signature", "lsig", "s", "token", "access_token",
        "key", "api_key", "auth", "cookie", "session", "pot", "ip", "ei", "mh", "sparams"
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

    /**
     * URL'deki hassas verileri gizleyerek teşhis için en kritik bilgileri tek satırda özetler:
     * host, c (istemci), itag, mime, expire kalan süre (sn) ve path sonu.
     */
    fun maskStreamMeta(rawUrl: String?): String {
        if (rawUrl.isNullOrBlank()) return "-"
        return try {
            val uri = Uri.parse(rawUrl)
            val host = uri.host.orEmpty().take(32).ifBlank { "-" }
            val path = uri.encodedPath.orEmpty()
            val cParam = uri.getQueryParameter("c")
                ?: Regex("""/c/([^/]+)""").find(path)?.groupValues?.getOrNull(1)
            val itag = uri.getQueryParameter("itag")
                ?: Regex("""/itag/(\d+)""").find(path)?.groupValues?.getOrNull(1)
            val mime = uri.getQueryParameter("mime")
                ?: Regex("""/mime/([^/]+)""").find(path)?.groupValues?.getOrNull(1)
            val expireSec = (uri.getQueryParameter("expire")
                ?: Regex("""/expire/(\d+)""").find(path)?.groupValues?.getOrNull(1))?.toLongOrNull()
            val expTag = if (expireSec != null) {
                val rem = expireSec - (System.currentTimeMillis() / 1000L)
                "exp=${rem}s"
            } else null
            val tail = path.substringAfterLast('/').take(24).ifBlank { "-" }
            buildList {
                add("host=$host")
                if (!cParam.isNullOrBlank()) add("c=$cParam")
                if (!itag.isNullOrBlank()) add("itag=$itag")
                if (!mime.isNullOrBlank()) add("mime=${mime.take(20)}")
                if (expTag != null) add(expTag)
                add("tail=$tail")
            }.joinToString(" ")
        } catch (_: Exception) {
            rawUrl.take(60)
        }
    }
}
