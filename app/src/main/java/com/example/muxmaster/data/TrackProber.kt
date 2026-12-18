package com.example.muxmaster.data

import com.arthenica.ffmpegkit.FFprobeKit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale

/**
 * Videonun ve ses dosyalarının içindeki GERÇEK track'leri ffprobe ile okur.
 * Hiçbir veri uydurulmaz; ffprobe çalışmazsa veya dosya bozuksa boş liste döner.
 *
 * HIZ & TERMAL OPTİMİZASYON:
 *  - `-threads 1`: Prob ve paket taramaları için gereksiz çoklu-çekirdek çözücü havuzu açılmaz.
 *  - `-analyzeduration` / `-probesize` sınırları: Varsayılan 5 MB / 5 sn yerine 1.5 MB / 1.5 sn
 *    (paket probunda 512 KB / 0.5 sn) ile büyük 4K/SAF/ağ dosyalarında okuma miktarı düşürülür.
 */
object TrackProber {

    data class ProbeResult(
        val audioStreams: List<ExistingAudio>,
        val subtitleStreams: List<ExistingSubtitle>,
        val videoCodec: String,
        val resolution: String,
        val durationMs: Long,
        val videoStreamIndex: Int = 0, // mkvmerge -d için: kaynaktaki gerçek video track id'si
        val hasVideo: Boolean = true,
        val pixFmt: String = "",
        /** Gerçek ortalama kare hızı (avg_frame_rate). 0 = bilinmiyor. */
        val fps: Float = 0f,
        /** Toplam kare sayısı (nb_frames). 0 = konteynerde yazmıyor (ör. MKV). */
        val frameCount: Int = 0
    )

    data class ExistingAudio(
        val streamIndex: Int,   // ffmpeg'deki gerçek (absolute) stream index -> -map 0:N için kullanılır
        val codec: String,      // "aac", "opus", "ac3" vs
        val language: String,   // "tur", "eng", "und"
        val title: String,
        val channels: Int,
        val bitrate: String
    )

    data class ExistingSubtitle(
        val streamIndex: Int,
        val codec: String,      // "subrip", "ass", "hdmv_pgs_subtitle" vs
        val language: String,
        val title: String,
        val isForced: Boolean,
        val isDefault: Boolean
    )

    suspend fun probe(videoPath: String): ProbeResult = withContext(Dispatchers.IO) {
        val args = arrayOf(
            "-v", "quiet",
            "-threads", "1",
            "-analyzeduration", "1500000",
            "-probesize", "1572864",
            "-print_format", "json",
            "-show_streams",
            "-show_format",
            videoPath
        )

        val session = FFprobeKit.executeWithArguments(args)
        val jsonOutput = session.output ?: ""

        val empty = ProbeResult(emptyList(), emptyList(), "Unknown", "?x?", 0, 0)
        if (jsonOutput.isBlank()) return@withContext empty

        val root = try {
            JSONObject(jsonOutput)
        } catch (e: Exception) {
            return@withContext empty
        }

        val streams = root.optJSONArray("streams") ?: return@withContext empty
        val formatObj = root.optJSONObject("format")
        val formatBitrateRaw = formatObj?.optString("bit_rate", "0")?.toLongOrNull() ?: 0L

        val audioList = mutableListOf<ExistingAudio>()
        val subList = mutableListOf<ExistingSubtitle>()
        var videoCodec = "Unknown"
        var resolution = "?x?"
        var durationMs = 0L
        var videoStreamIndex = 0
        var hasVideo = false
        var pixFmt = ""
        var fps = 0f
        var frameCount = 0

        for (i in 0 until streams.length()) {
            val stream = streams.getJSONObject(i)
            val codecType = stream.optString("codec_type", "")
            val index = stream.optInt("index", i)
            val tags = stream.optJSONObject("tags")
            val lang = tags?.optString("language", "und") ?: "und"
            val title = tags?.optString("title", "") ?: ""
            val disposition = stream.optJSONObject("disposition")

            when (codecType) {
                "video" -> {
                    // Kapak resmi / thumbnail stream'lerini ("attached pic") video sayma
                    val isAttachedPic = (disposition?.optInt("attached_pic", 0) ?: 0) == 1
                    if (!isAttachedPic) {
                        videoCodec = stream.optString("codec_name", "unknown").uppercase()
                        val w = stream.optInt("width", 0)
                        val h = stream.optInt("height", 0)
                        resolution = if (w > 0 && h > 0) "${w}x${h}" else "?x?"
                        val dur = stream.optString("duration", "0").toDoubleOrNull() ?: 0.0
                        if (dur > 0.0) durationMs = (dur * 1000).toLong()
                        videoStreamIndex = index
                        hasVideo = true
                        pixFmt = stream.optString("pix_fmt", "")
                        // KARE HASSASİYETİ: gerçek kare hızı ve kare sayısı.
                        val rate = parseFrameRate(stream.optString("avg_frame_rate", ""))
                            .takeIf { it > 0f }
                            ?: parseFrameRate(stream.optString("r_frame_rate", ""))
                        if (rate > 0f) fps = rate
                        val nb = stream.optString("nb_frames", "").toIntOrNull() ?: 0
                        if (nb > 0) frameCount = nb
                    }
                }
                "audio" -> {
                    val channels = stream.optInt("channels", 2)
                    var bitrateRaw = stream.optString("bit_rate", "0").toLongOrNull() ?: 0L
                    if (bitrateRaw <= 0L && !hasVideo && formatBitrateRaw > 0L) {
                        bitrateRaw = formatBitrateRaw
                    }
                    val bitrateStr = if (bitrateRaw > 0) "${bitrateRaw / 1000} kbps" else "?"
                    if (durationMs == 0L) {
                        val aDur = stream.optString("duration", "0").toDoubleOrNull() ?: 0.0
                        if (aDur > 0.0) durationMs = (aDur * 1000).toLong()
                    }
                    audioList.add(
                        ExistingAudio(
                            streamIndex = index,
                            codec = stream.optString("codec_name", "unknown"),
                            language = lang,
                            title = title,
                            channels = channels,
                            bitrate = bitrateStr
                        )
                    )
                }
                "subtitle" -> {
                    val isForced = (disposition?.optInt("forced", 0) ?: 0) == 1
                    val isDefault = (disposition?.optInt("default", 0) ?: 0) == 1
                    subList.add(
                        ExistingSubtitle(
                            streamIndex = index,
                            codec = stream.optString("codec_name", "unknown"),
                            language = lang,
                            title = title,
                            isForced = isForced,
                            isDefault = isDefault
                        )
                    )
                }
            }
        }

        if (durationMs == 0L) {
            val dur = formatObj?.optString("duration", "0")?.toDoubleOrNull() ?: 0.0
            durationMs = (dur * 1000).toLong()
        }

        if (durationMs <= 0L && audioList.isNotEmpty()) {
            durationMs = probeAudioDurationMsFallback(videoPath)
        }

        ProbeResult(
            audioList, subList, videoCodec, resolution, durationMs,
            videoStreamIndex, hasVideo, pixFmt, fps, frameCount
        )
    }

    /**
     * ffprobe'un "30000/1001" biçimindeki kare hızı metnini ondalık sayıya çevirir.
     * Geçersiz / "0/0" değerlerde 0 döner (çağıran taraf yedeğe geçer).
     */
    private fun parseFrameRate(raw: String): Float {
        val text = raw.trim()
        if (text.isEmpty() || text == "0/0" || text == "N/A") return 0f
        val parts = text.split('/')
        val num = parts.getOrNull(0)?.toDoubleOrNull() ?: return 0f
        val den = parts.getOrNull(1)?.toDoubleOrNull() ?: 1.0
        if (den <= 0.0) return 0f
        val v = num / den
        return if (v.isFinite() && v > 0.1 && v <= 480.0) v.toFloat() else 0f
    }

    /**
     * Konteyner üstbilgisinde süre yazmayan (ör. ham .aac veya bazı VBR akışları) ses
     * dosyalarında son paket zaman damgasından gerçek süreyi (ms) hesaplar.
     */
    suspend fun probeAudioDurationMsFallback(path: String): Long = withContext(Dispatchers.IO) {
        try {
            val args = arrayOf(
                "-v", "error",
                "-threads", "1",
                "-analyzeduration", "500000",
                "-probesize", "524288",
                "-select_streams", "a:0",
                "-show_entries", "packet=pts_time,duration_time",
                "-of", "csv=p=0",
                path
            )
            val session = FFprobeKit.executeWithArguments(args)
            val out = session.output ?: return@withContext 0L
            var maxEndSec = 0.0
            var totalDurSec = 0.0
            for (line in out.lineSequence()) {
                val trimmed = line.trim()
                if (trimmed.isEmpty()) continue
                val comma = trimmed.indexOf(',')
                val pts = (if (comma >= 0) trimmed.substring(0, comma) else trimmed).toDoubleOrNull()
                val dur = if (comma >= 0 && comma + 1 < trimmed.length) {
                    trimmed.substring(comma + 1).toDoubleOrNull() ?: 0.0
                } else 0.0
                if (dur > 0.0) totalDurSec += dur
                if (pts != null && pts >= 0.0) {
                    val end = pts + dur
                    if (end > maxEndSec) maxEndSec = end
                }
            }
            val bestSec = if (maxEndSec > 0.0) maxEndSec else totalDurSec
            (bestSec * 1000.0).toLong().coerceAtLeast(0L)
        } catch (_: Throwable) {
            0L
        }
    }

    suspend fun findForwardKeyframeSec(
        videoPath: String,
        videoStreamIndex: Int,
        fromSec: Double,
        endSec: Double,
        maxWindowSec: Double = 90.0
    ): Double? = withContext(Dispatchers.IO) {
        if (endSec <= fromSec) return@withContext null

        val searchStart = (fromSec - 0.5).coerceAtLeast(0.0)
        val windowEnd = minOf(fromSec + maxWindowSec, endSec)
        val windowLen = windowEnd - searchStart
        if (windowLen <= 0.0) return@withContext null

        val args = arrayOf(
            "-v", "error",
            "-threads", "1",
            "-analyzeduration", "500000",
            "-probesize", "524288",
            "-select_streams", videoStreamIndex.toString(),
            "-read_intervals", String.format(Locale.US, "%.3f%%+%.3f", searchStart, windowLen),
            "-show_entries", "packet=pts_time,flags",
            "-of", "csv=p=0",
            videoPath
        )

        val session = FFprobeKit.executeWithArguments(args)
        val csvOutput = session.output ?: return@withContext null

        var best: Double? = null
        for (line in csvOutput.lineSequence()) {
            val comma = line.indexOf(',')
            if (comma <= 0 || comma + 1 >= line.length) continue
            // flags genelde "K__" veya "K_D" biçimindedir; 'K' yoksa hızlıca atla
            if (line.indexOf('K', startIndex = comma + 1) < 0) continue
            val pts = line.substring(0, comma).trim().toDoubleOrNull() ?: continue
            if (pts < fromSec - 0.001) continue
            if (pts > endSec) continue
            if (best == null || pts < best) best = pts
        }
        best
    }
}
