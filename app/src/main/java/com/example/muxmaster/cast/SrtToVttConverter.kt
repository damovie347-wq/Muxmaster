package com.example.muxmaster.cast

import android.content.Context
import android.net.Uri
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Harici `.srt` altyazıları bellekte anlık olarak `WebVTT (.vtt)` formatına dönüştürür.
 * Türkçe karakterler için UTF-8 doğrulaması ve Windows-1254 (cp1254) geri dönüşü içerir.
 */
object SrtToVttConverter {

    const val VTT_CONTENT_TYPE = "text/vtt; charset=utf-8"
    const val CORS_ALLOW_ORIGIN = "*"

    private val SRT_TIMESTAMP_REGEX = Regex(
        """(\d{1,2}):(\d{2}):(\d{2})[,.](\d{3})\s*-->\s*(\d{1,2}):(\d{2}):(\d{2})[,.](\d{3})(.*)"""
    )

    fun convertFromUri(context: Context, uri: Uri): ByteArray {
        val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("Altyazı dosyası açılamadı: $uri")
        return convertBytes(rawBytes)
    }

    fun convertFromStream(input: InputStream): ByteArray {
        return convertBytes(input.readBytes())
    }

    fun convertBytes(rawBytes: ByteArray): ByteArray {
        val text = decodeBestCharset(rawBytes)
        return convertToVttString(text).toByteArray(StandardCharsets.UTF_8)
    }

    fun convertToVttString(rawText: String): String {
        val cleaned = rawText
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .trim()

        if (cleaned.startsWith("WEBVTT")) {
            return "$cleaned\n"
        }

        if (cleaned.contains("[Events]", ignoreCase = true) || cleaned.contains("Dialogue:", ignoreCase = true)) {
            return convertAssToVttString(cleaned)
        }

        val out = StringBuilder(cleaned.length + 32)
        out.append("WEBVTT\n\n")

        val blocks = cleaned.split(Regex("""\n{2,}"""))
        for (block in blocks) {
            val lines = block.lines().map { it.trimEnd() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue

            var startIdx = 0
            // İlk satır yalnızca sıra numarasıysa (ör. "1", "42") atla
            if (lines.size >= 2 && lines[0].trim().all { it.isDigit() }) {
                startIdx = 1
            }

            val timeLine = lines.getOrNull(startIdx) ?: continue
            val match = SRT_TIMESTAMP_REGEX.matchEntire(timeLine.trim()) ?: continue

            val h1 = match.groupValues[1].padStart(2, '0')
            val m1 = match.groupValues[2]
            val s1 = match.groupValues[3]
            val ms1 = match.groupValues[4]

            val h2 = match.groupValues[5].padStart(2, '0')
            val m2 = match.groupValues[6]
            val s2 = match.groupValues[7]
            val ms2 = match.groupValues[8]
            val settings = match.groupValues[9].trim()

            out.append("$h1:$m1:$s1.$ms1 --> $h2:$m2:$s2.$ms2")
            if (settings.isNotEmpty()) {
                out.append(' ').append(settings)
            }
            out.append('\n')

            for (i in (startIdx + 1) until lines.size) {
                out.append(lines[i]).append('\n')
            }
            out.append('\n')
        }

        return out.toString()
    }


    private fun convertAssToVttString(rawAss: String): String {
        val out = StringBuilder(rawAss.length + 32)
        out.append("WEBVTT\n\n")
        val assOverrideRegex = Regex("\\{[^}]*\\}")
        for (rawLine in rawAss.lines()) {
            val line = rawLine.trim()
            if (!line.startsWith("Dialogue:", ignoreCase = true)) continue
            val payload = line.substringAfter(':').trimStart()
            // Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            val parts = payload.split(',', limit = 10)
            if (parts.size < 10) continue
            val startVtt = normalizeAssTime(parts[1].trim()) ?: continue
            val endVtt = normalizeAssTime(parts[2].trim()) ?: continue
            val text = parts[9]
                .replace(assOverrideRegex, "")
                .replace("\\N", "\n")
                .replace("\\n", "\n")
                .replace("\\h", " ")
                .trim()
            if (text.isEmpty()) continue
            out.append(startVtt).append(" --> ").append(endVtt).append('\n')
            out.append(text).append("\n\n")
        }
        return out.toString()
    }

    private fun normalizeAssTime(assTime: String): String? {
        val parts = assTime.split(':')
        if (parts.size != 3) return null
        val h = parts[0].padStart(2, '0')
        val m = parts[1].padStart(2, '0')
        val secParts = parts[2].split('.')
        val sec = secParts.getOrNull(0)?.padStart(2, '0') ?: return null
        val cs = secParts.getOrNull(1)?.padEnd(3, '0')?.take(3) ?: "000"
        return "$h:$m:$sec.$cs"
    }

    private fun decodeBestCharset(bytes: ByteArray): String {
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return String(bytes, 3, bytes.size - 3, StandardCharsets.UTF_8)
        }
        if (bytes.size >= 2 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xFE.toByte()
        ) {
            return String(bytes, StandardCharsets.UTF_16LE)
        }
        if (bytes.size >= 2 &&
            bytes[0] == 0xFE.toByte() &&
            bytes[1] == 0xFF.toByte()
        ) {
            return String(bytes, StandardCharsets.UTF_16BE)
        }

        val utf8Decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            utf8Decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: Exception) {
            val win1254 = runCatching { Charset.forName("windows-1254") }.getOrNull()
                ?: StandardCharsets.ISO_8859_1
            String(bytes, win1254)
        }
    }
}
