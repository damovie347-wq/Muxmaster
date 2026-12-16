package com.example.muxmaster.data

import android.util.Log
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.AnalyticsListener
import java.util.Locale

/**
 * AÇILIŞ / SARMA SÜRE ÖLÇÜMÜ + DONANIM DEKODER / BELLEK TAMPON OPTİMİZASYONU.
 *
 * • [attach]: hangi dekoderin (HW/SW) seçildiğini ve kurulum süresini tek satırda loglar.
 * • [buildLoadControl]: RAM çalkantısını (GC churn) ve UFS disk önbellek yıpranmasını
 *   önlemek için boyut-öncelikli (`prioritizeTimeOverSizeThresholds = false`) dengeli
 *   tampon sınırları kurar.
 */
object PlayerPerf {

    const val TAG = "MuxPerf"

    fun log(msg: String) {
        runCatching { Log.d(TAG, msg) }
    }

    /** Yazılım (CPU) dekoder adlarını tanır; VPU donanım dekoderleri bunun dışındadır. */
    fun isSoftwareDecoderName(decoderName: String): Boolean {
        val name = decoderName.lowercase(Locale.US)
        return name.startsWith("omx.google.") ||
            name.startsWith("c2.android.") ||
            name.startsWith("c2.google.") ||
            name.contains(".sw.") ||
            name.contains("ffmpeg") ||
            name.contains("dav1d") ||
            name.contains("libvpx") ||
            name.contains("gav1")
    }

    /**
     * RAM çalkantısını ve UFS önbellek aşınmasını önleyen dengeli Media3 [LoadControl]:
     * - Çoklu görünüm (1–4 eşzamanlı dekoder): 12 MB/oynatıcı, 10 sn tavan.
     * - Tek oynatıcı: 48 MB tavan, 30 sn ileri tampon, 8 sn geri tampon.
     * - `prioritizeTimeOverSizeThresholds = false`: yüksek bitrate 4K/HDR akışlarda
     *   hedef bayt sınırının aşılıp belleği şişirmesini engeller.
     */
    fun buildLoadControl(isMultiView: Boolean): LoadControl {
        return if (isMultiView) {
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(1_500, 10_000, 50, 250)
                .setTargetBufferBytes(12 * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(false)
                .setBackBuffer(4_000, false)
                .build()
        } else {
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(4_000, 30_000, 150, 300)
                .setTargetBufferBytes(48 * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(false)
                .setBackBuffer(8_000, true)
                .build()
        }
    }

    /** Dekoder adı + donanım/yazılım türü + kurulum süresini yazar. */
    fun attach(player: ExoPlayer, label: String) {
        runCatching {
            player.addAnalyticsListener(object : AnalyticsListener {
                override fun onVideoDecoderInitialized(
                    eventTime: AnalyticsListener.EventTime,
                    decoderName: String,
                    initializedTimestampMs: Long,
                    initializationDurationMs: Long
                ) {
                    val kind = if (isSoftwareDecoderName(decoderName)) "SW" else "HW"
                    log("[$label] dekoder=$decoderName ($kind) init=${initializationDurationMs}ms")
                }
            })
        }
    }
}
