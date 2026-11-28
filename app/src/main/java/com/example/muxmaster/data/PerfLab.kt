package com.example.muxmaster.data

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.abs

/**
 * GERÇEK ÖLÇÜM — "ne kadar hızlandı?" raporu.
 *
 * Buradaki bütün sayılar cihazda ÖLÇÜLEREK üretilir, tahmin edilmez:
 *
 * 1) TOPLAM SÜRE: işlem başlarken [start] ile alınan saatten [elapsedMs] ile hesaplanır.
 * 2) HIZ: işlenen bayt / süre (MB/sn).
 * 3) ÖNCEKİ İŞ: aynı işlemde (kesme/bölme/mux) benzer boyutlu (±%15) en son ölçüm
 *    cihazda saklanır ve yenisiyle karşılaştırılır. Böylece "önce şu kadardı, şimdi
 *    bu, %şu daha hızlı" cümlesi gerçek veriye dayanır. İlk çalıştırmada kıyas
 *    gösterilmez (uydurma yüzde yazılmaz), yalnızca ölçüm gösterilir.
 * 4) KOPYALAMA KAZANCI: yeni hızlı kopyalama ile eski 4 MB tamponlu kopyalama,
 *    aynı dosyanın 8 MB'lık gerçek bir dilimi üzerinde ARDIŞIK olarak ölçülür
 *    ([measureCopyGain]). Fark, işlem süresindeki kopyalama payıyla çarpılarak
 *    toplam kazanca çevrilir; bu da ölçülen değerlerden türetilir.
 */
object PerfLab {

    private const val PREFS = "muxmaster_perf"
    private const val KEY_PREFIX = "samples_"
    private const val MAX_SAMPLES = 6

    /** Kopyalama probu için okunan dilim: 8 MB. */
    private const val PROBE_BYTES = 8L * 1024L * 1024L

    /** Önceki ölçümün "benzer boyut" sayılma sınırı (±%15). */
    private const val COMPARABLE_RATIO = 0.15

    fun start(): Long = System.nanoTime()

    fun elapsedMs(startNs: Long): Long =
        ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)

    /** Eski/yeni kopyalama yolunun aynı dilimde ölçülen hızları. */
    data class CopyGain(
        val legacyMs: Long,
        val fastMs: Long,
        val legacyMbPerSec: Double,
        val fastMbPerSec: Double
    ) {
        /** Yeni yolun eski yola göre kaç kat hızlı olduğu (1.0 = fark yok). */
        val factor: Double get() = if (legacyMbPerSec > 0.0) fastMbPerSec / legacyMbPerSec else 1.0
    }

    /**
     * Aynı dosyanın ilk [PROBE_BYTES] baytını iki yolla (eski 4 MB tamponlu döngü ve
     * yeni kanal kopyası) yazıp süreleri ölçer. Yaklaşık 8-40 ms sürer; dosya
     * önbellekte olduğu için işlemi yavaşlatmaz.
     */
    fun measureCopyGain(context: Context, src: File): CopyGain? {
        return try {
            if (!src.exists() || src.length() <= 0L) return null
            val sample = if (src.length() < PROBE_BYTES) src.length() else PROBE_BYTES
            if (sample < 2L * 1024L * 1024L) return null
            val dir = File(context.cacheDir, "perf_probe").also { it.mkdirs() }
            val stamp = System.currentTimeMillis()
            val legacyFile = File(dir, "legacy_$stamp.bin")
            val fastFile = File(dir, "fast_$stamp.bin")

            val t0 = System.nanoTime()
            val legacyOk = FileOutputStream(legacyFile).use { FastCopy.legacyCopyTo(src, it, sample) }
            val legacyNs = System.nanoTime() - t0

            val t1 = System.nanoTime()
            val fastOk = FileOutputStream(fastFile).use { FastCopy.copyTo(src, it, sample) }
            val fastNs = System.nanoTime() - t1

            val legacySize = legacyFile.length()
            val fastSize = fastFile.length()
            runCatching { legacyFile.delete() }
            runCatching { fastFile.delete() }

            if (!legacyOk || !fastOk || legacySize <= 0L || fastSize <= 0L) return null
            CopyGain(
                legacyMs = (legacyNs / 1_000_000L).coerceAtLeast(1L),
                fastMs = (fastNs / 1_000_000L).coerceAtLeast(1L),
                legacyMbPerSec = mbPerSec(legacySize, legacyNs),
                fastMbPerSec = mbPerSec(fastSize, fastNs)
            )
        } catch (_: Exception) {
            null
        }
    }

    /** Aynı işlemde, benzer boyutlu önceki ÖLÇÜLMÜŞ süre (yoksa null). */
    fun previousMs(context: Context, op: String, bytes: Long): Long? {
        if (bytes <= 0L) return null
        val raw = prefs(context).getString(KEY_PREFIX + op, null) ?: return null
        var best: Long? = null
        var bestDiff = Double.MAX_VALUE
        raw.split('|').forEach { entry ->
            val parts = entry.split(':')
            if (parts.size == 2) {
                val sampleBytes = parts[0].toLongOrNull()
                val sampleMs = parts[1].toLongOrNull()
                if (sampleBytes != null && sampleMs != null && sampleBytes > 0L && sampleMs > 0L) {
                    val diff = abs(sampleBytes - bytes).toDouble() / bytes.toDouble()
                    if (diff <= COMPARABLE_RATIO && diff < bestDiff) {
                        bestDiff = diff
                        best = sampleMs
                    }
                }
            }
        }
        return best
    }

    /** Yeni ölçümü cihazda saklar (son [MAX_SAMPLES] kayıt tutulur). */
    fun saveSample(context: Context, op: String, bytes: Long, ms: Long) {
        if (bytes <= 0L || ms <= 0L) return
        val key = KEY_PREFIX + op
        val p = prefs(context)
        val list = (p.getString(key, null) ?: "")
            .split('|')
            .filter { it.isNotBlank() }
            .toMutableList()
        list.add("$bytes:$ms")
        while (list.size > MAX_SAMPLES) list.removeAt(0)
        p.edit().putString(key, list.joinToString("|")).apply()
    }

    /**
     * Kullanıcıya gösterilecek ölçüm satırı. Türkçe, tek satır.
     *
     * Örnek: "⏱ 4,2 sn · 1.180 MB · 281 MB/sn · kopyalama 1,7× hızlı (toplam ≈ %9) · önceki benzer iş 4,8 sn → %13 daha hızlı"
     */
    fun summary(
        totalMs: Long,
        processedBytes: Long,
        previousMs: Long?,
        copyGain: CopyGain?,
        copyMs: Long
    ): String {
        val sb = StringBuilder()
        sb.append("⏱ ").append(decimal(totalMs / 1000.0, 1)).append(" sn")
        if (processedBytes > 0L) {
            sb.append(" · ").append(decimal(processedBytes / (1024.0 * 1024.0), 0)).append(" MB")
            sb.append(" · ").append(decimal(processedBytes / (1024.0 * 1024.0) / (totalMs / 1000.0), 0)).append(" MB/sn")
        }
        if (copyGain != null && copyGain.factor > 1.05 && copyMs > 0L) {
            val share = (copyMs.toDouble() / totalMs.toDouble()).coerceIn(0.0, 1.0)
            val savedMs = copyMs * (1.0 - 1.0 / copyGain.factor)
            val totalPct = (savedMs / totalMs.toDouble()) * 100.0
            sb.append(" · kopyalama ").append(decimal(copyGain.factor, 1)).append("× hızlı")
            sb.append(" (").append(decimal(copyGain.legacyMbPerSec, 0)).append(" → ")
                .append(decimal(copyGain.fastMbPerSec, 0)).append(" MB/sn)")
            if (share > 0.0) sb.append(" · toplam ≈ %").append(decimal(totalPct, 0))
        }
        if (previousMs != null && previousMs > 0L) {
            val pct = (previousMs - totalMs).toDouble() / previousMs.toDouble() * 100.0
            val word = if (pct >= 0.0) "daha hızlı" else "daha yavaş"
            sb.append(" · önceki benzer iş ").append(decimal(previousMs / 1000.0, 1)).append(" sn → %")
                .append(decimal(abs(pct), 0)).append(" ").append(word)
        }
        return sb.toString()
    }

    private fun mbPerSec(bytes: Long, ns: Long): Double =
        if (ns <= 0L) 0.0 else (bytes / (1024.0 * 1024.0)) / (ns / 1_000_000_000.0)

    private fun decimal(value: Double, digits: Int): String =
        String.format(Locale.getDefault(), "%.${digits}f", value)

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
