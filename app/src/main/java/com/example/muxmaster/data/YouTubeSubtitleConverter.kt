package com.example.muxmaster.data

import java.util.Locale

/**
 * YouTube altyazı gövdelerini (TTML, srv3, srv1/`<text>` XML, WebVTT) temiz bir WebVTT metnine çevirir.
 *
 * Saf Kotlin (Android bağımlılığı yok). Hiç altyazı satırı çıkarılamazsa `null` döner; çağıran bir sonraki
 * biçimi/adresi dener (YouTube bazen PO token gerektiğinde 200 + boş gövde döndürür).
 */
object YouTubeSubtitleConverter {

    private class Cue(var startMs: Long, var endMs: Long, val text: String)

    private val VTT_TIME = Regex("""(\d+:\d+(?::\d+)?[.,]\d+)\s*-->\s*(\d+:\d+(?::\d+)?[.,]\d+)""")
    private val CLOCK = Regex("""^(?:(\d+):)?(\d+):(\d+)(?:[.,](\d+))?$""")
    private val OFFSET = Regex("""^(\d+(?:\.\d+)?)(h|m|s|ms)$""")
    private val P_ELEMENT = Regex("""<p\b([^>]*?)(?:/>|>(.*?)</p>)""", RegexOption.DOT_MATCHES_ALL)
    private val TEXT_ELEMENT = Regex("""<text\b([^>]*?)(?:/>|>(.*?)</text>)""", RegexOption.DOT_MATCHES_ALL)
    private val BR_TAG = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
    private val ANY_TAG = Regex("""<[^>]*>""")
    private val ENTITY = Regex("""&(#x[0-9a-fA-F]+|#\d+|[a-zA-Z]+);""")
    private val CDATA = Regex("""<!\[CDATA\[(.*?)]]>""", RegexOption.DOT_MATCHES_ALL)

    /**
     * @param trimOverlap Otomatik/çeviri altyazılarda üst üste binen (kayan) satırları bir sonraki satırın
     *   başlangıcında keser; böylece ekranda aynı anda iki eski satır birikmez.
     */
    fun toVtt(raw: String, trimOverlap: Boolean): String? {
        val text = raw.removePrefix("\uFEFF").trim()
        if (text.isEmpty()) return null

        val cues: List<Cue> = when {
            text.startsWith("WEBVTT") -> parseVtt(text)
            text.startsWith("{") -> parseJson3(text)
            else -> {
                val ttml = parseParagraphs(text)
                if (ttml.isNotEmpty()) ttml else parseTextElements(text)
            }
        }
        val cleaned = normalize(cues, trimOverlap)
        if (cleaned.isEmpty()) return null

        val sb = StringBuilder(cleaned.size * 64 + 16)
        sb.append("WEBVTT\n\n")
        for (c in cleaned) {
            sb.append(formatTime(c.startMs)).append(" --> ").append(formatTime(c.endMs)).append('\n')
            sb.append(escapeVtt(c.text)).append("\n\n")
        }
        return sb.toString()
    }

    // ---------------------------------------------------------------- ayrıştırıcılar

    private fun parseVtt(text: String): List<Cue> {
        val out = ArrayList<Cue>()
        val blocks = text.replace("\r\n", "\n").replace('\r', '\n').split(Regex("\n{2,}"))
        for (block in blocks) {
            val lines = block.split('\n')
            val idx = lines.indexOfFirst { it.contains("-->") }
            if (idx < 0) continue
            val m = VTT_TIME.find(lines[idx]) ?: continue
            val start = parseTime(m.groupValues[1]) ?: continue
            val end = parseTime(m.groupValues[2]) ?: continue
            val body = lines.drop(idx + 1).joinToString("\n")
            val cleaned = cleanText(body)
            if (cleaned.isNotEmpty()) out.add(Cue(start, end, cleaned))
        }
        return out
    }

    /** TTML (`begin`/`end`/`dur`) ve srv3 (`t`/`d`, milisaniye) için `<p>` öğeleri. */
    private fun parseParagraphs(text: String): List<Cue> {
        val out = ArrayList<Cue>()
        for (m in P_ELEMENT.findAll(text)) {
            val attrs = m.groupValues[1]
            val inner = m.groupValues[2]
            if (inner.isEmpty()) continue
            val begin = attr(attrs, "begin")
            val start: Long?
            val end: Long?
            if (begin != null) {
                start = parseTime(begin)
                val endAttr = attr(attrs, "end")
                end = if (endAttr != null) {
                    parseTime(endAttr)
                } else {
                    val dur = parseTime(attr(attrs, "dur"))
                    if (start != null && dur != null) start + dur else null
                }
            } else {
                val t = attr(attrs, "t")?.trim()?.toLongOrNull()
                val d = attr(attrs, "d")?.trim()?.toLongOrNull()
                start = t
                end = if (t != null) t + (d?.takeIf { it > 0L } ?: 2500L) else null
            }
            if (start == null || end == null) continue
            val cleaned = cleanText(inner)
            if (cleaned.isNotEmpty()) out.add(Cue(start, end, cleaned))
        }
        return out
    }

    /** YouTube srv1 / varsayılan biçim: `<text start="0.16" dur="3.2">...</text>` (saniye). */
    private fun parseTextElements(text: String): List<Cue> {
        val out = ArrayList<Cue>()
        for (m in TEXT_ELEMENT.findAll(text)) {
            val attrs = m.groupValues[1]
            val inner = m.groupValues[2]
            if (inner.isEmpty()) continue
            val startSec = attr(attrs, "start")?.trim()?.toDoubleOrNull() ?: continue
            val durSec = attr(attrs, "dur")?.trim()?.toDoubleOrNull() ?: 2.0
            val start = (startSec * 1000.0).toLong()
            val end = ((startSec + durSec) * 1000.0).toLong()
            val cleaned = cleanText(inner)
            if (cleaned.isNotEmpty()) out.add(Cue(start, end, cleaned))
        }
        return out
    }

    /** YouTube json3 biçimi: {"events":[{"tStartMs":..,"dDurationMs":..,"segs":[{"utf8":".."}]}]}. */
    private fun parseJson3(text: String): List<Cue> {
        val out = ArrayList<Cue>()
        val root = runCatching { org.json.JSONObject(text) }.getOrNull() ?: return emptyList()
        val events = root.optJSONArray("events") ?: return emptyList()
        for (i in 0 until events.length()) {
            val ev = events.optJSONObject(i) ?: continue
            if (!ev.has("tStartMs")) continue
            val start = ev.optLong("tStartMs", -1L)
            if (start < 0L) continue
            val dur = ev.optLong("dDurationMs", 2500L).takeIf { it > 0L } ?: 2500L
            val segs = ev.optJSONArray("segs") ?: continue
            val sb = StringBuilder()
            for (j in 0 until segs.length()) {
                val seg = segs.optJSONObject(j) ?: continue
                sb.append(seg.optString("utf8", ""))
            }
            val cleaned = cleanText(sb.toString())
            if (cleaned.isNotEmpty()) out.add(Cue(start, start + dur, cleaned))
        }
        return out
    }

    // ---------------------------------------------------------------- yardımcılar

    private fun attr(attrs: String, name: String): String? {
        val m = Regex("""(?:^|\s)${Regex.escape(name)}\s*=\s*(?:"([^"]*)"|'([^']*)')""").find(attrs) ?: return null
        return m.groups[1]?.value ?: m.groups[2]?.value
    }

    private fun parseTime(value: String?): Long? {
        val t = value?.trim() ?: return null
        if (t.isEmpty()) return null
        CLOCK.matchEntire(t)?.let { m ->
            val h = m.groupValues[1].ifEmpty { "0" }.toLongOrNull() ?: return null
            val min = m.groupValues[2].toLongOrNull() ?: return null
            val sec = m.groupValues[3].toLongOrNull() ?: return null
            val fracRaw = m.groupValues[4]
            val ms = if (fracRaw.isEmpty()) 0L else fracRaw.take(3).padEnd(3, '0').toLongOrNull() ?: 0L
            return ((h * 60L + min) * 60L + sec) * 1000L + ms
        }
        OFFSET.matchEntire(t)?.let { m ->
            val v = m.groupValues[1].toDoubleOrNull() ?: return null
            val factor = when (m.groupValues[2]) {
                "h" -> 3_600_000.0
                "m" -> 60_000.0
                "s" -> 1000.0
                else -> 1.0
            }
            return (v * factor).toLong()
        }
        return t.toDoubleOrNull()?.let { (it * 1000.0).toLong() }
    }

    private fun cleanText(inner: String): String {
        var s = CDATA.replace(inner) { it.groupValues[1] }
        s = BR_TAG.replace(s, "\n")
        s = ANY_TAG.replace(s, "")
        // İki kat kaçışlı varlıklar (&amp;#39;) için iki geçiş
        s = decodeEntities(decodeEntities(s))
        return s.replace("\r", "")
            .lines()
            .map { it.replace('\u00A0', ' ').trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    private fun decodeEntities(s: String): String {
        if (!s.contains('&')) return s
        return ENTITY.replace(s) { m ->
            val name = m.groupValues[1]
            when {
                name.startsWith("#x") || name.startsWith("#X") ->
                    name.substring(2).toIntOrNull(16)?.let(::codePointToString) ?: m.value
                name.startsWith("#") ->
                    name.substring(1).toIntOrNull()?.let(::codePointToString) ?: m.value
                else -> when (name.lowercase(Locale.US)) {
                    "amp" -> "&"
                    "lt" -> "<"
                    "gt" -> ">"
                    "quot" -> "\""
                    "apos" -> "'"
                    "nbsp" -> " "
                    "lrm", "rlm" -> ""
                    else -> m.value
                }
            }
        }
    }

    private fun codePointToString(cp: Int): String? =
        if (cp in 0..0x10FFFF && cp !in 0xD800..0xDFFF) String(Character.toChars(cp)) else null

    private fun normalize(input: List<Cue>, trimOverlap: Boolean): List<Cue> {
        val sorted = input.filter { it.text.isNotBlank() && it.startMs >= 0L }.sortedBy { it.startMs }
        if (sorted.isEmpty()) return emptyList()
        val merged = ArrayList<Cue>(sorted.size)
        for (c in sorted) {
            val prev = merged.lastOrNull()
            if (prev != null && c.startMs == prev.startMs) {
                // Keep the longer/richer cue when YouTube emits duplicate start timestamps
                if (c.text.length >= prev.text.length) {
                    merged[merged.lastIndex] = Cue(c.startMs, maxOf(prev.endMs, c.endMs), c.text)
                } else {
                    prev.endMs = maxOf(prev.endMs, c.endMs)
                }
            } else if (prev != null && c.text == prev.text && c.startMs <= prev.endMs + 250L) {
                prev.endMs = maxOf(prev.endMs, c.endMs)
            } else {
                merged.add(Cue(c.startMs, c.endMs, c.text))
            }
        }
        if (trimOverlap) {
            for (i in 0 until merged.size - 1) {
                val cur = merged[i]
                val next = merged[i + 1]
                if (next.startMs > cur.startMs && next.startMs < cur.endMs) {
                    cur.endMs = next.startMs
                }
            }
        }
        for (c in merged) {
            if (c.endMs <= c.startMs) c.endMs = c.startMs + 1000L
        }
        return merged
    }

    private fun formatTime(ms: Long): String {
        val t = if (ms < 0L) 0L else ms
        val h = t / 3_600_000L
        val m = (t / 60_000L) % 60L
        val s = (t / 1000L) % 60L
        val milli = t % 1000L
        return String.format(Locale.US, "%02d:%02d:%02d.%03d", h, m, s, milli)
    }

    private fun escapeVtt(text: String): String =
        text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
