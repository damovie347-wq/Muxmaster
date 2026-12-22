package com.example.muxmaster.cast

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * Ayrı YouTube video (AV1 / H.264 MP4, VP9 WebM) ve ses (AAC / Opus) akışlarından DASH manifesti üretir.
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
        val height: Int,
        val container: String = "mp4",
        val initEnd: Int = indexStart - 1
    )

    /** Dosyanın indirilmiş ilk kısmı (init + indeks) ve toplam boyutu. */
    class Head(val bytes: ByteArray, val total: Long, val contentType: String)

    class Result(val manifest: String, val heads: Map<String, Head>)

    fun build(
        videoUrl: String,
        audioUrl: String,
        headers: Map<String, String>,
        proxyPrefix: String
    ): Result? = runCatching {
        // Video ve ses başlıkları paralel indirilir
        val audioTask = java.util.concurrent.CompletableFuture.supplyAsync { fetchHead(audioUrl, headers) }
        val videoHead = fetchHead(videoUrl, headers)
        val audioHead = audioTask.get()
        var v = parse(videoHead.first, video = true)
        val a = parse(audioHead.first, video = false)
        if (v == null || a == null) {
            CastDiagLogger.log("DASH", "indeks okunamadı video=${v != null} audio=${a != null}")
            return null
        }
        // itag 330-337: HDR VP9 (profil 2, 10 bit)
        if (Regex("[?&]itag=33[0-7](&|$)").containsMatchIn(videoUrl)) {
            v = Track(v.indexStart, v.indexEnd, v.durationSec, "vp09.02.51.10", v.width, v.height, v.container, v.initEnd)
        }
        CastDiagLogger.log("DASH", "video=${v.codecs} ${v.width}x${v.height}")
        // 1080p üstü: bazı alıcılar bildirilen seviye/boyuta bakıp akışı baştan eliyor.
        // Seviye 4.1 bildir, boyutu yazma; gerçek çözünürlüğü çözücü akıştan okur.
        if (maxOf(v.width, v.height) > 1920) {
            val codecs = v.codecs
                .replace(Regex("^(vp09\\.\\d\\d)\\.\\d\\d"), "$1.41")
                .replace(Regex("^(av01\\.\\d)\\.\\d\\d[MH]"), "$1.09M")
            v = Track(v.indexStart, v.indexEnd, v.durationSec, codecs, 0, 0, v.container, v.initEnd)
        }
        fun proxied(u: String) = proxyPrefix + URLEncoder.encode(u, "UTF-8")
        Result(
            manifest(v, a, proxied(videoUrl), proxied(audioUrl)),
            mapOf(
                videoUrl to Head(videoHead.first, videoHead.second, "video/${v.container}"),
                audioUrl to Head(audioHead.first, audioHead.second, "audio/${a.container}")
            )
        )
    }.onFailure {
        CastDiagLogger.log("DASH", "hata: ${it.javaClass.simpleName} ${it.message.orEmpty().take(120)}")
    }.getOrNull()

    private fun fetchHead(url: String, headers: Map<String, String>): Pair<ByteArray, Long> {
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
                    // indeks (sidx / Cues) tamamlandıysa gerisini indirme
                    if (if (isWebm(buf, n)) parseWebm(buf, n, true) != null || parseWebm(buf, n, false) != null
                        else findBox(buf, n, "sidx") != null
                    ) break
                }
            }
            val total = conn.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: -1L
            return buf.copyOf(n) to total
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

    private fun isWebm(b: ByteArray, len: Int) = len >= 4 && uint(b, 0, 4) == 0x1A45DFA3L

    private class Element(val id: Long, val start: Int, val data: Int, val size: Long) {
        val end: Long get() = data + size
    }

    private fun element(b: ByteArray, at: Int, len: Int): Element? {
        fun width(first: Int): Int = Integer.numberOfLeadingZeros(first) - 23
        if (at >= len) return null
        val idLen = width(b[at].toInt() and 0xFF)
        if (idLen > 4 || at + idLen >= len) return null
        val sizeLen = width(b[at + idLen].toInt() and 0xFF)
        if (sizeLen > 8 || at + idLen + sizeLen > len) return null
        val size = uint(b, at + idLen, sizeLen) and ((1L shl (7 * sizeLen)) - 1)
        return Element(uint(b, at, idLen), at, at + idLen + sizeLen, size)
    }

    private fun parseWebm(b: ByteArray, len: Int, video: Boolean): Track? {
        var scale = 1_000_000L
        var duration = 0.0
        var codecId = ""
        var width = 0
        var height = 0
        var cuesStart = -1
        var cuesEnd = -1
        var at = 0
        while (at < len) {
            val e = element(b, at, len) ?: break
            // Segment, Info, Tracks, TrackEntry, Video: içine gir
            if (e.id == 0x18538067L || e.id == 0x1549A966L || e.id == 0x1654AE6BL || e.id == 0xAEL || e.id == 0xE0L) {
                at = e.data
                continue
            }
            if (e.id == 0x1F43B675L || e.end > len) break // Cluster ya da eksik veri
            val n = e.size.toInt()
            when (e.id) {
                0x2AD7B1L -> scale = uint(b, e.data, n)
                0x4489L -> duration = if (n == 4) {
                    java.lang.Float.intBitsToFloat(uint(b, e.data, 4).toInt()).toDouble()
                } else {
                    java.lang.Double.longBitsToDouble(uint(b, e.data, 8))
                }
                0x86L -> codecId = String(b, e.data, n, Charsets.ISO_8859_1)
                0xB0L -> width = uint(b, e.data, n).toInt()
                0xBAL -> height = uint(b, e.data, n).toInt()
                0x1C53BB6BL -> {
                    cuesStart = e.start
                    cuesEnd = e.end.toInt() - 1
                }
            }
            at = e.end.toInt()
        }
        if (cuesStart <= 0 || duration <= 0.0) return null
        val codecs = when {
            video && codecId == "V_VP9" -> {
                val long = maxOf(width, height)
                val level = when {
                    long > 2560 -> 51
                    long > 1920 -> 50
                    long > 1280 -> 41
                    long > 854 -> 31
                    else -> 30
                }
                "vp09.00.$level.08"
            }
            !video && codecId == "A_OPUS" -> "opus"
            else -> return null
        }
        return Track(cuesStart, cuesEnd, duration * scale / 1e9, codecs, width, height, "webm")
    }

    fun parse(b: ByteArray, video: Boolean): Track? {
        if (isWebm(b, b.size)) return parseWebm(b, b.size, video)
        val (moovAt, moovSize) = findBox(b, b.size, "moov") ?: return null
        val (sidxAt, sidxSize) = findBox(b, b.size, "sidx") ?: return null
        if (sidxAt < moovAt + moovSize) return null
        val moov = String(b, moovAt, moovSize, Charsets.ISO_8859_1)

        var width = 0
        var height = 0
        val codecs = if (video && moov.contains("av1C")) {
            val entry = moov.indexOf("av01")
            if (entry < 0) return null
            width = uint(b, moovAt + entry + 28, 2).toInt()
            height = uint(b, moovAt + entry + 30, 2).toInt()
            val p = moovAt + moov.indexOf("av1C") + 4
            val profile = (b[p + 1].toInt() and 0xFF) shr 5
            val level = b[p + 1].toInt() and 0x1F
            val flags = b[p + 2].toInt() and 0xFF
            val tier = if (flags and 0x80 != 0) "H" else "M"
            val depth = if (flags and 0x40 == 0) 8 else if (flags and 0x20 != 0) 12 else 10
            String.format(Locale.US, "av01.%d.%02d%s.%02d", profile, level, tier, depth)
        } else if (video) {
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
            """<AdaptationSet contentType="$type" mimeType="$type/${t.container}" subsegmentAlignment="true">
<Representation id="$type" codecs="${t.codecs}" bandwidth="$bandwidth"$size>
<BaseURL>${url.replace("&", "&amp;")}</BaseURL>
<SegmentBase indexRange="${t.indexStart}-${t.indexEnd}"><Initialization range="0-${t.initEnd}"/></SegmentBase>
</Representation>
</AdaptationSet>"""
        return """<?xml version="1.0" encoding="UTF-8"?>
<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" profiles="urn:mpeg:dash:profile:isoff-on-demand:2011" type="static" mediaPresentationDuration="$duration" minBufferTime="PT1.5S">
<Period>
${set(v, "video", videoUrl, 5000000, if (v.width > 0) " width=\"${v.width}\" height=\"${v.height}\"" else "")}
${set(a, "audio", audioUrl, 130000, "")}
</Period>
</MPD>
"""
    }
}
