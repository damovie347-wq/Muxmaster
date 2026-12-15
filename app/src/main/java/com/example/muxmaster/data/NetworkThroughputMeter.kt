package com.example.muxmaster.data

import android.os.SystemClock
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicLongArray

/**
 * Sıfır ek yüklü, kilitsiz (lock-free) 1 saniyelik kayan pencere ağ hız ölçer.
 *
 * - Arka plan iş parçacığı, zamanlayıcı veya bellek ayırması YOKTUR.
 * - Her 100 ms'lik dilimi [AtomicLongArray] içinde tutar; son 10 dilimi (1.0 sn) toplayarak
 *   gerçek zamanlı Mbps / bayt/sn değerini verir.
 * - [LoopbackStreamProxy], [DriveStreamResolver] ([CloudStreamSession]), [YouTubeChunkedDataSource]
 *   ve [DefaultHttpDataSource] transferlerini tek merkezde toplar.
 */
object NetworkThroughputMeter {

    private const val BUCKET_MS = 100L
    private const val WINDOW_BUCKETS = 10 // 10 x 100 ms = 1.0 saniyelik kayan pencere

    private val bucketTicks = AtomicLongArray(WINDOW_BUCKETS)
    private val bucketBytes = AtomicLongArray(WINDOW_BUCKETS)

    /** Oturum boyunca ağdan okunan toplam bayt sayısı. */
    val totalBytesTransferred = AtomicLong(0L)

    /** Ağdan okunan bayt miktarını O(1) sürede, kilitsiz olarak kaydeder. */
    fun recordBytes(bytes: Long) {
        if (bytes <= 0L) return
        totalBytesTransferred.addAndGet(bytes)
        val tick = SystemClock.elapsedRealtime() / BUCKET_MS
        val idx = (tick % WINDOW_BUCKETS).toInt()
        val prevTick = bucketTicks.get(idx)
        if (prevTick == tick) {
            bucketBytes.addAndGet(idx, bytes)
        } else if (bucketTicks.compareAndSet(idx, prevTick, tick)) {
            bucketBytes.set(idx, bytes)
        } else {
            bucketBytes.addAndGet(idx, bytes)
        }
    }

    /** Son 1 saniyedeki gerçek ağ aktarım hızını bayt/sn cinsinden döndürür. */
    fun currentBytesPerSec(): Long {
        val nowTick = SystemClock.elapsedRealtime() / BUCKET_MS
        var sum = 0L
        for (i in 0 until WINDOW_BUCKETS) {
            val age = nowTick - bucketTicks.get(i)
            if (age in 0L until WINDOW_BUCKETS.toLong()) {
                sum += bucketBytes.get(i)
            }
        }
        return sum
    }

    /** Son 1 saniyedeki gerçek ağ aktarım hızını Mbps cinsinden döndürür. */
    fun currentMbps(): Float = (currentBytesPerSec() * 8f) / 1_000_000f

    /** İsteğe bağlı olarak mevcut bir [TransferListener] (örn. DefaultBandwidthMeter) ile zincirlenir. */
    fun transferListener(delegate: TransferListener? = null): TransferListener =
        object : TransferListener {
            override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
                delegate?.onTransferInitializing(source, dataSpec, isNetwork)
            }

            override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
                delegate?.onTransferStart(source, dataSpec, isNetwork)
            }

            override fun onBytesTransferred(
                source: DataSource,
                dataSpec: DataSpec,
                isNetwork: Boolean,
                bytesTransferred: Int
            ) {
                if (isNetwork && bytesTransferred > 0) {
                    recordBytes(bytesTransferred.toLong())
                }
                delegate?.onBytesTransferred(source, dataSpec, isNetwork, bytesTransferred)
            }

            override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
                delegate?.onTransferEnd(source, dataSpec, isNetwork)
            }
        }

    fun reset() {
        for (i in 0 until WINDOW_BUCKETS) {
            bucketTicks.set(i, 0L)
            bucketBytes.set(i, 0L)
        }
        totalBytesTransferred.set(0L)
    }
}
