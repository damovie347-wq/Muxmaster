package com.example.muxmaster.memc

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * Kare zaman çizelgesi.
 *
 * ExoPlayer'ın verdiği zaman damgaları ekran VSync'ine yuvarlanır (ör. 24 FPS -> 33/50/33/50 ms).
 * Ara kareler bu damgalarla üretilirse aynı tekleme aynen kalır; burada düzenli bir çizelge kurulur.
 */
internal class MemcTimeline {
    private val deltas = LongArray(32)
    private var deltaCount = 0
    private var deltaPos = 0
    private var lastRawNs = 0L
    private var lastIdealNs = 0L
    private var samples = 0

    /** Kaynak kare aralığı (ns). 0 = henüz bilinmiyor. */
    var intervalNs = 0L
        private set

    fun reset() {
        deltaCount = 0
        deltaPos = 0
        lastRawNs = 0L
        lastIdealNs = 0L
        samples = 0
        intervalNs = 0L
    }

    /**
     * Yeni kare damgasını işler.
     * @return Pair(düzeltilmiş zaman, süreklilik koptu mu)
     */
    fun push(rawNs: Long): Pair<Long, Boolean> {
        val d = rawNs - lastRawNs
        if (lastRawNs == 0L || d <= 0L || d > MAX_GAP_NS) {
            // İlk kare, sarma veya duraklat/devam. Bilinen kare aralığı korunur.
            lastRawNs = rawNs
            lastIdealNs = rawNs
            samples = 0
            return rawNs to true
        }
        lastRawNs = rawNs
        deltas[deltaPos] = d
        deltaPos = (deltaPos + 1) % deltas.size
        if (deltaCount < deltas.size) deltaCount++
        intervalNs = robustMean()

        val frames = max(1L, (d.toDouble() / intervalNs).roundToLong())
        val predicted = lastIdealNs + frames * intervalNs
        val error = rawNs - predicted
        samples++
        lastIdealNs = if (abs(error) > intervalNs * 3 / 2) {
            rawNs
        } else {
            predicted + error / (if (samples < 24) 6 else 20)
        }
        return lastIdealNs to false
    }

    /** Atlanan karelerin (çift aralık) ortalamayı bozmasını engelleyen kırpılmış ortalama. */
    private fun robustMean(): Long {
        val sorted = deltas.copyOf(deltaCount).also { it.sort() }
        val limit = sorted[deltaCount / 2] * 17 / 10
        var sum = 0L
        var n = 0
        for (v in sorted) {
            if (v <= limit) {
                sum += v
                n++
            }
        }
        return sum / max(n, 1)
    }

    private companion object {
        const val MAX_GAP_NS = 250_000_000L
    }
}
