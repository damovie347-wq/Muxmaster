package com.example.muxmaster.data

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import kotlin.math.min

/**
 * HIZLI DOSYA KOPYALAMA (UFS Flash & Sıfır-Kopya Optimize).
 *
 * Çıktı akışı gerçek bir dosya akışıysa (SAF'ın döndürdüğü akışlar
 * ParcelFileDescriptor tabanlı FileOutputStream'tur) çekirdeğin kendi kopyalama
 * yolu kullanılır: FileChannel.transferTo -> Linux/Android'de sendfile().
 * Veri kullanıcı alanına hiç çıkmaz.
 *
 * Kanal yolu bu akışta çalışmazsa (boru, kısıtlı sağlayıcı) ve HİÇ bayt
 * yazılmadıysa 1 MB UFS-hizalı tamponlu döngüye düşülür; yarım yazılmış veri
 * üzerine asla ikinci kez yazılmaz.
 *
 * [legacyCopyTo] eski davranışı birebir korur; yalnızca performans ölçümünde
 * (PerfLab) "önce/sonra" karşılaştırması yapmak için kullanılır.
 */
object FastCopy {

    /** UFS ardışık yazma blok boyutuyla hizalı tampon: 1 MB (GC dostu, düşük sistem çağrısı). */
    private const val FAST_CHUNK = 1024 * 1024

    /** Kernel sendfile/transferTo adım sınırı: FUSE/SAF zaman aşımını önlemek için 16 MB. */
    private const val TRANSFER_STEP = 16L * 1024L * 1024L

    /** Eski yolda kullanılan tampon boyu: 4 MB (ölçüm referansı). */
    private const val LEGACY_CHUNK = 4 * 1024 * 1024

    /**
     * [src] dosyasını [out] akışına kopyalar.
     * [maxBytes] > 0 ise yalnızca o kadar bayt kopyalanır (ölçüm probu için).
     */
    fun copyTo(src: File, out: OutputStream, maxBytes: Long = -1L): Boolean {
        val expected = expectedBytes(src, maxBytes)
        val fileOut = out as? FileOutputStream
        if (fileOut != null) {
            val written = channelCopy(src, fileOut, maxBytes)
            if (written >= expected) return true
            if (written > 0L) return false
        }
        return streamCopy(src, out, FAST_CHUNK, maxBytes, expected)
    }

    /** ESKİ davranış (4 MB tamponlu döngü). Sadece ölçüm için. */
    fun legacyCopyTo(src: File, out: OutputStream, maxBytes: Long = -1L): Boolean =
        streamCopy(src, out, LEGACY_CHUNK, maxBytes, expectedBytes(src, maxBytes))

    /** Çekirdek kopyası (transferTo/sendfile). Yazılan bayt sayısını döndürür. */
    private fun channelCopy(src: File, out: FileOutputStream, maxBytes: Long): Long {
        var written = 0L
        try {
            FileInputStream(src).use { fin ->
                val inChannel = fin.channel
                val size = inChannel.size()
                val total = if (maxBytes > 0L && maxBytes < size) maxBytes else size
                val outChannel = out.channel
                var position = 0L
                while (position < total) {
                    val step = min(TRANSFER_STEP, total - position)
                    val moved = inChannel.transferTo(position, step, outChannel)
                    if (moved <= 0L) break
                    position += moved
                }
                written = position
                out.flush()
            }
        } catch (_: Throwable) {
            // Yazılan bayt sayısı korunur; kararı çağıran verir.
        }
        return written
    }

    private fun streamCopy(
        src: File,
        out: OutputStream,
        chunk: Int,
        maxBytes: Long,
        expected: Long
    ): Boolean {
        return try {
            FileInputStream(src).use { fin ->
                val bufSize = if (expected in 1L until chunk.toLong()) {
                    expected.toInt().coerceAtLeast(8192)
                } else {
                    chunk
                }
                val buffer = ByteArray(bufSize)
                var remaining = if (maxBytes > 0L) maxBytes else Long.MAX_VALUE
                while (remaining > 0L) {
                    val want = if (remaining < buffer.size.toLong()) remaining.toInt() else buffer.size
                    val read = fin.read(buffer, 0, want)
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                    remaining -= read
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun expectedBytes(src: File, maxBytes: Long): Long {
        val size = src.length()
        return if (maxBytes > 0L && maxBytes < size) maxBytes else size
    }

    /** Akıştan akışa kopyalama (küçük dosyalar, iç önbellek yazımları). */
    fun copyStream(input: InputStream, out: OutputStream, chunk: Int = FAST_CHUNK): Boolean {
        val fin = input as? FileInputStream
        val fout = out as? FileOutputStream
        if (fin != null && fout != null) {
            var movedAny = false
            try {
                val inCh = fin.channel
                val outCh = fout.channel
                val size = inCh.size()
                var pos = inCh.position()
                while (pos < size) {
                    val step = min(TRANSFER_STEP, size - pos)
                    val n = inCh.transferTo(pos, step, outCh)
                    if (n <= 0L) break
                    pos += n
                    movedAny = true
                }
                if (pos >= size) {
                    fout.flush()
                    return true
                }
                if (movedAny) return false
            } catch (_: Throwable) {
                if (movedAny) return false
            }
        }
        return try {
            val buffer = ByteArray(chunk)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                out.write(buffer, 0, read)
            }
            true
        } catch (_: Exception) {
            false
        }
    }
}
