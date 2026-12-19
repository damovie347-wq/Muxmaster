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
 * Çözülen URL setinin sağlıklı olup olmadığı çözümleme anına bağlıdır: aynı videoda bir çözümlemenin ses akışı
 * derin ofsette 403 verirken birkaç saniye sonraki çözümleme sorunsuz çalışabilir (log: aynı URL seti her
 * tıklamada aynı şekilde bozuk kalıyor, yeniden çözünce düzeliyor). Bu yüzden hiçbir aday doğrulanamazsa
 * [CastMediaRequest.refreshStreams] ile YouTube bağlantısı otomatik YENİDEN ÇÖZÜLÜP tekrar doğrulanır.
 *
 * Hiçbir aday doğrulanamazsa (ör. ağ yok) istek DEĞİŞTİRİLMEDEN geri döner; yani eski davranıştan
 * daha kötü bir sonuç üretmez.
 */
internal object YouTubeCastProbe {
    private const val CONNECT_TIMEOUT_MS = 4_000
    private const val READ_TIMEOUT_MS = 4_000
    private const val TOTAL_BUDGET_MS = 15_000L
    /** Yeniden çözme turlarının üst sınırı ve toplam süre bütçesi (Cast ekranında "bağlanıyor" görünür). */
    private const val MAX_REFRESH_ROUNDS = 5
    private const val REFRESH_TOTAL_BUDGET_MS = 75_000L
    private const val MIN_TIME_FOR_ANOTHER_ROUND_MS = 9_000L
    private const val PROBE_BYTES = 512L
    private const val DEEP_OFFSET = 3L * 1024L * 1024L
    private const val LOG_TAG = "PROBE"

    /**
     * [request].mediaUri/audioUrl çiftini ve [CastMediaRequest.alternateStreams] yedeklerini sırayla dener.
     * Hiçbiri doğrulanamazsa ve [CastMediaRequest.refreshStreams] varsa YouTube bağlantısı yeniden çözülüp
     * taze URL seti aynı şekilde denenir (en fazla [MAX_REFRESH_ROUNDS] tur, [REFRESH_TOTAL_BUDGET_MS] bütçe).
     * Dönen istek her durumda `alternateStreams = emptyList()` ve `refreshStreams = null` taşır
     * (yeniden doğrulama döngüsü olmaz). Ağ I/O yapar; arka plan iş parçacığında çağrılmalıdır.
     */
    fun chooseWorkingStream(request: CastMediaRequest): CastMediaRequest {
        val refresh = request.refreshStreams
        val original = request.copy(alternateStreams = emptyList(), refreshStreams = null)

        val first = probeCandidates(request)
        if (first != null) return first

        if (refresh == null) {
            CastDiagLogger.log(LOG_TAG, "Doğrulanan akış yok -> özgün istekle devam")
            return original
        }

        val refreshDeadline = System.currentTimeMillis() + REFRESH_TOTAL_BUDGET_MS
        var round = 0
        while (round < MAX_REFRESH_ROUNDS &&
            refreshDeadline - System.currentTimeMillis() > MIN_TIME_FOR_ANOTHER_ROUND_MS
        ) {
            round++
            CastDiagLogger.log(LOG_TAG, "Doğrulanan akış yok -> YouTube yeniden çözülüyor (tur $round/$MAX_REFRESH_ROUNDS)")
            val fresh = try {
                refresh()
            } catch (e: Exception) {
                CastDiagLogger.log(LOG_TAG, "Yeniden çözme hatası: ${e.javaClass.simpleName}")
                null
            }
            if (fresh == null) {
                CastDiagLogger.log(LOG_TAG, "Yeniden çözme sonuç vermedi (tur $round)")
                continue
            }
            val picked = probeCandidates(fresh)
            if (picked != null) {
                CastDiagLogger.log(LOG_TAG, "Taze URL seti doğrulandı (tur $round)")
                return picked
            }
        }

        CastDiagLogger.log(LOG_TAG, "Yeniden çözmeyle de doğrulanan akış yok -> özgün istekle devam")
        return original
    }

    /**
     * Tek bir URL seti için adayları (birincil çift + yedekler) sırayla dener. İlk doğrulanan çiftle
     * güncellenmiş isteği döner; hiçbiri doğrulanamazsa `null`.
     */
    private fun probeCandidates(request: CastMediaRequest): CastMediaRequest? {
        val base = request.copy(alternateStreams = emptyList(), refreshStreams = null)
        val candidates = ArrayList<Pair<String, String?>>()
        candidates.add(request.mediaUri.toString() to request.audioUrl?.takeIf { it.isNotBlank() })
        for (alt in request.alternateStreams) {
            if (alt.first.isNotBlank() && alt !in candidates) candidates.add(alt)
        }

        val deadline = System.currentTimeMillis() + TOTAL_BUDGET_MS
        var chosenIndex = -1
        for (index in candidates.indices) {
            if (System.currentTimeMillis() > deadline) {
                CastDiagLogger.log(LOG_TAG, "Süre bütçesi doldu (aday=$index/${candidates.size})")
                break
            }
            val cand = candidates[index]
            if (!isUsable(cand.first, "video#$index")) continue
            val audio = cand.second
            if (audio != null && !isUsable(audio, "audio#$index")) continue
            chosenIndex = index
            break
        }

        if (chosenIndex < 0) return null
        if (chosenIndex == 0) {
            CastDiagLogger.log(LOG_TAG, "Birincil akış doğrulandı")
            return base
        }

        val picked = candidates[chosenIndex]
        val pickedVideo = picked.first
        val pickedAudio = picked.second
        CastDiagLogger.log(LOG_TAG, "Yedek akış seçildi #$chosenIndex muxed=${pickedAudio == null} ${describe(pickedVideo)}")
        return if (pickedAudio == null) {
            val mime = if (YouTubeResolver.containerExtensionForUrl(pickedVideo) == "webm") "video/webm" else "video/mp4"
            base.copy(
                mediaUri = Uri.parse(pickedVideo),
                audioUrl = null,
                headers = YouTubeResolver.buildStreamHeaders(pickedVideo, base.headers),
                mimeType = mime
            )
        } else {
            base.copy(
                mediaUri = Uri.parse(pickedVideo),
                audioUrl = pickedAudio,
                headers = YouTubeResolver.buildStreamHeaders(pickedVideo, base.headers)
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
