package com.example.muxmaster.cast

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * Ayrı YouTube video (H.264 MP4) ve ses (AAC M4A) akışlarından DASH manifesti üretir.
 * TV toplam süreyi manifestten okur ve ileri/geri sarmayı byte-range ile kendisi yapar.
 * Uygun olmayan her durumda null döner; çağıran eski remux yoluna devam eder.
 */
object YouTubeDash {
    private const val HEAD_BYTES = 1024 * 1024

    class Track(
        val indexStart: Int,
        val indexEnd: Int,
        val durationSec: Double,
        val codecs: String,
        val width: Int,
        val height: Int
    )

    fun build(
        videoUrl: String,
        audioUrl: String,
        headers: Map<String, String>,
        proxyPrefix: String
    ): String? = runCatching {
        val v = parse(fetchHead(videoUrl, headers), video = true) ?: return null
        val a = parse(fetchHead(audioUrl, headers), video = false) ?: return null
        fun proxied(u: String) = proxyPrefix + URLEncoder.encode(u, "UTF-8")
        manifest(v, a, proxied(videoUrl), proxied(audioUrl))
    }.getOrNull()

    private fun fetchHead(url: String, headers: Map<String, String>): ByteArray {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 6000
            conn.readTimeout = 6000
            headers.forEach { (k, value) -> conn.setRequestProperty(k, value) }
            conn.setRequestProperty("Range", "bytes=0-${HEAD_BYTES - 1}")
            check(conn.responseCode == 206 || conn.responseCode == 200)
            val buf = ByteArray(HEAD_BYTES)
            var n = 0
            conn.inputStream.use { input ->
                while (n < buf.size) {
                    val r = input.read(buf, n, buf.size - n)
                    if (r < 0) break
                    n += r
                    // sidx tamamlandıysa gerisini indirme
                    if (findBox(buf, n, "sidx") != null) break
                }
            }
            return buf.copyOf(n)
        } finally {
            conn.disconnect()
        }
    }

    private fun uint(b: ByteArray, at: Int, len: Int): Long {
        var r = 0L
        for (i in 0 until len) r = (r shl 8) or (b[at + i].toLong() and 0xFF)
        return r
    }

    /** Üst seviye MP4 kutusunu (başlangıç, boyut) olarak döner; yalnızca tamamen okunduysa. */
    private fun findBox(b: ByteArray, len: Int, type: String): Pair<Int, Int>? {
        var at = 0
        while (at + 8 <= len) {
            val size = uint(b, at, 4)
            if (size < 8 || at + size > len) return null
            if (String(b, at + 4, 4, Charsets.ISO_8859_1) == type) return at to size.toInt()
            at += size.toInt()
        }
        return null
    }

    fun parse(b: ByteArray, video: Boolean): Track? {
        val (moovAt, moovSize) = findBox(b, b.size, "moov") ?: return null
        val (sidxAt, sidxSize) = findBox(b, b.size, "sidx") ?: return null
        if (sidxAt < moovAt + moovSize) return null
        val moov = String(b, moovAt, moovSize, Charsets.ISO_8859_1)

        var width = 0
        var height = 0
        val codecs = if (video) {
            val entry = moov.indexOf("avc1")
            val cfg = moov.indexOf("avcC")
            if (entry < 0 || cfg < 0) return null
            width = uint(b, moovAt + entry + 28, 2).toInt()
            height = uint(b, moovAt + entry + 30, 2).toInt()
            val p = moovAt + cfg + 5
            String.format(Locale.US, "avc1.%02x%02x%02x", b[p], b[p + 1], b[p + 2])
        } else {
            if (!moov.contains("mp4a")) return null
            "mp4a.40.2"
        }

        val wide = b[sidxAt + 8].toInt() == 1
        val timescale = uint(b, sidxAt + 16, 4)
        var at = sidxAt + 20 + if (wide) 16 else 8
        val count = uint(b, at + 2, 2).toInt()
        at += 4
        var total = 0L
        repeat(count) {
            total += uint(b, at + 4, 4)
            at += 12
        }
        if (timescale <= 0L || total <= 0L) return null
        return Track(sidxAt, sidxAt + sidxSize - 1, total.toDouble() / timescale, codecs, width, height)
    }

    private fun manifest(v: Track, a: Track, videoUrl: String, audioUrl: String): String {
        val duration = String.format(Locale.US, "PT%.3fS", maxOf(v.durationSec, a.durationSec))
        fun set(t: Track, type: String, url: String, bandwidth: Int, size: String) =
            """<AdaptationSet contentType="$type" mimeType="$type/mp4" subsegmentAlignment="true">
<Representation id="$type" codecs="${t.codecs}" bandwidth="$bandwidth"$size>
<BaseURL>${url.replace("&", "&amp;")}</BaseURL>
<SegmentBase indexRange="${t.indexStart}-${t.indexEnd}"><Initialization range="0-${t.indexStart - 1}"/></SegmentBase>
</Representation>
</AdaptationSet>"""
        return """<?xml version="1.0" encoding="UTF-8"?>
<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" profiles="urn:mpeg:dash:profile:isoff-on-demand:2011" type="static" mediaPresentationDuration="$duration" minBufferTime="PT1.5S">
<Period>
${set(v, "video", videoUrl, 5000000, " width=\"${v.width}\" height=\"${v.height}\"")}
${set(a, "audio", audioUrl, 130000, "")}
</Period>
</MPD>
"""
    }
}
