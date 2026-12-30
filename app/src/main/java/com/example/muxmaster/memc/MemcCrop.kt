package com.example.muxmaster.memc

import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * SurfaceTexture dönüşüm matrisindeki "daraltma"yı geri alır.
 *
 * Dekoder tamponu videodan büyükse (ör. 1920x1080 video için 1920x1088 tampon) Android, matriste
 * kırpma alanını kenarlardan 0,5–1 texel daraltır. Görüntü bu yüzden hafifçe büyütülüp yeniden
 * örneklenir ve MEMC açıkken (yalnız ara kareler değil, gerçek kareler de) yumuşar.
 * Daraltma yalnızca kesin olarak tanınırsa düzeltilir; aksi halde matrise dokunulmaz.
 */
internal object MemcCrop {
    fun removeShrink(matrix: FloatArray, videoWidth: Int, videoHeight: Int) {
        if (matrix.size < 16) return
        // Döndürmeli matris: eksenler yer değiştirir, dokunma
        if (abs(matrix[1]) > 1e-6f || abs(matrix[4]) > 1e-6f) return
        unshrinkAxis(matrix, scaleIndex = 0, offsetIndex = 12, pixels = videoWidth)
        unshrinkAxis(matrix, scaleIndex = 5, offsetIndex = 13, pixels = videoHeight)
    }

    private fun unshrinkAxis(matrix: FloatArray, scaleIndex: Int, offsetIndex: Int, pixels: Int) {
        val scale = matrix[scaleIndex]
        val size = abs(scale).toDouble()
        // 1.0: bu eksende kırpma yok
        if (pixels < 16 || size <= 0.5 || size >= 0.999999) return
        for (shrink in doubleArrayOf(1.0, 0.5)) {
            val visible = pixels - 2.0 * shrink
            val buffer = visible / size
            val rounded = buffer.roundToLong()
            // Tampon boyutu tam sayı ve dekoder hizalamasına (8'in katı) uygun olmalı
            if (abs(buffer - rounded) < 0.004 && rounded % 8L == 0L && rounded > pixels) {
                val center = scale * 0.5f + matrix[offsetIndex]
                val exact = (scale * (pixels / visible)).toFloat()
                matrix[scaleIndex] = exact
                matrix[offsetIndex] = center - exact * 0.5f
                return
            }
        }
    }
}
