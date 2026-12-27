package com.example.muxmaster.memc

import android.content.Context
import android.os.Build
import android.os.PowerManager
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
    val mvDivisor: Int,         // 4 = 1/4 ölçek, 6 = 1/6, 8 = 1/8, 12 = 1/12
    val searchRadius: Int,      // 1 = 3x3, 2 = 5x5 (kaba/ince kademeli)
    val smoothEnabled: Boolean, // MV mekansal yumuşatma geçişi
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
    private var adaptiveStep: Int = 0 // 0 = ideal, +1/+2/+3 = daha hafif moda kademeli iniş
    private var consecutiveOverBudget: Int = 0
    private var consecutiveUnderBudget: Int = 0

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

    /**
     * Canlı GPU kare süresini takip eder. Bütçe aşılırsa takılma/donma yaşatmadan
     * otomatik olarak daha hafif MV ızgarasına geçer; cihaz rahatladığında geri yükselir.
     */
    fun recordFrameGpuTimeMs(gpuMs: Float, targetFps: Int) {
        if (!gpuMs.isFinite() || gpuMs < 0f) return
        emaGpuMs = if (emaGpuMs <= 0f) gpuMs else emaGpuMs * 0.85f + gpuMs * 0.15f
        val budgetMs = (1000f / targetFps.coerceAtLeast(30)).coerceIn(6f, 22f)
        val highThreshold = budgetMs * 0.78f
        val lowThreshold = budgetMs * 0.42f

        if (emaGpuMs > highThreshold) {
            consecutiveOverBudget++
            consecutiveUnderBudget = 0
            if (consecutiveOverBudget >= 24 && adaptiveStep < 3) {
                adaptiveStep++
                consecutiveOverBudget = 0
            }
        } else if (emaGpuMs < lowThreshold) {
            consecutiveUnderBudget++
            consecutiveOverBudget = 0
            if (consecutiveUnderBudget >= 90 && adaptiveStep > 0) {
                adaptiveStep--
                consecutiveUnderBudget = 0
            }
        } else {
            consecutiveOverBudget = 0
            consecutiveUnderBudget = 0
        }
    }

    fun getAvgGpuMs(): Float = emaGpuMs

    fun resetAdaptation() {
        emaGpuMs = 0f
        adaptiveStep = 0
        consecutiveOverBudget = 0
        consecutiveUnderBudget = 0
    }

    /**
     * Mevcut video çözünürlüğü, kalite tercihi ve ısı durumuna göre en iyi profili üretir.
     * 4K'da çıktı çözünürlüğü daima tam 4K kalır; sadece MV arama ızgarası ayarlanır.
     */
    fun selectProfile(
        videoWidth: Int,
        videoHeight: Int,
        quality: MemcQuality
    ): MemcTierProfile {
        val pixels = max(videoWidth, 1) * max(videoHeight, 1)
        val is4k = pixels >= 3000 * 1700
        val is1080p = pixels >= 1600 * 900 && !is4k

        val thermal = getThermalStatusCode()
        val thermalPenalty = when {
            Build.VERSION.SDK_INT >= 29 && thermal >= PowerManager.THERMAL_STATUS_CRITICAL -> 3
            Build.VERSION.SDK_INT >= 29 && thermal >= PowerManager.THERMAL_STATUS_SEVERE -> 2
            Build.VERSION.SDK_INT >= 29 && thermal >= PowerManager.THERMAL_STATUS_MODERATE -> 1
            else -> 0
        }

        val qualityOffset = when (quality) {
            MemcQuality.HIGH_QUALITY -> -1
            MemcQuality.AUTO -> 0
            MemcQuality.LOW_HEAT -> 1
        }

        // Taban kademe (0 = en yüksek kalite, 3 = ultra hafif, 4 = pasif bypass)
        val baseStep = when (gpuClass) {
            GpuClass.FLAGSHIP -> if (is4k) 1 else 0
            GpuClass.UPPER_MID -> when {
                is4k -> 2       // Galaxy S10+ (Mali-G76 MP12): tam 4K çıktı + 1/8 luma-only SAD
                is1080p -> 0    // 1080p'de 1/4 MV
                else -> 0
            }
            GpuClass.MID_ENTRY -> when {
                is4k -> 3       // Redmi Note 8 Pro (Mali-G76 MC4): 4K'da ultra hafif / güvenli geçiş
                is1080p -> 2    // 1080p'de 1/8 luma-only SAD
                else -> 1
            }
        }

        val step = (baseStep + qualityOffset + thermalPenalty + adaptiveStep).coerceIn(0, 4)

        return when (step) {
            0 -> MemcTierProfile(mvDivisor = 4, searchRadius = 2, smoothEnabled = true)
            1 -> MemcTierProfile(mvDivisor = 6, searchRadius = 2, smoothEnabled = true)
            2 -> MemcTierProfile(mvDivisor = 8, searchRadius = 1, smoothEnabled = true)
            3 -> MemcTierProfile(mvDivisor = 12, searchRadius = 1, smoothEnabled = false)
            else -> MemcTierProfile(
                mvDivisor = 12,
                searchRadius = 1,
                smoothEnabled = false,
                bypassInterpolation = true
            )
        }
    }
}
