package com.example.muxmaster.cast

import android.net.Uri
import com.example.muxmaster.data.YouTubeResolver
import java.net.HttpURLConnection
import java.net.URL

/**
 * Cast başlamadan önce YouTube akış URL'lerinin GERÇEKTEN indirilebildiğini doğrular.
 *
 * Neden gerekli: googlevideo URL'leri istemciye (c=ANDROID_VR / IOS / ANDROID / WEB...) bağlıdır ve
 * YouTube bir istemciyi aniden kapatabilir (ör. 2026-08-17'den beri ANDROID_VR 1.65.10 PO token
 * olmadan her formatta 403 verir). Telefon oynatıcısında bir hata zinciri (yedek çift, yeniden çözme)
 * olduğundan bu fark edilmez; Cast'te ise tek URL gidiyordu. Burada adaylar, vekil sunucunun
 * kullanacağı BİREBİR aynı başlıklarla küçük bir `Range` isteğiyle denenir ve ilk çalışan seçilir.
 *
 * Her URL iki noktadan denenir: dosya başı ve ~3 MiB ofset (IOS istemcisi URL'leri ilk ~1 MiB sonrası
 * 403 verebiliyor; yalnızca baş kontrolü bunu yakalayamaz).
 *
 * Hiçbir aday doğrulanamazsa (ör. ağ yok) istek DEĞİŞTİRİLMEDEN geri döner; yani eski davranıştan
 * daha kötü bir sonuç üretmez.
 */
internal object YouTubeCastProbe {
    private const val CONNECT_TIMEOUT_MS = 2_500
    private const val READ_TIMEOUT_MS = 2_500
    private const val TOTAL_BUDGET_MS = 10_000L
    private const val PROBE_BYTES = 512L
    private const val DEEP_OFFSET = 3L * 1024L * 1024L
    private const val LOG_TAG = "PROBE"

    /**
     * [request].mediaUri/audioUrl çiftini ve [CastMediaRequest.alternateStreams] yedeklerini sırayla dener.
     * Dönen istek her durumda `alternateStreams = emptyList()` taşır (yeniden doğrulama döngüsü olmaz).
     * Ağ I/O yapar; arka plan iş parçacığında çağrılmalıdır.
     */
    fun chooseWorkingStream(request: CastMediaRequest): CastMediaRequest {
        val base = request.copy(alternateStreams = emptyList(), alternateAudioUrls = emptyList())
        val candidates = ArrayList<Pair<String, String?>>()
        candidates.add(request.mediaUri.toString() to request.audioUrl?.takeIf { it.isNotBlank() })
        for (alt in request.alternateStreams) {
            if (alt.first.isNotBlank() && alt !in candidates) candidates.add(alt)
        }

        // Tüm alternatif ses havuzu (çapraz istemci M4A / Opus karıştırma için)
        val audioPool = ArrayList<String>()
        fun addAudio(u: String?) {
            if (!u.isNullOrBlank() && u !in audioPool) audioPool.add(u)
        }
        for (u in request.alternateAudioUrls) addAudio(u)
        for (cand in candidates) addAudio(cand.second)

        val probeCache = HashMap<String, Boolean>()
        fun checkCached(url: String, role: String): Boolean {
            probeCache[url]?.let { return it }
            val ok = isUsable(url, role)
            probeCache[url] = ok
            return ok
        }

        val deadline = System.currentTimeMillis() + TOTAL_BUDGET_MS
        var chosenVideo: String? = null
        var chosenAudio: String? = null
        var chosenIndex = -1
        var firstWorkingVideo: String? = null
        var firstWorkingVideoIdx = -1

        for (index in candidates.indices) {
            if (System.currentTimeMillis() > deadline) {
                CastDiagLogger.log(LOG_TAG, "Süre bütçesi doldu (aday=$index/${candidates.size})")
                break
            }
            val cand = candidates[index]
            if (!checkCached(cand.first, "video#$index")) continue
            val audio = cand.second
            if (audio == null) {
                chosenVideo = cand.first
                chosenAudio = null
                chosenIndex = index
                break
            }
            if (firstWorkingVideo == null) {
                firstWorkingVideo = cand.first
                firstWorkingVideoIdx = index
            }
            if (checkCached(audio, "audio#$index")) {
                chosenVideo = cand.first
                chosenAudio = audio
                chosenIndex = index
                break
            }
        }

        // Video çalışıyor ama eşleştirilen ses 403 verdiyse: çalışan videoyu diğer seslerle (Opus / M4A / diğer istemci) dene
        if (chosenVideo == null && firstWorkingVideo != null && audioPool.isNotEmpty()) {
            for ((ai, altAudio) in audioPool.withIndex()) {
                if (System.currentTimeMillis() > deadline) break
                if (probeCache[altAudio] == false) continue
                if (checkCached(altAudio, "mixAudio#$ai")) {
                    chosenVideo = firstWorkingVideo
                    chosenAudio = altAudio
                    chosenIndex = firstWorkingVideoIdx
                    CastDiagLogger.log(LOG_TAG, "Çapraz eşleştirme OK: v#${firstWorkingVideoIdx} + a#${ai} ${describe(altAudio)}")
                    break
                }
            }
        }

        if (chosenVideo == null) {
            CastDiagLogger.log(LOG_TAG, "Doğrulanan akış yok -> özgün istekle devam")
            return base
        }
        val origVideo = request.mediaUri.toString()
        val origAudio = request.audioUrl?.takeIf { it.isNotBlank() }
        if (chosenVideo == origVideo && chosenAudio == origAudio) {
            CastDiagLogger.log(LOG_TAG, "Birincil akış doğrulandı")
            return base
        }

        CastDiagLogger.log(LOG_TAG, "Yedek akış seçildi #$chosenIndex muxed=${chosenAudio == null} v=[${describe(chosenVideo)}] a=[${chosenAudio?.let(::describe) ?: "-"}]")
        return if (chosenAudio == null) {
            val mime = if (YouTubeResolver.containerExtensionForUrl(chosenVideo) == "webm") "video/webm" else "video/mp4"
            base.copy(
                mediaUri = Uri.parse(chosenVideo),
                audioUrl = null,
                headers = YouTubeResolver.buildStreamHeaders(chosenVideo, base.headers),
                mimeType = mime
            )
        } else {
            base.copy(
                mediaUri = Uri.parse(chosenVideo),
                audioUrl = chosenAudio,
                headers = YouTubeResolver.buildStreamHeaders(chosenVideo, base.headers)
            )
        }
    }

    private fun isUsable(url: String, role: String): Boolean {
        val head = probeRange(url, 0L)
        if (head !in 200..299) {
            CastDiagLogger.log(LOG_TAG, "$role http=$head (baş) ${describe(url)}")
            return false
        }
        val deep = probeRange(url, DEEP_OFFSET)
        // 416: dosya ofsetten kısa -> engellenmiş değil
        if (deep !in 200..299 && deep != 416) {
            CastDiagLogger.log(LOG_TAG, "$role http=$deep (derin ofset) ${describe(url)}")
            return false
        }
        CastDiagLogger.log(LOG_TAG, "$role ok baş=$head derin=$deep ${describe(url)}")
        return true
    }

    /** HTTP durum kodunu döner; ağ hatasında -1. Vekil sunucuyla aynı başlıkları kullanır. */
    private fun probeRange(url: String, start: Long): Int {
        var conn: HttpURLConnection? = null
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            conn = c
            c.requestMethod = "GET"
            c.instanceFollowRedirects = true
            c.connectTimeout = CONNECT_TIMEOUT_MS
            c.readTimeout = READ_TIMEOUT_MS
            c.useCaches = false
            for ((k, v) in YouTubeResolver.buildStreamHeaders(url)) {
                c.setRequestProperty(k, v)
            }
            c.setRequestProperty("Accept-Encoding", "identity")
            c.setRequestProperty("Range", "bytes=$start-${start + PROBE_BYTES - 1L}")
            val code = c.responseCode
            if (code in 200..299) {
                // İlk baytlar gerçekten geliyor mu? (yanıt başlığı 200 olup gövde kesilebilir)
                c.inputStream.use { input ->
                    val tmp = ByteArray(256)
                    input.read(tmp)
                }
            }
            code
        } catch (_: Exception) {
            -1
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    /** Günlük için güvenli özet: imza/sorgu içermez; yalnızca istemci (c=), itag ve kısa ana makine adı. */
    private fun describe(url: String): String {
        val u = runCatching { Uri.parse(url) }.getOrNull() ?: return "-"
        val c = u.getQueryParameter("c") ?: "?"
        val itag = u.getQueryParameter("itag") ?: "?"
        val host = (u.host ?: "-").take(24)
        return "c=$c itag=$itag host=$host"
    }
}
