package com.example.muxmaster.memc

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import androidx.compose.runtime.Immutable
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Gerçek zamanlı GPU kare enterpolasyonu (MEMC) hedef FPS modları.
 * Varsayılan her zaman [OFF]'tur; kullanıcı istemedikçe hiçbir video üzerinde otomatik açılmaz.
 */
enum class MemcMode(val id: String, val label: String) {
    OFF("off", "Kapalı"),
    AUTO("auto", "Otomatik"),
    X2("x2", "2x"),
    FPS_48("48", "48 FPS"),
    FPS_60("60", "60 FPS"),
    FPS_90("90", "90 FPS"),
    FPS_120("120", "120 FPS");

    val isEnabled: Boolean get() = this != OFF

    companion object {
        fun fromId(id: String?): MemcMode =
            values().firstOrNull { it.id == id } ?: OFF
    }
}

/**
 * Isı / kalite dengesi profili.
 */
enum class MemcQuality(val id: String, val label: String) {
    AUTO("auto", "Otomatik"),
    LOW_HEAT("low_heat", "Düşük Isı"),
    HIGH_QUALITY("high_quality", "Yüksek Kalite");

    companion object {
        fun fromId(id: String?): MemcQuality =
            values().firstOrNull { it.id == id } ?: AUTO
    }
}

@Immutable
data class MemcSettings(
    val mode: MemcMode = MemcMode.OFF,
    val quality: MemcQuality = MemcQuality.AUTO
) {
    val isEnabled: Boolean get() = mode.isEnabled
}

@Immutable
data class MemcStatus(
    val active: Boolean = false,
    val sourceFps: Float = 0f,
    val targetFps: Int = 0,
    val displayHz: Float = 60f,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val mvDivisor: Int = 8,
    val gpuName: String = "",
    val thermalLabel: String = "Normal",
    val avgGpuMs: Float = 0f,
    val sceneCutActive: Boolean = false,
    val fallbackReason: String? = null
)

private const val PREFS_MEMC = "muxmaster_memc_prefs"
private const val KEY_MEMC_MODE = "memc_mode"
private const val KEY_MEMC_QUALITY = "memc_quality"

internal fun loadSavedMemcSettings(context: Context): MemcSettings {
    val sp = context.getSharedPreferences(PREFS_MEMC, Context.MODE_PRIVATE)
    val mode = MemcMode.fromId(sp.getString(KEY_MEMC_MODE, MemcMode.OFF.id))
    val quality = MemcQuality.fromId(sp.getString(KEY_MEMC_QUALITY, MemcQuality.AUTO.id))
    return MemcSettings(mode = mode, quality = quality)
}

internal fun saveMemcSettings(context: Context, settings: MemcSettings) {
    context.getSharedPreferences(PREFS_MEMC, Context.MODE_PRIVATE)
        .edit()
        .putString(KEY_MEMC_MODE, settings.mode.id)
        .putString(KEY_MEMC_QUALITY, settings.quality.id)
        .apply()
}

/**
 * Cihaz ekranının desteklediği yenileme hızlarını (Hz) küçükten büyüğe döndürür.
 */
internal fun getSupportedDisplayRefreshRates(context: Context): List<Float> {
    val rates = sortedSetOf<Int>()
    runCatching {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val display: Display? = if (Build.VERSION.SDK_INT >= 30) {
            runCatching { context.display }.getOrNull() ?: dm?.getDisplay(Display.DEFAULT_DISPLAY)
        } else {
            @Suppress("DEPRECATION")
            dm?.getDisplay(Display.DEFAULT_DISPLAY)
        }
        display?.supportedModes?.forEach { mode ->
            val hz = mode.refreshRate.roundToInt()
            if (hz in 30..240) rates.add(hz)
        }
        display?.refreshRate?.roundToInt()?.let { hz ->
            if (hz in 30..240) rates.add(hz)
        }
    }
    if (rates.isEmpty()) rates.add(60)
    return rates.map { it.toFloat() }
}

internal fun getMaxDisplayRefreshRate(context: Context): Float {
    return getSupportedDisplayRefreshRates(context).maxOrNull() ?: 60f
}

/**
 * Seçilen [MemcMode] için ekranın desteklediği modları döndürür.
 * Örneğin 60 Hz ekranda 90 FPS ve 120 FPS gizlenir.
 */
internal fun availableMemcModes(maxDisplayHz: Float): List<MemcMode> {
    val maxHz = maxDisplayHz.roundToInt()
    return buildList {
        add(MemcMode.OFF)
        add(MemcMode.AUTO)
        add(MemcMode.X2)
        add(MemcMode.FPS_48)
        add(MemcMode.FPS_60)
        if (maxHz >= 85) add(MemcMode.FPS_90)
        if (maxHz >= 115) add(MemcMode.FPS_120)
    }
}

/**
 * Kaynak video FPS'i, kullanıcı seçimi ve ekranın maksimum yenileme hızına göre
 * en pürüzsüz hedef FPS'i belirler (mümkün olan yerde tam kat tercih edilir).
 */
internal fun resolveTargetFps(
    mode: MemcMode,
    sourceFps: Float,
    maxDisplayHz: Float
): Int {
    val src = if (sourceFps.isFinite() && sourceFps in 10f..120f) sourceFps else 30f
    val maxHz = maxDisplayHz.roundToInt().coerceIn(48, 120)
    return when (mode) {
        MemcMode.OFF -> src.roundToInt()
        MemcMode.AUTO -> {
            when {
                // 23.976 / 24 FPS: 120 Hz varsa 5x (120) yerine ısınma dengesi için 48 veya 60;
                // 120 Hz ekranda 48 Hz (2x) / 72 Hz / 120 Hz tam kattır.
                abs(src - 24f) < 1.5f || abs(src - 23.976f) < 1.5f -> {
                    when {
                        maxHz >= 115 -> 48
                        else -> 60
                    }
                }
                // 25 FPS (PAL)
                abs(src - 25f) < 1.0f -> 50
                // 29.97 / 30 FPS -> 60 FPS (tam 2x)
                src <= 32f -> 60.coerceAtMost(maxHz)
                // 48–60 FPS yüksek kare hızlı içerikte zaten akıcı; 120 Hz varsa 2x yerine gereksiz ısı üretme
                src >= 48f -> src.roundToInt().coerceAtMost(maxHz)
                else -> (src * 2f).roundToInt().coerceIn(48, maxHz)
            }
        }
        MemcMode.X2 -> (src * 2f).roundToInt().coerceIn(48, maxHz)
        MemcMode.FPS_48 -> 48.coerceAtMost(maxHz)
        MemcMode.FPS_60 -> 60.coerceAtMost(maxHz)
        MemcMode.FPS_90 -> 90.coerceAtMost(maxHz)
        MemcMode.FPS_120 -> 120.coerceAtMost(maxHz)
    }
}
