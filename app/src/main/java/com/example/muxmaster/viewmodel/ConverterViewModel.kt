package com.example.muxmaster.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.Process as AndroidProcess
import android.os.SystemClock
import android.provider.DocumentsContract
import android.system.Os
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.arthenica.ffmpegkit.FFmpegKit
import com.example.muxmaster.R
import com.example.muxmaster.data.AppPreferences
import com.example.muxmaster.data.FastCopy
import com.example.muxmaster.data.HeAacEncoder
import com.example.muxmaster.data.InputAccess
import com.example.muxmaster.data.NativeTools
import com.example.muxmaster.data.TrackProber
import com.example.muxmaster.service.MuxCancelBus
import com.example.muxmaster.service.MuxForegroundService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.math.roundToInt

enum class OutputFormat(val extension: String, val mimeType: String, val label: String) {
    OPUS("opus", "audio/opus", "Opus"),
    XHE_AAC("m4a", "audio/mp4", "xHE-AAC"),
    HE_AAC("m4a", "audio/mp4", "HE-AAC"),
    HE_AAC_V2("m4a", "audio/mp4", "HE-AAC v2"),
    MP3("mp3", "audio/mpeg", "MP3");

    /** HE-AAC v1 / v2: Android MediaCodec ile encode edilir. */
    val isHeAac: Boolean get() = this == HE_AAC || this == HE_AAC_V2
}

enum class ConvertStatus { PENDING, CONVERTING, DONE, ERROR }

/** Kullanıcı hedefi bitrate (kbps) olarak mı yoksa hedef dosya boyutu (KB / MB) olarak mı belirledi? */
enum class TargetMode { BITRATE, FILE_SIZE }

enum class FileSizeUnit(val label: String, val bytesPerUnit: Long) {
    KB("KB", 1024L),
    MB("MB", 1024L * 1024L)
}

@Immutable
data class ConvertQueueItem(
    val id: Long,
    val uri: Uri,
    val displayName: String,
    val cachePath: String = "",
    val sourceCodec: String = "",
    val sourceChannels: Int = 2,
    val sourceBitrateLabel: String = "",
    val durationMs: Long = 0L,
    val fileSizeMb: Float = 0f,
    val status: ConvertStatus = ConvertStatus.PENDING,
    val progress: Int = 0,
    val outputSizeMb: Float? = null,
    val errorMessage: String? = null
)

/** Ses çıkışı kanal seçimi. */
enum class ChannelMode { AUTO, MONO, STEREO }

/**
 * Hem Ses Dönüştürücü ekranı (`ConverterViewModel`) hem de Mux ekranındaki yerinde
 * "Sesi Dönüştür" özelliği (`MuxViewModel`) tarafından ortak kullanılan yüksek hızlı
 * ses dönüştürme motoru.
 */
object AudioConversionEngine {

    data class ConversionOutcome(
        val ok: Boolean,
        val effectiveKbps: Int,
        val outputChannels: Int,
        val returnCode: Int? = 0
    )

    private data class ExhaleConfig(val preset: String, val sampleRate: Int, val channels: Int)

    fun calculateBpsForFileSize(durationMs: Long, targetBytes: Long, format: OutputFormat): Int {
        val durationSec = (durationMs / 1000.0).coerceAtLeast(1.0)
        val overheadBytes = when (format) {
            OutputFormat.OPUS -> 1024L + (132.0 * durationSec).toLong()
            OutputFormat.MP3 -> 512L + (18.0 * durationSec).toLong()
            OutputFormat.HE_AAC, OutputFormat.HE_AAC_V2, OutputFormat.XHE_AAC -> 1536L + (95.0 * durationSec).toLong()
        }
        val minBps = when (format) {
            OutputFormat.OPUS -> 6_000
            OutputFormat.XHE_AAC -> 12_000
            OutputFormat.MP3 -> 8_000
            OutputFormat.HE_AAC, OutputFormat.HE_AAC_V2 -> 12_000
        }
        val maxBps = when (format) {
            OutputFormat.OPUS -> 510_000
            OutputFormat.MP3 -> 320_000
            OutputFormat.XHE_AAC -> 192_000
            OutputFormat.HE_AAC -> 160_000
            OutputFormat.HE_AAC_V2 -> 64_000
        }
        val usableBytes = (targetBytes - overheadBytes).coerceAtLeast((durationSec * minBps / 8.0).toLong())
        val rawBps = ((usableBytes * 8.0) / durationSec).roundToInt()
        return rawBps.coerceIn(minBps, maxBps)
    }

    fun resolveOutputChannels(
        format: OutputFormat,
        targetBps: Int,
        channelMode: ChannelMode,
        sourceChannels: Int
    ): Int {
        val kbps = (targetBps / 1000.0).roundToInt()
        val isV2 = format == OutputFormat.HE_AAC_V2 && channelMode != ChannelMode.MONO
        return when {
            format == OutputFormat.OPUS && targetBps < 24_000 -> 1
            format == OutputFormat.MP3 && targetBps < 32_000 -> 1
            channelMode == ChannelMode.MONO -> 1
            channelMode == ChannelMode.STEREO -> 2
            isV2 -> 2
            format == OutputFormat.XHE_AAC && kbps <= 24 -> 1
            format == OutputFormat.OPUS && targetBps < 32_000 -> 1
            format == OutputFormat.MP3 && targetBps < 40_000 -> 1
            format.isHeAac && targetBps < 24_000 -> 1
            sourceChannels <= 1 -> 1
            else -> 2
        }
    }

    suspend fun convertAudioStream(
        app: Application,
        scope: CoroutineScope,
        inputPath: String,
        streamSelector: String = "0:a:0",
        sourceChannels: Int,
        durationMs: Long,
        format: OutputFormat,
        targetMode: TargetMode,
        targetBps: Int,
        targetBytes: Long?,
        channelMode: ChannelMode,
        tempOutput: File,
        onProgress: (Int) -> Unit
    ): ConversionOutcome {
        val outCh = resolveOutputChannels(format, targetBps, channelMode, sourceChannels)
        var returnCodeVal: Int? = 0
        val ok: Boolean = when (format) {
            OutputFormat.XHE_AAC -> {
                convertXheAac(
                    app = app,
                    scope = scope,
                    inputPath = inputPath,
                    streamSelector = streamSelector,
                    sourceChannels = sourceChannels,
                    channelMode = channelMode,
                    targetBps = targetBps,
                    durationMs = durationMs,
                    tempOutput = tempOutput,
                    onProgress = onProgress
                )
            }
            OutputFormat.HE_AAC, OutputFormat.HE_AAC_V2 -> {
                convertHeAac(
                    app = app,
                    scope = scope,
                    inputPath = inputPath,
                    streamSelector = streamSelector,
                    sourceChannels = sourceChannels,
                    format = format,
                    channelMode = channelMode,
                    targetBps = targetBps,
                    durationMs = durationMs,
                    tempOutput = tempOutput,
                    onProgress = onProgress
                )
            }
            OutputFormat.OPUS -> {
                convertOpus(
                    app = app,
                    scope = scope,
                    inputPath = inputPath,
                    streamSelector = streamSelector,
                    sourceChannels = sourceChannels,
                    channelMode = channelMode,
                    targetMode = targetMode,
                    targetBps = targetBps,
                    targetBytes = targetBytes,
                    durationMs = durationMs,
                    tempOutput = tempOutput,
                    onProgress = onProgress
                )
            }
            OutputFormat.MP3 -> {
                val args = buildMp3FfmpegArgs(
                    inputPath = inputPath,
                    streamSelector = streamSelector,
                    sourceChannels = sourceChannels,
                    channelMode = channelMode,
                    targetBps = targetBps,
                    outputPath = tempOutput.absolutePath
                )
                returnCodeVal = runFfmpegAsync(scope, args, durationMs, onProgress)
                returnCodeVal == 0 && tempOutput.exists() && tempOutput.length() > 0L
            }
        }
        val realDurSec = (durationMs / 1000.0).coerceAtLeast(1.0)
        val actualKbps = if (ok && tempOutput.exists() && durationMs > 0L) {
            ((tempOutput.length() * 8.0) / realDurSec / 1000.0).roundToInt().coerceAtLeast(6)
        } else {
            (targetBps / 1000.0).roundToInt().coerceAtLeast(6)
        }
        return ConversionOutcome(
            ok = ok,
            effectiveKbps = actualKbps,
            outputChannels = outCh,
            returnCode = returnCodeVal
        )
    }

    private fun exhaleConfigsFor(targetBps: Int, mode: ChannelMode, sourceChannels: Int): List<ExhaleConfig> {
        val kbps = (targetBps / 1000.0).roundToInt().coerceIn(10, 256)
        val useMono = when (mode) {
            ChannelMode.MONO -> true
            ChannelMode.STEREO -> false
            ChannelMode.AUTO -> kbps <= 24 || sourceChannels <= 1
        }
        val list = mutableListOf<ExhaleConfig>()
        fun addCfg(preset: String, sr: Int, ch: Int) {
            val c = ExhaleConfig(preset, sr, ch)
            if (c !in list) list.add(c)
        }

        if (useMono) {
            when {
                kbps <= 13 -> {
                    addCfg("a", 22050, 1)
                    addCfg("0", 24000, 1)
                    addCfg("a", 32000, 1)
                }
                kbps <= 17 -> {
                    addCfg("0", 32000, 1)
                    addCfg("a", 32000, 1)
                    addCfg("a", 22050, 1)
                }
                kbps <= 21 -> {
                    addCfg("a", 44100, 1)
                    addCfg("b", 32000, 1)
                    addCfg("a", 32000, 1)
                }
                kbps <= 26 -> {
                    addCfg("b", 44100, 1)
                    addCfg("c", 32000, 1)
                    addCfg("1", 32000, 1)
                }
                kbps <= 30 -> {
                    addCfg("c", 44100, 1)
                    addCfg("1", 32000, 1)
                }
                kbps <= 35 -> {
                    addCfg("1", 44100, 1)
                    addCfg("d", 44100, 1)
                }
                kbps <= 44 -> addCfg("2", 44100, 1)
                kbps <= 52 -> addCfg("3", 48000, 1)
                kbps <= 60 -> addCfg("4", 48000, 1)
                kbps <= 68 -> addCfg("5", 48000, 1)
                kbps <= 76 -> addCfg("6", 48000, 1)
                kbps <= 84 -> addCfg("7", 48000, 1)
                kbps <= 92 -> addCfg("8", 48000, 1)
                else -> addCfg("9", 48000, 1)
            }
            addCfg("a", 32000, 1)
            addCfg("1", 32000, 1)
        } else {
            when {
                kbps <= 26 -> {
                    addCfg("a", 22050, 2)
                    addCfg("0", 24000, 2)
                    addCfg("a", 32000, 2)
                }
                kbps <= 34 -> {
                    addCfg("a", 32000, 2)
                    addCfg("0", 32000, 2)
                    addCfg("a", 44100, 2)
                }
                kbps <= 43 -> {
                    addCfg("a", 44100, 2)
                    addCfg("b", 32000, 2)
                    addCfg("1", 32000, 2)
                }
                kbps <= 52 -> {
                    addCfg("b", 44100, 2)
                    addCfg("1", 32000, 2)
                }
                kbps <= 59 -> {
                    addCfg("c", 44100, 2)
                    addCfg("1", 44100, 2)
                }
                kbps <= 68 -> {
                    addCfg("1", 44100, 2)
                    addCfg("d", 44100, 2)
                }
                kbps <= 75 -> {
                    addCfg("e", 44100, 2)
                    addCfg("2", 44100, 2)
                }
                kbps <= 88 -> {
                    addCfg("2", 44100, 2)
                    addCfg("f", 44100, 2)
                }
                kbps <= 104 -> {
                    addCfg("3", 48000, 2)
                    addCfg("g", 48000, 2)
                }
                kbps <= 120 -> addCfg("4", 48000, 2)
                kbps <= 136 -> addCfg("5", 48000, 2)
                kbps <= 152 -> addCfg("6", 48000, 2)
                kbps <= 168 -> addCfg("7", 48000, 2)
                kbps <= 184 -> addCfg("8", 48000, 2)
                else -> addCfg("9", 48000, 2)
            }
            addCfg("a", 32000, 2)
            addCfg("1", 44100, 2)
        }
        return list
    }

    private suspend fun convertXheAac(
        app: Application,
        scope: CoroutineScope,
        inputPath: String,
        streamSelector: String,
        sourceChannels: Int,
        channelMode: ChannelMode,
        targetBps: Int,
        durationMs: Long,
        tempOutput: File,
        onProgress: (Int) -> Unit
    ): Boolean {
        if (!NativeTools.hasExhale(app)) return false

        val configs = exhaleConfigsFor(targetBps, channelMode, sourceChannels)
        var lastWavKey = ""
        val wavFile = File(tempOutput.parentFile, "xhe_in_${System.currentTimeMillis()}.wav")

        try {
            for (cfg in configs) {
                val wavKey = "${cfg.sampleRate}_${cfg.channels}"
                if (wavKey != lastWavKey || !wavFile.exists() || wavFile.length() <= 44L) {
                    wavFile.delete()
                    val wavArgs = arrayOf(
                        "-y",
                        "-err_detect", "ignore_err",
                        "-i", inputPath,
                        "-vn", "-sn", "-dn",
                        "-map_metadata", "-1",
                        "-map_chapters", "-1",
                        "-map", streamSelector,
                        "-ar", cfg.sampleRate.toString(),
                        "-ac", cfg.channels.toString(),
                        "-bitexact",
                        "-c:a", "pcm_s16le",
                        "-f", "wav",
                        "-threads", "2",
                        wavFile.absolutePath
                    )
                    val rc = runFfmpegAsync(scope, wavArgs, durationMs) { pct -> onProgress((pct * 35) / 100) }
                    if (rc != 0 || !wavFile.exists() || wavFile.length() <= 44L) continue
                    lastWavKey = wavKey
                }

                tempOutput.delete()
                val realDurSec = ((wavFile.length() - 44L).toDouble() / (cfg.sampleRate * cfg.channels * 2.0)).coerceAtLeast(1.0)
                val estOutBytes = ((targetBps / 8.0) * realDurSec).toLong().coerceAtLeast(8_192L)

                val watcherJob = scope.launch(Dispatchers.IO) {
                    var lastReported = -1
                    while (isActive) {
                        delay(500L)
                        val cur = if (tempOutput.exists()) tempOutput.length() else 0L
                        if (cur > 0L) {
                            val pct = ((cur * 100L) / estOutBytes).toInt().coerceIn(1, 95)
                            val mapped = 35 + (pct * 63) / 100
                            if (mapped != lastReported) {
                                lastReported = mapped
                                scope.launch(Dispatchers.Main) { onProgress(mapped) }
                            }
                        }
                    }
                }

                val res = try {
                    NativeTools.run(
                        app,
                        NativeTools.exhalePath(app),
                        listOf(cfg.preset, wavFile.absolutePath, tempOutput.absolutePath)
                    )
                } finally {
                    watcherJob.cancel()
                }

                if (res.exitCode == 0 && tempOutput.exists() && tempOutput.length() > 256L) {
                    onProgress(100)
                    return true
                }
            }
            return false
        } finally {
            runCatching { wavFile.delete() }
        }
    }

    private suspend fun convertOpus(
        app: Application,
        scope: CoroutineScope,
        inputPath: String,
        streamSelector: String,
        sourceChannels: Int,
        channelMode: ChannelMode,
        targetMode: TargetMode,
        targetBps: Int,
        targetBytes: Long?,
        durationMs: Long,
        tempOutput: File,
        onProgress: (Int) -> Unit
    ): Boolean {
        val channels = when {
            targetBps < 24_000 -> 1
            channelMode == ChannelMode.MONO -> 1
            channelMode == ChannelMode.STEREO -> 2
            targetBps < 32_000 -> 1
            sourceChannels <= 1 -> 1
            else -> 2
        }

        val effectiveBps = if (targetMode == TargetMode.FILE_SIZE && targetBytes != null && durationMs > 0L) {
            calculateBpsForFileSize(durationMs, targetBytes, OutputFormat.OPUS)
        } else {
            targetBps.coerceIn(6_000, 510_000)
        }

        // TEK GEÇİŞ (ZERO-PCM DISK I/O): Eski yol önce yüzlerce MB ham PCM (.raw) dosyasını
        // diske yazıp sonra okuyordu. Doğrudan bellekte tek geçişle libopus kodlaması
        // ara disk I/O'sunu tamamen ortadan kaldırır ve ~2-3x daha hızlı çalışır.
        tempOutput.delete()
        val directArgs = arrayOf(
            "-y",
            "-err_detect", "ignore_err",
            "-i", inputPath,
            "-vn", "-sn", "-dn",
            "-map_metadata", "-1",
            "-map_chapters", "-1",
            "-map", streamSelector,
            "-ar", "48000",
            "-ac", channels.toString(),
            "-c:a", "libopus",
            "-application", "audio",
            "-vbr", "constrained",
            "-frame_duration", "20",
            "-compression_level", if (effectiveBps <= 64_000) "10" else "8",
            "-b:a", effectiveBps.toString(),
            "-threads", "2",
            tempOutput.absolutePath
        )
        val directRc = runFfmpegAsync(scope, directArgs, durationMs) { pct -> onProgress(pct) }
        if (directRc == 0 && tempOutput.exists() && tempOutput.length() > 64L) {
            onProgress(100)
            return true
        }

        val pcm = File(tempOutput.parentFile, "opus_pcm_${System.currentTimeMillis()}.raw")
        try {
            val pcmArgs = arrayOf(
                "-y",
                "-err_detect", "ignore_err",
                "-i", inputPath,
                "-vn", "-sn", "-dn",
                "-map_metadata", "-1",
                "-map_chapters", "-1",
                "-map", streamSelector,
                "-ar", "48000",
                "-ac", channels.toString(),
                "-c:a", "pcm_s16le",
                "-f", "s16le",
                "-threads", "2",
                pcm.absolutePath
            )
            val rc = runFfmpegAsync(scope, pcmArgs, durationMs) { pct -> onProgress((pct * 35) / 100) }
            if (rc != 0 || !pcm.exists() || pcm.length() <= 0L) return false

            val realDurationMs = ((pcm.length().toDouble() / (48000.0 * channels * 2.0)) * 1000.0).toLong().coerceAtLeast(1000L)
            val fallbackBps = if (targetMode == TargetMode.FILE_SIZE && targetBytes != null) {
                calculateBpsForFileSize(realDurationMs, targetBytes, OutputFormat.OPUS)
            } else {
                effectiveBps
            }

            if (NativeTools.hasOpusenc(app)) {
                tempOutput.delete()
                val res = NativeTools.run(
                    app,
                    NativeTools.opusencPath(app),
                    listOf(pcm.absolutePath, tempOutput.absolutePath, channels.toString(), fallbackBps.toString())
                ) { pct ->
                    scope.launch(Dispatchers.Main) { onProgress(35 + (pct * 65) / 100) }
                }
                if (res.exitCode == 0 && tempOutput.exists() && tempOutput.length() > 64L) {
                    onProgress(100)
                    return true
                }
            }
            return false
        } finally {
            runCatching { pcm.delete() }
        }
    }

    private suspend fun convertHeAac(
        app: Application,
        scope: CoroutineScope,
        inputPath: String,
        streamSelector: String,
        sourceChannels: Int,
        format: OutputFormat,
        channelMode: ChannelMode,
        targetBps: Int,
        durationMs: Long,
        tempOutput: File,
        onProgress: (Int) -> Unit
    ): Boolean {
        val isV2 = format == OutputFormat.HE_AAC_V2 && channelMode != ChannelMode.MONO
        val channels = when (channelMode) {
            ChannelMode.MONO -> 1
            ChannelMode.STEREO -> 2
            ChannelMode.AUTO -> when {
                isV2 -> 2
                targetBps < 24_000 -> 1
                sourceChannels <= 1 -> 1
                else -> 2
            }
        }
        val sampleRate = if (targetBps < 24_000) 32000 else 44100
        val loBps = if (isV2) 14_000 else if (channels == 1) 12_000 else 20_000
        val hiBps = if (isV2) 64_000 else if (channels == 1) 96_000 else 160_000
        val effectiveBps = targetBps.coerceIn(loBps, hiBps)

        val pcm = File(tempOutput.parentFile, "pcm_${System.currentTimeMillis()}.raw")
        try {
            val args = arrayOf(
                "-y",
                "-err_detect", "ignore_err",
                "-i", inputPath,
                "-vn", "-sn", "-dn",
                "-map_metadata", "-1",
                "-map_chapters", "-1",
                "-map", streamSelector,
                "-ar", sampleRate.toString(),
                "-ac", channels.toString(),
                "-c:a", "pcm_s16le",
                "-f", "s16le",
                "-threads", "2",
                pcm.absolutePath
            )
            val rc = runFfmpegAsync(scope, args, durationMs) { pct -> onProgress((pct * 35) / 100) }
            if (rc != 0 || !pcm.exists() || pcm.length() <= 0L) return false

            val profile = if (isV2) HeAacEncoder.PROFILE_HE_V2 else HeAacEncoder.PROFILE_HE
            val callerJob = coroutineContext[Job]
            return withContext(Dispatchers.Default) {
                MuxForegroundService.boostAllProcessThreads()
                HeAacEncoder.encodeBps(
                    pcmFile = pcm,
                    outFile = tempOutput,
                    sampleRate = sampleRate,
                    channels = channels,
                    bitrateBps = effectiveBps,
                    profile = profile,
                    onProgress = { pct -> scope.launch(Dispatchers.Main) { onProgress(35 + (pct * 65) / 100) } },
                    isCancelled = { callerJob?.isActive == false }
                ) && tempOutput.exists() && tempOutput.length() > 0L
            }
        } finally {
            runCatching { pcm.delete() }
        }
    }

    private fun buildMp3FfmpegArgs(
        inputPath: String,
        streamSelector: String,
        sourceChannels: Int,
        channelMode: ChannelMode,
        targetBps: Int,
        outputPath: String
    ): Array<String> {
        val clampedBps = targetBps.coerceIn(8_000, 320_000)
        val acValue: String = when {
            clampedBps < 32_000 -> "1"
            channelMode == ChannelMode.MONO -> "1"
            channelMode == ChannelMode.STEREO -> "2"
            clampedBps < 40_000 -> "1"
            sourceChannels <= 1 -> "1"
            else -> "2"
        }
        val sampleRate: String = when {
            clampedBps < 16_000 -> "16000"
            clampedBps < 32_000 -> "24000"
            clampedBps < 48_000 -> "32000"
            else -> "44100"
        }
        return arrayOf(
            "-y",
            "-err_detect", "ignore_err",
            "-i", inputPath,
            "-vn", "-sn", "-dn",
            "-map_metadata", "-1",
            "-map_chapters", "-1",
            "-map", streamSelector,
            "-ar", sampleRate,
            "-ac", acValue,
            "-c:a", "libmp3lame",
            "-write_xing", "1",
            "-b:a", clampedBps.toString(),
            "-threads", "2",
            outputPath
        )
    }

    suspend fun runFfmpegAsync(
        scope: CoroutineScope,
        args: Array<String>,
        durationMs: Long,
        onProgress: (Int) -> Unit
    ): Int? = suspendCancellableCoroutine { cont ->
        val callerTid = AndroidProcess.myTid()
        runCatching { AndroidProcess.setThreadPriority(callerTid, AndroidProcess.THREAD_PRIORITY_URGENT_AUDIO) }
        MuxForegroundService.boostAllProcessThreads()

        var lastPct = -1
        var lastEmitMs = 0L
        var boostedWorkers = false

        val session = FFmpegKit.executeWithArgumentsAsync(
            args,
            { completedSession ->
                val rc = completedSession.returnCode?.value
                if (cont.isActive) cont.resume(rc)
            },
            null
        ) { stats ->
            if (!boostedWorkers) {
                boostedWorkers = true
                MuxForegroundService.boostAllProcessThreads()
            }
            if (durationMs > 0) {
                val pct = ((stats.time.toFloat() / durationMs) * 100f).toInt().coerceIn(0, 100)
                val now = SystemClock.elapsedRealtime()
                if (pct != lastPct && (now - lastEmitMs >= 500L || pct == 0 || pct == 100)) {
                    lastPct = pct
                    lastEmitMs = now
                    scope.launch(Dispatchers.Main) { onProgress(pct) }
                }
            }
        }
        cont.invokeOnCancellation { runCatching { session.cancel() } }
    }
}

class ConverterViewModel(private val app: Application) : AndroidViewModel(app) {

    private val prefs = AppPreferences(app)

    var queue by mutableStateOf<List<ConvertQueueItem>>(emptyList())
        private set
    var outputFormat by mutableStateOf(OutputFormat.OPUS)
        private set
    var targetMode by mutableStateOf(TargetMode.BITRATE)
        private set
    var bitrateKbpsText by mutableStateOf("128")
        private set
    var targetSizeText by mutableStateOf("750")
        private set
    var targetSizeUnit by mutableStateOf(FileSizeUnit.KB)
        private set
    /** Çıkış kanal düzeni: Otomatik / Mono / Stereo */
    var channelMode by mutableStateOf(ChannelMode.AUTO)
        private set
    var outputFolderUri by mutableStateOf<Uri?>(null)
        private set
    var isLoading by mutableStateOf(false)
        private set
    var loadingMessage by mutableStateOf("")
        private set
    var isConverting by mutableStateOf(false)
        private set
    var convertProgress by mutableStateOf(0)
        private set
    var currentFileName by mutableStateOf("")
        private set
    var resultMessage by mutableStateOf<String?>(null)
        private set
    var isSuccess by mutableStateOf(false)
        private set

    private var convertJob: Job? = null
    private var nextId = 0L

    init {
        prefs.defaultOutputFolder?.let { outputFolderUri = it }
    }

    fun cancelConvert() { convertJob?.cancel() }

    private fun resetFinishedItemsForReconvert() {
        if (queue.any { it.status == ConvertStatus.DONE || it.status == ConvertStatus.ERROR }) {
            queue = queue.map {
                if (it.status == ConvertStatus.DONE || it.status == ConvertStatus.ERROR) {
                    it.copy(status = ConvertStatus.PENDING, progress = 0, errorMessage = null)
                } else it
            }
        }
    }

    fun selectFormat(format: OutputFormat) {
        if (!isConverting) {
            outputFormat = format
            resetFinishedItemsForReconvert()
        }
    }

    fun selectTargetMode(mode: TargetMode) {
        if (!isConverting) {
            targetMode = mode
            resetFinishedItemsForReconvert()
        }
    }

    fun updateTargetSizeText(value: String) {
        val normalized = value.replace(',', '.')
        val sb = StringBuilder()
        var hasDot = false
        for (ch in normalized) {
            if (ch.isDigit()) {
                sb.append(ch)
            } else if (ch == '.' && !hasDot) {
                hasDot = true
                sb.append(ch)
            }
            if (sb.length >= 7) break
        }
        targetSizeText = sb.toString()
        if (!isConverting) resetFinishedItemsForReconvert()
    }

    fun selectTargetSizeUnit(unit: FileSizeUnit) {
        if (!isConverting) {
            targetSizeUnit = unit
            resetFinishedItemsForReconvert()
        }
    }

    fun applySizePreset(valueText: String, unit: FileSizeUnit) {
        if (isConverting) return
        targetSizeText = valueText
        targetSizeUnit = unit
        resetFinishedItemsForReconvert()
    }

    fun parseTargetSizeBytes(): Long? {
        val v = targetSizeText.replace(',', '.').toDoubleOrNull() ?: return null
        if (v <= 0.0) return null
        val bytes = (v * targetSizeUnit.bytesPerUnit.toDouble()).toLong()
        if (bytes < 8L * 1024L || bytes > 500L * 1024L * 1024L) return null
        return bytes
    }

    fun isTargetValid(): Boolean = when (targetMode) {
        TargetMode.BITRATE -> {
            val br = bitrateKbpsText.toIntOrNull()
            br != null && br in 6..512
        }
        TargetMode.FILE_SIZE -> parseTargetSizeBytes() != null
    }

    fun calculateBpsForFileSize(durationMs: Long, targetBytes: Long, format: OutputFormat = outputFormat): Int =
        AudioConversionEngine.calculateBpsForFileSize(durationMs, targetBytes, format)

    fun previewAutoBitrateKbps(item: ConvertQueueItem): Int? {
        val targetBytes = parseTargetSizeBytes() ?: return null
        if (item.durationMs <= 0L) return null
        val bps = calculateBpsForFileSize(item.durationMs, targetBytes, outputFormat)
        return (bps / 1000.0).roundToInt().coerceAtLeast(6)
    }

    fun onAudioFilesSelected(files: List<Pair<Uri, String>>) {
        if (files.isEmpty()) return
        viewModelScope.launch {
            isLoading = true
            resultMessage = null
            isSuccess = false

            var added = 0
            var processed = 0
            val newItems = mutableListOf<ConvertQueueItem>()
            files.chunked(4).forEach { batch ->
                val jobs = batch.map { (uri, displayName) ->
                    val id = nextId++
                    Pair(id, Triple(uri, displayName, extensionFromName(displayName).ifBlank { "bin" }))
                }
                val batchResults = coroutineScope {
                    jobs.map { (id, info) ->
                        val (uri, displayName, ext) = info
                        async(Dispatchers.IO) {
                            val cachePath = copyUriToCache(uri, "src_${id}_${System.currentTimeMillis()}.$ext")
                                ?: return@async null
                            val sizeMb = InputAccess.length(cachePath).toFloat() / (1024 * 1024)
                            val probe = TrackProber.probe(cachePath)
                            val firstAudio = probe.audioStreams.firstOrNull()
                            if (firstAudio != null) {
                                ConvertQueueItem(
                                    id = id, uri = uri, displayName = displayName, cachePath = cachePath,
                                    sourceCodec = firstAudio.codec.uppercase(), sourceChannels = firstAudio.channels,
                                    sourceBitrateLabel = firstAudio.bitrate, durationMs = probe.durationMs, fileSizeMb = sizeMb
                                )
                            } else {
                                runCatching { InputAccess.release(cachePath) }
                                null
                            }
                        }
                    }.awaitAll()
                }
                processed += batch.size
                loadingMessage = "$processed/${files.size}"
                batchResults.forEach { item ->
                    if (item != null) {
                        newItems.add(item)
                        added++
                    }
                }
            }
            if (newItems.isNotEmpty()) {
                queue = queue + newItems
            }

            isLoading = false
            loadingMessage = ""
            if (added == 0) {
                resultMessage = app.getString(R.string.err_no_files_analyzed)
                isSuccess = false
            }
        }
    }

    fun removeFromQueue(id: Long) {
        if (isConverting) return
        val item = queue.firstOrNull { it.id == id }
        queue = queue.filterNot { it.id == id }
        if (item != null) {
            viewModelScope.launch(Dispatchers.IO) { runCatching { InputAccess.release(item.cachePath) } }
        }
    }

    fun clearQueue() {
        if (isConverting) return
        val old = queue
        queue = emptyList()
        resultMessage = null; isSuccess = false; convertProgress = 0
        viewModelScope.launch(Dispatchers.IO) {
            old.forEach { runCatching { InputAccess.release(it.cachePath) } }
        }
    }

    fun selectChannelMode(mode: ChannelMode) {
        channelMode = mode
        if (!isConverting) resetFinishedItemsForReconvert()
    }

    fun updateBitrateText(value: String) {
        bitrateKbpsText = value.filter { it.isDigit() }.take(4)
        if (!isConverting) resetFinishedItemsForReconvert()
    }

    fun setOutputFolder(uri: Uri) {
        outputFolderUri = uri
        try {
            app.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (_: SecurityException) { }
        prefs.defaultOutputFolder = uri
    }

    fun clearResult() { resultMessage = null; isSuccess = false }

    fun dismissAndReset() {
        if (isConverting) return
        val old = queue
        queue = emptyList()
        resultMessage = null; isSuccess = false; convertProgress = 0
        viewModelScope.launch(Dispatchers.IO) {
            old.forEach { runCatching { InputAccess.release(it.cachePath) } }
        }
    }

    override fun onCleared() {
        super.onCleared()
        val old = queue
        old.forEach { runCatching { InputAccess.release(it.cachePath) } }
    }

    fun startConvert() {
        val outFolder = outputFolderUri
        val mode = targetMode
        val manualBitrateKbps = bitrateKbpsText.toIntOrNull()
        val targetBytes = parseTargetSizeBytes()
        val toProcess = queue.filter { it.status == ConvertStatus.PENDING || it.status == ConvertStatus.ERROR }

        if (toProcess.isEmpty()) { resultMessage = app.getString(R.string.err_no_pending_files); isSuccess = false; return }
        if (outFolder == null) { resultMessage = app.getString(R.string.err_no_output_folder); isSuccess = false; return }
        if (mode == TargetMode.BITRATE && (manualBitrateKbps == null || manualBitrateKbps < 6 || manualBitrateKbps > 512)) {
            resultMessage = app.getString(R.string.err_invalid_bitrate); isSuccess = false; return
        }
        if (mode == TargetMode.FILE_SIZE && targetBytes == null) {
            resultMessage = app.getString(R.string.err_invalid_target_size); isSuccess = false; return
        }
        if (isConverting) return

        convertJob = viewModelScope.launch {
            MuxForegroundService.start(app)
            MuxCancelBus.onCancelRequested = { cancelConvert() }
            var activeTempOutput: File? = null
            try {
                isConverting = true; resultMessage = null; isSuccess = false; convertProgress = 0

                var doneCount = 0
                var errorCount = 0
                val total = toProcess.size
                val format = outputFormat

                for (item in toProcess) {
                    currentFileName = item.displayName
                    updateQueueItem(item.id) { it.copy(status = ConvertStatus.CONVERTING, progress = 0) }

                    val resolvedDurationMs = if (item.durationMs > 0L) {
                        item.durationMs
                    } else {
                        val probed = TrackProber.probeAudioDurationMsFallback(item.cachePath)
                        if (probed > 0L) {
                            updateQueueItem(item.id) { it.copy(durationMs = probed) }
                        }
                        probed
                    }

                    val targetBps: Int = if (mode == TargetMode.FILE_SIZE && targetBytes != null) {
                        calculateBpsForFileSize(resolvedDurationMs, targetBytes, format)
                    } else {
                        ((manualBitrateKbps ?: 128).coerceIn(6, 512)) * 1000
                    }

                    val directFolder = withContext(Dispatchers.IO) {
                        resolveTreeFolderToFile(outFolder)?.takeIf { it.isDirectory && it.canWrite() }
                    }
                    val tempOutput = if (directFolder != null) {
                        File(directFolder, ".converttmp_${item.id}_${System.currentTimeMillis()}.${format.extension}")
                    } else {
                        val workDir = File(app.cacheDir, "convert_work").also { it.mkdirs() }
                        File(workDir, "out_${item.id}_${System.currentTimeMillis()}.${format.extension}")
                    }
                    tempOutput.delete()
                    activeTempOutput = tempOutput

                    val doneSoFar = doneCount + errorCount
                    val progressCb: (Int) -> Unit = { pct ->
                        updateQueueItem(item.id) { it.copy(progress = pct) }
                        convertProgress = ((((doneSoFar).toFloat() + pct / 100f) / total) * 100).toInt().coerceIn(0, 99)
                        MuxForegroundService.update(
                            app, convertProgress,
                            app.getString(R.string.notif_converting_progress, item.displayName, pct)
                        )
                    }

                    val outcome = AudioConversionEngine.convertAudioStream(
                        app = app,
                        scope = viewModelScope,
                        inputPath = item.cachePath,
                        streamSelector = "0:a:0",
                        sourceChannels = item.sourceChannels,
                        durationMs = resolvedDurationMs,
                        format = format,
                        targetMode = mode,
                        targetBps = targetBps,
                        targetBytes = targetBytes,
                        channelMode = channelMode,
                        tempOutput = tempOutput,
                        onProgress = progressCb
                    )

                    if (!outcome.ok) {
                        errorCount++
                        val errText = if (format == OutputFormat.XHE_AAC || format.isHeAac) {
                            app.getString(R.string.err_heaac_failed)
                        } else {
                            app.getString(R.string.err_ffmpeg_code, (outcome.returnCode ?: -1).toString())
                        }
                        updateQueueItem(item.id) { it.copy(status = ConvertStatus.ERROR, errorMessage = errText) }
                        runCatching { tempOutput.delete() }
                    } else {
                        val rawName = item.displayName.substringBeforeLast('.', item.displayName)
                        val finalSizeBytes = tempOutput.length()
                        val effectiveKbps = (targetBps / 1000.0).roundToInt().coerceAtLeast(6)

                        val copyOk = withContext(Dispatchers.IO) {
                            saveOutputToFolder(
                                item = item,
                                tempOutput = tempOutput,
                                outFolder = outFolder,
                                rawName = rawName,
                                format = format,
                                effectiveKbps = effectiveKbps,
                                sourceCachePath = item.cachePath
                            )
                        }
                        runCatching { tempOutput.delete() }

                        if (copyOk) {
                            doneCount++
                            updateQueueItem(item.id) {
                                it.copy(status = ConvertStatus.DONE, progress = 100, outputSizeMb = finalSizeBytes / (1024f * 1024f))
                            }
                        } else {
                            errorCount++
                            updateQueueItem(item.id) { it.copy(status = ConvertStatus.ERROR, errorMessage = app.getString(R.string.err_save_failed)) }
                        }
                    }

                    convertProgress = (((doneCount + errorCount).toFloat() / total) * 100).toInt().coerceIn(0, 100)
                }

                convertProgress = 100
                currentFileName = ""
                resultMessage = if (errorCount == 0) {
                    app.getString(R.string.result_convert_success_all, doneCount, total, format.label)
                } else {
                    app.getString(R.string.result_convert_partial, doneCount, total, errorCount)
                }
                isSuccess = errorCount == 0
            } catch (c: CancellationException) {
                resultMessage = app.getString(R.string.result_cancelled); isSuccess = false; currentFileName = ""
                throw c
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    activeTempOutput?.let { if (it.exists()) runCatching { it.delete() } }
                }
                isConverting = false
                MuxCancelBus.onCancelRequested = null
                MuxForegroundService.stop(app, resultMessage, isSuccess)
            }
        }
    }

    private fun saveOutputToFolder(
        item: ConvertQueueItem,
        tempOutput: File,
        outFolder: Uri,
        rawName: String,
        format: OutputFormat,
        effectiveKbps: Int,
        sourceCachePath: String
    ): Boolean {
        val expectedLen = tempOutput.length()
        if (expectedLen <= 0L) return false

        val directFolder = resolveTreeFolderToFile(outFolder)
        if (directFolder != null && directFolder.isDirectory && directFolder.canWrite()) {
            try {
                var finalName = "$rawName.${format.extension}"
                var targetFile = File(directFolder, finalName)
                if (isSameAsSourceFile(item, sourceCachePath, targetFile)) {
                    finalName = "${rawName}_${effectiveKbps}kbps.${format.extension}"
                    targetFile = File(directFolder, finalName)
                }
                if (targetFile.exists()) {
                    targetFile.delete()
                }
                val movedDirect = tempOutput.parentFile == directFolder && tempOutput.renameTo(targetFile)
                if (!movedDirect) {
                    val copiedDirect = targetFile.outputStream().use { out -> FastCopy.copyTo(tempOutput, out) }
                    if (!copiedDirect) throw java.io.IOException("FastCopy failed")
                }
                if (targetFile.length() != expectedLen) {
                    runCatching { RandomAccessFile(targetFile, "rw").use { it.setLength(expectedLen) } }
                }
                if (targetFile.exists() && targetFile.length() == expectedLen) {
                    android.media.MediaScannerConnection.scanFile(
                        app,
                        arrayOf(targetFile.absolutePath),
                        arrayOf(format.mimeType),
                        null
                    )
                    return true
                }
            } catch (_: Throwable) { }
        }

        return try {
            val tree = DocumentFile.fromTreeUri(app, outFolder) ?: return false
            var finalName = "$rawName.${format.extension}"
            val sameExtAsSource = item.displayName.equals(finalName, ignoreCase = true)

            val existing = tree.findFile(finalName)
            if (existing != null) {
                val existingReal = InputAccess.realPath(app, existing.uri)
                val isSame = sameExtAsSource ||
                    existing.uri == item.uri ||
                    (existingReal != null && isSameAsSourceFile(item, sourceCachePath, File(existingReal)))
                if (isSame) {
                    finalName = "${rawName}_${effectiveKbps}kbps.${format.extension}"
                    tree.findFile(finalName)?.let { prev -> runCatching { prev.delete() } }
                } else {
                    val deleted = runCatching { existing.delete() }.getOrDefault(false)
                    if (!deleted && tree.findFile(finalName) != null) {
                        finalName = "${rawName}_${effectiveKbps}kbps.${format.extension}"
                        tree.findFile(finalName)?.let { prev -> runCatching { prev.delete() } }
                    }
                }
            }

            val outDoc = tree.findFile(finalName)
                ?: tree.createFile("application/octet-stream", finalName)
                ?: tree.createFile(format.mimeType, finalName)
                ?: return false

            if (outDoc.name != null && outDoc.name != finalName) {
                runCatching { outDoc.renameTo(finalName) }
            }

            val outUri = outDoc.uri
            val stream = runCatching { app.contentResolver.openOutputStream(outUri, "rwt") }.getOrNull()
                ?: runCatching { app.contentResolver.openOutputStream(outUri, "wt") }.getOrNull()
                ?: app.contentResolver.openOutputStream(outUri)
                ?: return false

            val copiedSaf = stream.use { out -> FastCopy.copyTo(tempOutput, out) }
            if (!copiedSaf) return false
            runCatching {
                app.contentResolver.openFileDescriptor(outUri, "rw")?.use { pfd ->
                    Os.ftruncate(pfd.fileDescriptor, expectedLen)
                }
            }
            triggerMediaScan(outUri, format.mimeType)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun resolveTreeFolderToFile(treeUri: Uri): File? {
        return try {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val parts = docId.split(":", limit = 2)
            if (parts.size == 2) {
                val base = if (parts[0].equals("primary", ignoreCase = true)) {
                    Environment.getExternalStorageDirectory().absolutePath
                } else {
                    "/storage/${parts[0]}"
                }
                val rel = parts[1].trim('/')
                val dir = if (rel.isEmpty()) File(base) else File(base, rel)
                if (dir.exists() && dir.isDirectory) dir else null
            } else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun normalizeStoragePath(path: String): String {
        val prefixes = listOf(
            "/storage/emulated/0/",
            "/mnt/user/0/emulated/0/",
            "/mnt/pass_through/0/emulated/0/",
            "/sdcard/"
        )
        for (p in prefixes) {
            if (path.startsWith(p)) return path.removePrefix(p)
        }
        return path
    }

    private fun isSameAsSourceFile(item: ConvertQueueItem, sourceCachePath: String, targetFile: File): Boolean {
        if (!targetFile.exists()) return false
        val srcReal = InputAccess.realPath(app, item.uri) ?: sourceCachePath
        if (normalizeStoragePath(srcReal).equals(normalizeStoragePath(targetFile.absolutePath), ignoreCase = true)) {
            return true
        }
        val c1 = runCatching { File(srcReal).canonicalPath }.getOrNull()
        val c2 = runCatching { targetFile.canonicalPath }.getOrNull()
        if (c1 != null && c2 != null && normalizeStoragePath(c1) == normalizeStoragePath(c2)) {
            return true
        }
        return false
    }

    private fun updateQueueItem(id: Long, transform: (ConvertQueueItem) -> ConvertQueueItem) {
        queue = queue.map { if (it.id == id) transform(it) else it }
    }

    private fun copyUriToCache(uri: Uri, fileName: String): String? =
        InputAccess.acquire(app, uri, File(app.cacheDir, "convert_work"), fileName, needChildRead = false)

    private fun extensionFromName(displayName: String): String {
        val dot = displayName.lastIndexOf('.')
        if (dot < 0 || dot == displayName.length - 1) return ""
        return displayName.substring(dot + 1).lowercase().filter { it.isLetterOrDigit() }
    }

    private fun triggerMediaScan(docUri: Uri, mimeType: String) {
        try {
            val docId = DocumentsContract.getDocumentId(docUri)
            val parts = docId.split(":", limit = 2)
            if (parts.size == 2 && parts[0].equals("primary", ignoreCase = true)) {
                val realPath = "${Environment.getExternalStorageDirectory().absolutePath}/${parts[1]}"
                if (File(realPath).exists()) {
                    android.media.MediaScannerConnection.scanFile(app, arrayOf(realPath), arrayOf(mimeType), null)
                }
            }
        } catch (_: Exception) { }
    }
}
