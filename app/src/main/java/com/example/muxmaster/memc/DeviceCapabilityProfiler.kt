package com.example.muxmaster.memc

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import java.util.Locale
import kotlin.math.max

/**
 * Cihaz GPU sınıfına, video çözünürlüğüne ve anlık ısı durumuna göre
 * en serin ve akıcı MEMC çalışma profilini otomatik belirler.
 *
 * ÖNEMLİ: Video ÇIKIŞ çözünürlüğü ASLA düşürülmez (4K video tam 4K ekrana gider).
 * Yalnızca görünmez hareket vektörü (MV) hesaplama ızgarası ölçeklenir.
 */
internal data class MemcTierProfile(
    val motionLongSide: Int,    // hareket analizi ızgarasının uzun kenarı (piksel)
    val coarseRadius: Int,      // kaba kademe arama yarıçapı (büyük hareket menzili)
    val sharpSampling: Boolean, // kaydırılan piksellerde Catmull-Rom netlik koruması
    val bypassInterpolation: Boolean = false
)

internal enum class GpuClass {
    FLAGSHIP,     // Örn. Adreno 730/740/750/830, Immortalis-G715/G720, Xclipse 940
    UPPER_MID,    // Örn. Adreno 640-660, Mali-G76 MP12 (Galaxy S10+), Mali-G77/G78/G710
    MID_ENTRY     // Örn. Mali-G76 MC4 (Redmi Note 8 Pro), Mali-G57/G68, Adreno 610-630
}

internal class DeviceCapabilityProfiler(private val context: Context) {

    @Volatile
    var gpuRendererName: String = "GPU"
        private set

    @Volatile
    var gpuClass: GpuClass = GpuClass.UPPER_MID
        private set

    private val powerManager: PowerManager? by lazy {
        runCatching { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }.getOrNull()
    }

    private var emaGpuMs: Float = 0f
    private var adaptiveStep: Int = 0 // 0 = ideal, +1/+2 = daha hafif moda kademeli iniş
    private var calmWindows: Int = 0
    private var lastPacingMs: Long = 0L

    fun classifyGpu(glRenderer: String?) {
        val raw = (glRenderer ?: "GPU").trim()
        gpuRendererName = raw
        val lower = raw.lowercase(Locale.US)

        gpuClass = when {
            // Flagship Adreno (7xx / 8xx)
            Regex("adreno.*(7[3-9]\\d|8\\d\\d)").containsMatchIn(lower) -> GpuClass.FLAGSHIP
            // Flagship Immortalis / newer Mali / Samsung Xclipse
            lower.contains("immortalis") ||
                Regex("mali-g7(15|20|25|8)").containsMatchIn(lower) ||
                Regex("xclipse\\s*9[3-9]\\d").containsMatchIn(lower) -> GpuClass.FLAGSHIP

            // Galaxy S10+ Exynos 9820 (Mali-G76 MP12), Adreno 640/650/660/710/720/725
            Regex("adreno.*(6[4-9]\\d|7[0-2]\\d)").containsMatchIn(lower) -> GpuClass.UPPER_MID
            lower.contains("mali-g76") -> {
                // Exynos 9820/9825 (S10+, Note 10) Mali-G76 MP12 (güçlü 12 çekirdek);
                // Helio G90T (Redmi Note 8 Pro) Mali-G76 MC4 (4 çekirdek).
                val soc = "${Build.HARDWARE} ${Build.BOARD} ${Build.MODEL}".lowercase(Locale.US)
                val isExynosFlagship = soc.contains("exynos982") ||
                    soc.contains("universal982") ||
                    soc.contains("beyond") ||
                    soc.contains("sm-g97") ||
                    soc.contains("d1") ||
                    soc.contains("d2") ||
                    lower.contains("mp12") ||
                    lower.contains("mc12")
                if (isExynosFlagship) GpuClass.UPPER_MID else GpuClass.MID_ENTRY
            }
            Regex("mali-g7[78]").containsMatchIn(lower) ||
                Regex("mali-g710").containsMatchIn(lower) -> GpuClass.UPPER_MID

            else -> GpuClass.MID_ENTRY
        }
    }

    fun getThermalStatusCode(): Int {
        if (Build.VERSION.SDK_INT < 29) return 0
        return runCatching { powerManager?.currentThermalStatus ?: 0 }.getOrDefault(0)
    }

    fun getThermalLabel(code: Int = getThermalStatusCode()): String {
        if (Build.VERSION.SDK_INT < 29) return "Normal"
        return when (code) {
            PowerManager.THERMAL_STATUS_NONE,
            PowerManager.THERMAL_STATUS_LIGHT -> "Normal"
            PowerManager.THERMAL_STATUS_MODERATE -> "Ilık"
            PowerManager.THERMAL_STATUS_SEVERE -> "Sıcak"
            PowerManager.THERMAL_STATUS_CRITICAL,
            PowerManager.THERMAL_STATUS_EMERGENCY,
            PowerManager.THERMAL_STATUS_SHUTDOWN -> "Çok Sıcak"
            else -> "Normal"
        }
    }

    /** Yalnızca durum panelinde gösterilen kare işleme süresi. */
    fun recordFrameGpuTimeMs(gpuMs: Float) {
        if (!gpuMs.isFinite() || gpuMs < 0f) return
        emaGpuMs = if (emaGpuMs <= 0f) gpuMs else emaGpuMs * 0.9f + gpuMs * 0.1f
    }

    /**
     * Gerçek yük ölçüsü: kaçırılan VSync oranı. Sürekli kaçırılıyorsa hareket analizi hafifletilir,
     * uzun süre sorunsuz giderse geri yükseltilir.
     */
    fun recordPacing(missed: Int, total: Int) {
        if (total <= 0) return
        lastPacingMs = SystemClock.elapsedRealtime()
        val ratio = missed.toFloat() / total
        if (ratio > 0.12f) {
            calmWindows = 0
            if (adaptiveStep < 2) adaptiveStep++
        } else if (ratio < 0.02f) {
            if (++calmWindows >= 8 && adaptiveStep > 0) {
                adaptiveStep--
                calmWindows = 0
            }
        } else {
            calmWindows = 0
        }
    }

    fun getAvgGpuMs(): Float = emaGpuMs

    fun resetAdaptation() {
        emaGpuMs = 0f
        adaptiveStep = 0
        calmWindows = 0
    }

    /**
     * Video çözünürlüğü, kalite tercihi ve ısı durumuna göre profil üretir.
     * Profil YALNIZCA görünmez hareket analizini etkiler; görüntü çözünürlüğü düşürülmez.
     */
    fun selectProfile(
        videoWidth: Int,
        videoHeight: Int,
        quality: MemcQuality
    ): MemcTierProfile {
        val is4k = max(videoWidth, 1) * max(videoHeight, 1) >= 3000 * 1700

        val thermal = getThermalStatusCode()
        val thermalPenalty = when {
            Build.VERSION.SDK_INT >= 29 && thermal >= PowerManager.THERMAL_STATUS_CRITICAL -> 4
            Build.VERSION.SDK_INT >= 29 && thermal >= PowerManager.THERMAL_STATUS_SEVERE -> 2
            Build.VERSION.SDK_INT >= 29 && thermal >= PowerManager.THERMAL_STATUS_MODERATE -> 1
            else -> 0
        }

        val qualityOffset = when (quality) {
            MemcQuality.HIGH_QUALITY -> -1
            MemcQuality.AUTO -> 0
            MemcQuality.LOW_HEAT -> 1
        }

        val baseStep = when (gpuClass) {
            GpuClass.FLAGSHIP -> 1
            GpuClass.UPPER_MID -> 2
            GpuClass.MID_ENTRY -> if (is4k) 3 else 2
        }

        // Pasifteyken ölçüm yapılamaz: bir dakika sonra yeniden denenir
        if (adaptiveStep > 0 && SystemClock.elapsedRealtime() - lastPacingMs > 60_000L) adaptiveStep = 0

        val raw = baseStep + qualityOffset + thermalPenalty + adaptiveStep
        // Pasife geçiş yalnızca gerçek ısınma veya gerçek kare kaçırma varsa
        val bypass = raw >= 4 && (thermalPenalty >= 2 || adaptiveStep > 0)

        return when (raw.coerceIn(0, 3)) {
            0 -> MemcTierProfile(640, 4, sharpSampling = true, bypassInterpolation = bypass)
            // Otomatik modda amiral gemisi de 384 kullanır: 480'e göre daha az ısınır ve testlerde
            // gerçek çekimde hale daha azdır. Orta-üst sınıfın "Yüksek Kalite" modu 480'de kalır.
            1 -> MemcTierProfile(
                if (quality == MemcQuality.AUTO) 384 else 480,
                4, sharpSampling = true, bypassInterpolation = bypass
            )
            2 -> MemcTierProfile(384, 4, sharpSampling = true, bypassInterpolation = bypass)
            else -> MemcTierProfile(320, 3, sharpSampling = false, bypassInterpolation = bypass)
        }
    }
}
