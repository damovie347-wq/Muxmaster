package com.example.muxmaster.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import com.example.muxmaster.R
import com.example.muxmaster.data.AppPreferences
import com.example.muxmaster.data.FastCopy
import com.example.muxmaster.data.InputAccess
import com.example.muxmaster.data.NativeTools
import com.example.muxmaster.data.PerfLab
import com.example.muxmaster.data.TrackProber
import com.example.muxmaster.model.AudioTrackItem
import com.example.muxmaster.model.SubtitleTrackItem
import com.example.muxmaster.model.TrackSource
import com.example.muxmaster.model.VideoFile
import com.example.muxmaster.service.MuxCancelBus
import com.example.muxmaster.service.MuxForegroundService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private sealed class TrackPlan {
    data class FromSource(val trackId: Int, val delayMs: Long) : TrackPlan()
    data class FromFile(val path: String, val delayMs: Long) : TrackPlan()
    data class Failed(val reason: String) : TrackPlan()
}

class MuxViewModel(private val app: Application) : AndroidViewModel(app) {

    private val prefs = AppPreferences(app)

    var videoFile by mutableStateOf<VideoFile?>(null)
        private set
    val audioTracks = mutableStateListOf<AudioTrackItem>()
    val subtitleTracks = mutableStateListOf<SubtitleTrackItem>()
    var outputFolderUri by mutableStateOf<Uri?>(null)
        private set
    var outputFileName by mutableStateOf("output_mux.mkv")
        private set
    var isLoading by mutableStateOf(false)
        private set
    var loadingMessage by mutableStateOf("")
        private set
    var muxProgress by mutableStateOf(0)
        private set
    var isMuxing by mutableStateOf(false)
        private set
    var resultMessage by mutableStateOf<String?>(null)
        private set
    var isSuccess by mutableStateOf(false)
        private set

    // ── Yerinde Ses Dönüştürme ("Sesi Dönüştür") durumları ────────────────────
    var isConvertingTrack by mutableStateOf(false)
        private set
    var convertingTrackId by mutableStateOf<Int?>(null)
        private set
    var convertingTrackProgress by mutableStateOf(0)
        private set
    var convertingTrackName by mutableStateOf("")
        private set
    private var convertTrackJob: Job? = null

    private fun setProgress(p: Int, statusText: String? = null) {
        muxProgress = p
        MuxForegroundService.update(app, p, statusText ?: app.getString(R.string.notif_muxing_progress))
    }

    val expandedAudioIds = mutableStateMapOf<Int, Boolean>()
    val expandedSubtitleIds = mutableStateMapOf<Int, Boolean>()

    var isExporting by mutableStateOf(false)
        private set
    var exportMessage by mutableStateOf<String?>(null)
        private set
    var exportIsSuccess by mutableStateOf(false)
        private set

    private var muxJob: Job? = null

    private fun workDir(): File = File(app.cacheDir, "mux_work").also { it.mkdirs() }

    init {
        prefs.defaultOutputFolder?.let { outputFolderUri = it }
    }

    fun cancelMux() { muxJob?.cancel() }
    fun cancelTrackConvert() { convertTrackJob?.cancel() }

    fun clearResult() { resultMessage = null; isSuccess = false }
    fun clearExportResult() { exportMessage = null }

    fun dismissAndReset() {
        resultMessage = null; isSuccess = false; muxProgress = 0
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                workDir().listFiles()
                    ?.filter { !it.name.startsWith("input_video") && !it.name.startsWith("converted_track_") }
                    ?.forEach { it.delete() }
            }
        }
    }

    fun clearVideo() {
        if (isMuxing || isConvertingTrack) return
        val old = videoFile?.cachePath
        videoFile = null; audioTracks.clear(); subtitleTracks.clear()
        expandedAudioIds.clear(); expandedSubtitleIds.clear()
        resultMessage = null; isSuccess = false; muxProgress = 0
        viewModelScope.launch(Dispatchers.IO) {
            if (old != null) runCatching { InputAccess.release(old) }
            runCatching { workDir().deleteRecursively() }
        }
    }

    override fun onCleared() {
        super.onCleared()
        val old = videoFile?.cachePath
        if (old != null) runCatching { InputAccess.release(old) }
        runCatching { workDir().deleteRecursively() }
    }

    // ── Klasör kuyruğu (Kırp ekranındaki "Klasör Seç" ile aynı mantık) ──────────
    var folderQueue by mutableStateOf<List<TrimQueueEntry>>(emptyList())
        private set
    var queueIndex by mutableStateOf(-1)
        private set
    var folderName by mutableStateOf("")
        private set

    val hasNextInQueue: Boolean get() = queueIndex >= 0 && queueIndex < folderQueue.size - 1
    val hasPrevInQueue: Boolean get() = queueIndex > 0 && folderQueue.isNotEmpty()

    fun clearFolderQueue() {
        folderQueue = emptyList(); queueIndex = -1; folderName = ""
    }

    fun onFolderSelected(treeUri: Uri) {
        if (isMuxing || isConvertingTrack) return
        try {
            app.contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) { }
        viewModelScope.launch {
            isLoading = true
            loadingMessage = "Klasör taranıyor..."
            // HIZ: klasör TEK cursor sorgusuyla listelenir (bkz. InputAccess.listMediaChildren).
            val items = withContext(Dispatchers.IO) {
                runCatching {
                    InputAccess.listMediaChildren(app, treeUri)
                        .filter { isVideoName(it.name, it.mimeType) }
                        .sortedBy { it.name.lowercase() }
                        .map { TrimQueueEntry(it.uri, it.name.ifBlank { "video.mkv" }) }
                }.getOrNull() ?: emptyList()
            }
            isLoading = false
            loadingMessage = ""
            if (items.isEmpty()) {
                resultMessage = "Klasörde video dosyası bulunamadı."
                isSuccess = false
                return@launch
            }
            folderQueue = items
            queueIndex = 0
            folderName = runCatching { DocumentFile.fromTreeUri(app, treeUri)?.name }.getOrNull()
                ?: (treeUri.lastPathSegment ?: "")
            onVideoSelected(items[0].uri, items[0].name, fromQueue = true)
        }
    }

    fun nextInQueue() {
        if (isMuxing || isConvertingTrack || isLoading || !hasNextInQueue) return
        queueIndex += 1
        val e = folderQueue[queueIndex]
        onVideoSelected(e.uri, e.name, fromQueue = true)
    }

    fun prevInQueue() {
        if (isMuxing || isConvertingTrack || isLoading || !hasPrevInQueue) return
        queueIndex -= 1
        val e = folderQueue[queueIndex]
        onVideoSelected(e.uri, e.name, fromQueue = true)
    }

    private fun isVideoName(name: String, mime: String): Boolean {
        if (mime.orEmpty().startsWith("video/")) return true
        return extensionFromName(name) in VIDEO_EXTS
    }

    fun onVideoSelected(uri: Uri, displayName: String, fromQueue: Boolean = false) {
        if (!fromQueue) { folderQueue = emptyList(); queueIndex = -1; folderName = "" }
        viewModelScope.launch {
            isLoading = true
            loadingMessage = app.getString(R.string.video_analyzing)
            audioTracks.clear(); subtitleTracks.clear()
            expandedAudioIds.clear(); expandedSubtitleIds.clear()
            resultMessage = null; isSuccess = false

            val old = videoFile?.cachePath
            withContext(Dispatchers.IO) {
                if (old != null) runCatching { InputAccess.release(old) }
                runCatching { workDir().listFiles()
                    ?.filter { !it.name.startsWith("input_video") }?.forEach { it.delete() } }
            }

            val videoExt = extensionFromName(displayName).ifBlank { "mkv" }

            val probeDeferred = async(Dispatchers.IO) { probeFromUri(uri) }
            val cacheDeferred = async(Dispatchers.IO) {
                copyUriToCache(uri, "input_video_${System.currentTimeMillis()}.$videoExt")
            }

            val cacheFile = cacheDeferred.await()
            if (cacheFile == null) {
                probeDeferred.cancel()
                resultMessage = app.getString(R.string.err_video_read_failed)
                isLoading = false
                return@launch
            }

            val sizeMb = withContext(Dispatchers.IO) { InputAccess.length(cacheFile).toFloat() / (1024 * 1024) }

            loadingMessage = "ffprobe..."
            val probeResult = probeDeferred.await()
                ?: withContext(Dispatchers.IO) { TrackProber.probe(cacheFile) }

            videoFile = VideoFile(
                uri = uri, displayName = displayName, cachePath = cacheFile,
                videoCodec = probeResult.videoCodec, resolution = probeResult.resolution,
                durationMs = probeResult.durationMs, fileSizeMb = sizeMb,
                videoStreamIndex = probeResult.videoStreamIndex
            )

            probeResult.audioStreams.forEachIndexed { i, audio ->
                audioTracks.add(AudioTrackItem(
                    id = i + 1, source = TrackSource.EXISTING,
                    existingStreamIndex = audio.streamIndex, existingCodec = audio.codec,
                    existingChannels = audio.channels, existingBitrate = audio.bitrate,
                    language = audio.language, title = audio.title, isDefault = (i == 0)
                ))
            }
            probeResult.subtitleStreams.forEachIndexed { i, sub ->
                subtitleTracks.add(SubtitleTrackItem(
                    id = i + 1, source = TrackSource.EXISTING,
                    existingStreamIndex = sub.streamIndex, existingCodec = sub.codec,
                    language = sub.language, title = sub.title,
                    isDefault = sub.isDefault, isForced = sub.isForced
                ))
            }

            outputFileName = displayName.substringBeforeLast('.', displayName) + "_mux.mkv"
            isLoading = false
            loadingMessage = ""
        }
    }

    fun addAudioFile(uri: Uri, displayName: String) {
        try { app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        catch (_: Exception) {}
        val nextId = (audioTracks.maxOfOrNull { it.id } ?: 0) + 1
        audioTracks.add(AudioTrackItem(id = nextId, source = TrackSource.NEW_FILE, fileUri = uri, fileDisplayName = displayName, language = "und"))
    }

    fun addSubtitleFile(uri: Uri, displayName: String) {
        try { app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        catch (_: Exception) {}
        val nextId = (subtitleTracks.maxOfOrNull { it.id } ?: 0) + 1
        subtitleTracks.add(SubtitleTrackItem(id = nextId, source = TrackSource.NEW_FILE, fileUri = uri, fileDisplayName = displayName, language = "und"))
    }

    fun updateAudio(updated: AudioTrackItem) {
        val idx = audioTracks.indexOfFirst { it.id == updated.id }; if (idx < 0) return
        if (updated.isDefault) for (j in audioTracks.indices) if (audioTracks[j].id != updated.id && audioTracks[j].isDefault) audioTracks[j] = audioTracks[j].copy(isDefault = false)
        audioTracks[idx] = updated
    }

    fun removeAudio(id: Int) {
        val old = audioTracks.firstOrNull { it.id == id }
        audioTracks.removeAll { it.id == id }
        expandedAudioIds.remove(id)
        if (old != null && old.fileCachePath.contains("converted_track_")) {
            viewModelScope.launch(Dispatchers.IO) { runCatching { File(old.fileCachePath).delete() } }
        }
    }

    fun moveAudioUp(id: Int) { val i = audioTracks.indexOfFirst { it.id == id }; if (i > 0) { val t = audioTracks[i]; audioTracks[i] = audioTracks[i-1]; audioTracks[i-1] = t } }
    fun moveAudioDown(id: Int) { val i = audioTracks.indexOfFirst { it.id == id }; if (i in 0 until audioTracks.size-1) { val t = audioTracks[i]; audioTracks[i] = audioTracks[i+1]; audioTracks[i+1] = t } }

    fun updateSubtitle(updated: SubtitleTrackItem) {
        val idx = subtitleTracks.indexOfFirst { it.id == updated.id }; if (idx < 0) return
        if (updated.isDefault) for (j in subtitleTracks.indices) if (subtitleTracks[j].id != updated.id && subtitleTracks[j].isDefault) subtitleTracks[j] = subtitleTracks[j].copy(isDefault = false)
        subtitleTracks[idx] = updated
    }
    fun removeSubtitle(id: Int) { subtitleTracks.removeAll { it.id == id }; expandedSubtitleIds.remove(id) }
    fun moveSubtitleUp(id: Int) { val i = subtitleTracks.indexOfFirst { it.id == id }; if (i > 0) { val t = subtitleTracks[i]; subtitleTracks[i] = subtitleTracks[i-1]; subtitleTracks[i-1] = t } }
    fun moveSubtitleDown(id: Int) { val i = subtitleTracks.indexOfFirst { it.id == id }; if (i in 0 until subtitleTracks.size-1) { val t = subtitleTracks[i]; subtitleTracks[i] = subtitleTracks[i+1]; subtitleTracks[i+1] = t } }

    // ── Toplu Seçim ("Tümünü Seç" / "Seçimi Kaldır") ve Toplu İşlemler ─────────
    val allAudioSelected: Boolean
        get() = audioTracks.isNotEmpty() && audioTracks.all { it.isEnabled }

    val selectedAudioCount: Int
        get() = audioTracks.count { it.isEnabled }

    val allSubtitlesSelected: Boolean
        get() = subtitleTracks.isNotEmpty() && subtitleTracks.all { it.isEnabled }

    val selectedSubtitleCount: Int
        get() = subtitleTracks.count { it.isEnabled }

    fun toggleSelectAllAudio() {
        val target = !allAudioSelected
        for (i in audioTracks.indices) {
            if (audioTracks[i].isEnabled != target) {
                audioTracks[i] = audioTracks[i].copy(isEnabled = target)
            }
        }
    }

    fun toggleSelectAllSubtitles() {
        val target = !allSubtitlesSelected
        for (i in subtitleTracks.indices) {
            if (subtitleTracks[i].isEnabled != target) {
                subtitleTracks[i] = subtitleTracks[i].copy(isEnabled = target)
            }
        }
    }

    fun toggleAudioEnabled(id: Int) {
        val idx = audioTracks.indexOfFirst { it.id == id }
        if (idx >= 0) {
            val cur = audioTracks[idx]
            audioTracks[idx] = cur.copy(isEnabled = !cur.isEnabled)
        }
    }

    fun toggleSubtitleEnabled(id: Int) {
        val idx = subtitleTracks.indexOfFirst { it.id == id }
        if (idx >= 0) {
            val cur = subtitleTracks[idx]
            subtitleTracks[idx] = cur.copy(isEnabled = !cur.isEnabled)
        }
    }

    fun exportSelectedSubtitleTracks() {
        val folder = outputFolderUri
        if (folder == null) {
            exportMessage = app.getString(R.string.export_no_output_folder)
            exportIsSuccess = false
            return
        }
        if (isExporting || isMuxing || isConvertingTrack) return
        val selected = subtitleTracks.filter { it.isEnabled }
        if (selected.isEmpty()) {
            exportMessage = app.getString(R.string.export_none_selected)
            exportIsSuccess = false
            return
        }
        if (selected.size == 1) {
            exportSubtitleTrack(selected.first())
            return
        }

        viewModelScope.launch {
            isExporting = true
            exportMessage = null
            MuxForegroundService.start(app)
            try {
                val exportedCount = withContext(Dispatchers.IO) {
                    var okCount = 0
                    val video = videoFile
                    val existingTracks = selected.filter { it.source == TrackSource.EXISTING }
                    val newTracks = selected.filter { it.source == TrackSource.NEW_FILE }

                    // MKV kapsayıcısında seçilen tüm mevcut altyazıları TEK GEÇİŞTE (single pass) çıkar
                    if (video != null && existingTracks.isNotEmpty() && isMatroskaContainer(video.cachePath) && NativeTools.ensureInstalled(app)) {
                        val tempSpecs = existingTracks.map { track ->
                            val codec = track.existingCodec.lowercase()
                            val ext = when (codec) {
                                "subrip", "srt" -> "srt"
                                "ass" -> "ass"
                                "ssa" -> "ssa"
                                "mov_text" -> "srt"
                                else -> "mks"
                            }
                            val mime = when (ext) {
                                "srt" -> "application/x-subrip"
                                "ass", "ssa" -> "text/x-ssa"
                                else -> "application/x-matroska"
                            }
                            val rawTitle = track.title.ifBlank { "subtitle_${track.existingStreamIndex}" }
                            val langSuffix = track.language.takeIf { it.isNotBlank() && it != "und" }?.let { "_$it" } ?: ""
                            val baseName = sanitizeFileName("${rawTitle}${langSuffix}_#${track.existingStreamIndex}")
                            val tmp = File(workDir(), "batch_sub_${track.id}_${System.currentTimeMillis()}.$ext")
                            Triple(track, tmp, Pair("$baseName.$ext", mime))
                        }
                        val args = mutableListOf(video.cachePath, "tracks")
                        tempSpecs.forEach { (track, tmp, _) ->
                            args.add("${track.existingStreamIndex}:${tmp.absolutePath}")
                        }
                        val res = NativeTools.run(app, NativeTools.mkvextractPath(app), args)
                        if (res.exitCode == 0 || res.exitCode == 1) {
                            tempSpecs.forEach { (_, tmp, nameAndMime) ->
                                if (tmp.exists() && tmp.length() > 0L) {
                                    if (copyFileToTree(tmp, folder, nameAndMime.first, nameAndMime.second) != null) {
                                        okCount++
                                    }
                                }
                                runCatching { tmp.delete() }
                            }
                        } else {
                            tempSpecs.forEach { (_, tmp, _) -> runCatching { tmp.delete() } }
                        }
                    } else if (video != null && existingTracks.isNotEmpty()) {
                        for (track in existingTracks) {
                            val codec = track.existingCodec.lowercase()
                            val ext = when (codec) {
                                "subrip", "srt" -> "srt"
                                "ass" -> "ass"
                                "ssa" -> "ssa"
                                "mov_text" -> "srt"
                                else -> "mks"
                            }
                            val mime = when (ext) {
                                "srt" -> "application/x-subrip"
                                "ass", "ssa" -> "text/x-ssa"
                                else -> "application/x-matroska"
                            }
                            val rawTitle = track.title.ifBlank { "subtitle_${track.existingStreamIndex}" }
                            val langSuffix = track.language.takeIf { it.isNotBlank() && it != "und" }?.let { "_$it" } ?: ""
                            val baseName = sanitizeFileName("${rawTitle}${langSuffix}_#${track.existingStreamIndex}")
                            val tmp = File(workDir(), "batch_sub_${track.id}_${System.currentTimeMillis()}.$ext")
                            if (extractExistingTrack(video.cachePath, track.existingStreamIndex, tmp)) {
                                if (copyFileToTree(tmp, folder, "$baseName.$ext", mime) != null) okCount++
                            }
                            runCatching { tmp.delete() }
                        }
                    }

                    for (track in newTracks) {
                        val uri = track.fileUri ?: continue
                        val baseName = sanitizeFileName(track.fileDisplayName.substringBeforeLast('.', track.fileDisplayName))
                        val ext = extensionFromName(track.fileDisplayName).ifBlank { "srt" }
                        if (copyUriToTree(uri, folder, "$baseName.$ext") != null) okCount++
                    }
                    okCount
                }
                exportIsSuccess = exportedCount > 0
                exportMessage = if (exportedCount > 0) {
                    app.getString(R.string.export_batch_success, exportedCount, selected.size)
                } else {
                    app.getString(R.string.export_failed)
                }
            } finally {
                isExporting = false
                MuxForegroundService.stop(app, exportMessage, exportIsSuccess)
            }
        }
    }

    fun exportSelectedAudioTracks() {
        val folder = outputFolderUri
        if (folder == null) {
            exportMessage = app.getString(R.string.export_no_output_folder)
            exportIsSuccess = false
            return
        }
        if (isExporting || isMuxing || isConvertingTrack) return
        val selected = audioTracks.filter { it.isEnabled }
        if (selected.isEmpty()) {
            exportMessage = app.getString(R.string.export_none_selected)
            exportIsSuccess = false
            return
        }
        if (selected.size == 1) {
            exportAudioTrack(selected.first())
            return
        }

        viewModelScope.launch {
            isExporting = true
            exportMessage = null
            MuxForegroundService.start(app)
            try {
                val exportedCount = withContext(Dispatchers.IO) {
                    var okCount = 0
                    val video = videoFile
                    for (track in selected) {
                        val rawTitle = track.title.ifBlank {
                            if (track.source == TrackSource.EXISTING) "audio_${track.existingStreamIndex}"
                            else track.fileDisplayName.substringBeforeLast('.', track.fileDisplayName)
                        }
                        val langSuffix = track.language.takeIf { it.isNotBlank() && it != "und" }?.let { "_$it" } ?: ""
                        val baseName = sanitizeFileName("${rawTitle}${langSuffix}_#${track.id}")
                        if (track.source == TrackSource.EXISTING && video != null) {
                            val (ext, mime) = audioExportContainerFor(track.existingCodec)
                            val tmp = File(workDir(), "batch_audio_${track.id}_${System.currentTimeMillis()}.$ext")
                            if (extractExistingTrack(video.cachePath, track.existingStreamIndex, tmp)) {
                                if (copyFileToTree(tmp, folder, "$baseName.$ext", mime) != null) okCount++
                            }
                            runCatching { tmp.delete() }
                        } else if (track.fileCachePath.isNotBlank() && File(track.fileCachePath).exists()) {
                            val srcFile = File(track.fileCachePath)
                            val ext = srcFile.extension.ifBlank { extensionFromName(track.fileDisplayName).ifBlank { "m4a" } }
                            val mime = when (ext.lowercase()) {
                                "opus" -> "audio/opus"
                                "m4a" -> "audio/mp4"
                                "mp3" -> "audio/mpeg"
                                else -> "application/octet-stream"
                            }
                            if (copyFileToTree(srcFile, folder, "$baseName.$ext", mime) != null) okCount++
                        } else if (track.fileUri != null) {
                            val ext = extensionFromName(track.fileDisplayName).ifBlank { "bin" }
                            if (copyUriToTree(track.fileUri, folder, "$baseName.$ext") != null) okCount++
                        }
                    }
                    okCount
                }
                exportIsSuccess = exportedCount > 0
                exportMessage = if (exportedCount > 0) {
                    app.getString(R.string.export_batch_success, exportedCount, selected.size)
                } else {
                    app.getString(R.string.export_failed)
                }
            } finally {
                isExporting = false
                MuxForegroundService.stop(app, exportMessage, exportIsSuccess)
            }
        }
    }

    fun setOutputFolder(uri: Uri) {
        outputFolderUri = uri
        try { app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        catch (_: Exception) {}
        prefs.defaultOutputFolder = uri
    }
    fun updateOutputFileName(name: String) { outputFileName = name }

    /**
     * Mux ekranındaki bir ses parçasının üzerine basılı tutulduğunda açılan "Sesi Dönüştür"
     * özelliği: sesi dışarı aktarmaya gerek kalmadan doğrudan uygulama içinde seçilen
     * kodek (Opus, xHE-AAC, HE-AAC, HE-AAC v2, MP3) ve bitrate / hedef boyuta dönüştürür
     * ve listedeki mevcut ses parçasını dönüştürülmüş yeni ses parçasıyla yerinde değiştirir.
     * Kullanıcı "Gizle (Arka Plana At)" butonuna bassa bile işlem kendi kendine devam eder.
     */
    fun convertAudioTrackInPlace(
        track: AudioTrackItem,
        format: OutputFormat,
        targetMode: TargetMode,
        bitrateKbps: Int,
        targetSizeBytes: Long?,
        channelMode: ChannelMode,
        onComplete: () -> Unit = {}
    ) {
        val video = videoFile ?: return
        if (isMuxing || isConvertingTrack || isExporting) return

        val trackDisplayTitle = track.title.ifBlank {
            if (track.source == TrackSource.EXISTING) {
                app.getString(R.string.audio_track_fallback_title, track.existingStreamIndex)
            } else {
                track.fileDisplayName
            }
        }

        convertTrackJob = viewModelScope.launch {
            MuxForegroundService.start(app)
            MuxCancelBus.onCancelRequested = { cancelTrackConvert() }
            var acquiredTempSource: String? = null
            try {
                isConvertingTrack = true
                convertingTrackId = track.id
                convertingTrackProgress = 0
                convertingTrackName = "$trackDisplayTitle → ${format.label}"
                exportMessage = null

                val wd = workDir()
                val inputPath: String
                val streamSelector: String
                val sourceCh: Int

                if (track.source == TrackSource.EXISTING) {
                    inputPath = video.cachePath
                    streamSelector = "0:${track.existingStreamIndex}"
                    sourceCh = track.existingChannels.coerceAtLeast(1)
                } else {
                    streamSelector = "0:a:0"
                    sourceCh = track.existingChannels.takeIf { it > 0 } ?: 2
                    inputPath = if (track.fileCachePath.isNotBlank() && File(track.fileCachePath).exists()) {
                        track.fileCachePath
                    } else {
                        val uri = track.fileUri ?: run {
                            exportMessage = app.getString(R.string.err_audio_file_missing, track.fileDisplayName)
                            return@launch
                        }
                        val ext = extensionFromName(track.fileDisplayName).ifBlank { "bin" }
                        val cp = withContext(Dispatchers.IO) {
                            InputAccess.acquire(app, uri, wd, "inplace_src_${track.id}_${System.currentTimeMillis()}.$ext", needChildRead = false)
                        }
                        if (cp == null) {
                            exportMessage = app.getString(R.string.err_audio_read_failed, track.fileDisplayName)
                            return@launch
                        }
                        acquiredTempSource = cp
                        cp
                    }
                }

                val durationMs = if (video.durationMs > 0L) {
                    video.durationMs
                } else {
                    withContext(Dispatchers.IO) { TrackProber.probeAudioDurationMsFallback(inputPath) }
                }

                val targetBps = if (targetMode == TargetMode.FILE_SIZE && targetSizeBytes != null) {
                    AudioConversionEngine.calculateBpsForFileSize(durationMs, targetSizeBytes, format)
                } else {
                    bitrateKbps.coerceIn(6, 512) * 1000
                }

                val outFile = File(wd, "converted_track_${track.id}_${System.currentTimeMillis()}.${format.extension}")
                outFile.delete()

                val progressCb: (Int) -> Unit = { pct ->
                    val clamped = pct.coerceIn(0, 99)
                    convertingTrackProgress = clamped
                    MuxForegroundService.update(
                        app,
                        clamped,
                        app.getString(R.string.notif_converting_progress, trackDisplayTitle, clamped)
                    )
                }

                val outcome = AudioConversionEngine.convertAudioStream(
                    app = app,
                    scope = viewModelScope,
                    inputPath = inputPath,
                    streamSelector = streamSelector,
                    sourceChannels = sourceCh,
                    durationMs = durationMs,
                    format = format,
                    targetMode = targetMode,
                    targetBps = targetBps,
                    targetBytes = targetSizeBytes,
                    channelMode = channelMode,
                    tempOutput = outFile,
                    onProgress = progressCb
                )

                if (outcome.ok && outFile.exists() && outFile.length() > 0L) {
                    convertingTrackProgress = 100
                    val idx = audioTracks.indexOfFirst { it.id == track.id }
                    if (idx >= 0) {
                        val oldTrack = audioTracks[idx]
                        if (oldTrack.fileCachePath.isNotBlank() &&
                            oldTrack.fileCachePath != outFile.absolutePath &&
                            oldTrack.fileCachePath.contains("converted_track_")
                        ) {
                            withContext(Dispatchers.IO) { runCatching { File(oldTrack.fileCachePath).delete() } }
                        }
                        val sizeMb = outFile.length() / (1024f * 1024f)
                        val sizeLabel = if (sizeMb < 1.0f) {
                            "${(sizeMb * 1024f).roundToInt()} KB"
                        } else {
                            String.format(Locale.US, "%.2f MB", sizeMb)
                        }
                        val cleanBase = sanitizeFileName(
                            track.title.ifBlank {
                                if (track.source == TrackSource.EXISTING) {
                                    app.getString(R.string.audio_track_fallback_title, track.existingStreamIndex)
                                } else {
                                    track.fileDisplayName.substringBeforeLast('.', track.fileDisplayName)
                                }
                            }
                        )
                        val updated = oldTrack.copy(
                            source = TrackSource.NEW_FILE,
                            fileUri = null,
                            fileCachePath = outFile.absolutePath,
                            fileDisplayName = "$cleanBase.${format.extension}",
                            existingCodec = format.label,
                            existingChannels = outcome.outputChannels,
                            existingBitrate = "${outcome.effectiveKbps} kbps · $sizeLabel"
                        )
                        audioTracks[idx] = updated
                    }
                    exportIsSuccess = true
                    exportMessage = app.getString(
                        R.string.track_convert_success,
                        format.label,
                        outcome.effectiveKbps
                    )
                    onComplete()
                } else {
                    runCatching { outFile.delete() }
                    exportIsSuccess = false
                    exportMessage = app.getString(R.string.track_convert_failed)
                }
            } catch (c: CancellationException) {
                exportIsSuccess = false
                exportMessage = app.getString(R.string.result_cancelled)
                throw c
            } finally {
                if (acquiredTempSource != null) {
                    withContext(Dispatchers.IO) { runCatching { InputAccess.release(acquiredTempSource) } }
                }
                isConvertingTrack = false
                convertingTrackId = null
                convertingTrackName = ""
                MuxCancelBus.onCancelRequested = null
                MuxForegroundService.stop(app, exportMessage, exportIsSuccess)
            }
        }
    }

    fun exportAudioTrack(track: AudioTrackItem) {
        val folder = outputFolderUri
        if (folder == null) { exportMessage = app.getString(R.string.export_no_output_folder); exportIsSuccess = false; return }
        if (isExporting || isMuxing || isConvertingTrack) return

        viewModelScope.launch {
            isExporting = true; exportMessage = null
            val displayName = withContext(Dispatchers.IO) {
                runCatching {
                    val baseName = sanitizeFileName(
                        track.title.ifBlank {
                            if (track.source == TrackSource.EXISTING) "audio_${track.existingStreamIndex}"
                            else track.fileDisplayName.substringBeforeLast('.', track.fileDisplayName)
                        }
                    )
                    if (track.source == TrackSource.EXISTING) {
                        val video = videoFile ?: return@runCatching null
                        val (ext, mime) = audioExportContainerFor(track.existingCodec)
                        val tmp = File(workDir(), "export_audio_${track.id}_${System.currentTimeMillis()}.$ext")
                        val good = extractExistingTrack(video.cachePath, track.existingStreamIndex, tmp)
                        val result = if (good) copyFileToTree(tmp, folder, "$baseName.$ext", mime) else null
                        runCatching { tmp.delete() }
                        result
                    } else if (track.fileCachePath.isNotBlank() && File(track.fileCachePath).exists()) {
                        val srcFile = File(track.fileCachePath)
                        val ext = srcFile.extension.ifBlank { extensionFromName(track.fileDisplayName).ifBlank { "m4a" } }
                        val mime = when (ext.lowercase()) {
                            "opus" -> "audio/opus"
                            "m4a" -> "audio/mp4"
                            "mp3" -> "audio/mpeg"
                            else -> "application/octet-stream"
                        }
                        copyFileToTree(srcFile, folder, "$baseName.$ext", mime)
                    } else {
                        val uri = track.fileUri ?: return@runCatching null
                        val ext = extensionFromName(track.fileDisplayName).ifBlank { "bin" }
                        copyUriToTree(uri, folder, "$baseName.$ext")
                    }
                }.getOrNull()
            }
            exportIsSuccess = displayName != null
            exportMessage = if (displayName != null) app.getString(R.string.export_success, displayName)
                             else app.getString(R.string.export_failed)
            isExporting = false
        }
    }

    fun exportSubtitleTrack(track: SubtitleTrackItem) {
        val folder = outputFolderUri
        if (folder == null) { exportMessage = app.getString(R.string.export_no_output_folder); exportIsSuccess = false; return }
        if (isExporting || isMuxing || isConvertingTrack) return

        viewModelScope.launch {
            isExporting = true; exportMessage = null
            val displayName = withContext(Dispatchers.IO) {
                runCatching {
                    val baseName = sanitizeFileName(
                        track.title.ifBlank {
                            if (track.source == TrackSource.EXISTING) "subtitle_${track.existingStreamIndex}"
                            else track.fileDisplayName.substringBeforeLast('.', track.fileDisplayName)
                        }
                    )
                    if (track.source == TrackSource.EXISTING) {
                        val video = videoFile ?: return@runCatching null
                        val codec = track.existingCodec.lowercase()
                        val ext = when (codec) {
                            "subrip", "srt" -> "srt"
                            "ass" -> "ass"
                            "ssa" -> "ssa"
                            "mov_text" -> "srt"
                            else -> "mks"
                        }
                        val mime = when (ext) {
                            "srt" -> "application/x-subrip"
                            "ass", "ssa" -> "text/x-ssa"
                            else -> "application/x-matroska"
                        }
                        val tmp = File(workDir(), "export_sub_${track.id}_${System.currentTimeMillis()}.$ext")
                        val good = extractExistingTrack(video.cachePath, track.existingStreamIndex, tmp)
                        val result = if (good) copyFileToTree(tmp, folder, "$baseName.$ext", mime) else null
                        runCatching { tmp.delete() }
                        result
                    } else {
                        val uri = track.fileUri ?: return@runCatching null
                        val ext = extensionFromName(track.fileDisplayName).ifBlank { "srt" }
                        copyUriToTree(uri, folder, "$baseName.$ext")
                    }
                }.getOrNull()
            }
            exportIsSuccess = displayName != null
            exportMessage = if (displayName != null) app.getString(R.string.export_success, displayName)
                             else app.getString(R.string.export_failed)
            isExporting = false
        }
    }

    private fun isMatroskaContainer(path: String): Boolean =
        File(path).extension.lowercase() in setOf("mkv", "mka", "mks", "webm")

    private suspend fun extractExistingTrack(sourcePath: String, streamIndex: Int, outFile: File): Boolean {
        return if (isMatroskaContainer(sourcePath)) {
            if (!NativeTools.ensureInstalled(app)) return false
            val res = NativeTools.run(app, NativeTools.mkvextractPath(app), listOf(sourcePath, "tracks", "$streamIndex:${outFile.absolutePath}"))
            (res.exitCode == 0 || res.exitCode == 1) && outFile.exists() && outFile.length() > 0L
        } else {
            try {
                val args = arrayOf("-y", "-i", sourcePath, "-map", "0:$streamIndex", "-c", "copy", outFile.absolutePath)
                val session = FFmpegKit.executeWithArguments(args)
                ReturnCode.isSuccess(session.returnCode) && outFile.exists() && outFile.length() > 0L
            } catch (_: Exception) { false }
        }
    }

    private fun copyFileToTree(src: File, folder: Uri, fileName: String, mime: String): String? {
        return try {
            val outDoc = DocumentFile.fromTreeUri(app, folder)?.createFile(mime, fileName)
            if (outDoc == null) return null
            val outUri = outDoc.uri
            val stream = app.contentResolver.openOutputStream(outUri)
            if (stream == null) return null
            if (!stream.use { o -> FastCopy.copyTo(src, o) }) return null
            outDoc.name ?: fileName
        } catch (_: Exception) { null }
    }

    private fun audioExportContainerFor(codec: String): Pair<String, String> = when (codec.lowercase()) {
        "aac" -> "m4a" to "audio/mp4"
        "mp3" -> "mp3" to "audio/mpeg"
        "ac3" -> "ac3" to "audio/ac3"
        "eac3" -> "eac3" to "audio/eac3"
        "dts" -> "dts" to "audio/vnd.dts"
        "opus" -> "opus" to "audio/ogg"
        "vorbis" -> "ogg" to "audio/ogg"
        "flac" -> "flac" to "audio/flac"
        "pcm_s16le", "pcm_s16be", "pcm_s24le", "pcm_s24be", "pcm_s32le", "pcm_u8" -> "wav" to "audio/wav"
        else -> "mka" to "audio/x-matroska"
    }

    private fun copyUriToTree(src: Uri, folder: Uri, fileName: String): String? {
        return try {
            val mime = app.contentResolver.getType(src) ?: "application/octet-stream"
            val outDoc = DocumentFile.fromTreeUri(app, folder)?.createFile(mime, fileName)
            if (outDoc == null) return null
            val outUri = outDoc.uri
            val input = app.contentResolver.openInputStream(src)
            if (input == null) return null
            val output = app.contentResolver.openOutputStream(outUri)
            if (output == null) { input.close(); return null }
            if (!input.use { i -> output.use { o -> FastCopy.copyStream(i, o) } }) return null
            outDoc.name ?: fileName
        } catch (_: Exception) { null }
    }

    private fun sanitizeFileName(name: String): String =
        name.trim().ifBlank { "track" }.map { c -> if (c in "\\/:*?\"<>|") '_' else c }.joinToString("")

    fun startMux() {
        val video = videoFile
        val outFolder = outputFolderUri
        if (video == null) { resultMessage = app.getString(R.string.err_no_video); isSuccess = false; return }
        if (outFolder == null) { resultMessage = app.getString(R.string.err_no_output_folder); isSuccess = false; return }
        if (isMuxing || isConvertingTrack) return

        muxJob = viewModelScope.launch {
            MuxForegroundService.start(app)
            MuxCancelBus.onCancelRequested = { cancelMux() }
            val startedAt = PerfLab.start()
            val inputBytes = runCatching { File(video.cachePath).length() }.getOrDefault(0L)
            var copyMs = 0L
            var copyGain: PerfLab.CopyGain? = null
            val runTempFiles = java.util.Collections.synchronizedList(mutableListOf<File>())
            var tempOutputRef: File? = null
            try {
                isMuxing = true; resultMessage = null; isSuccess = false
                setProgress(0)

                if (!withContext(Dispatchers.IO) { NativeTools.ensureInstalled(app) }) {
                    resultMessage = app.getString(R.string.err_native_tools_missing)
                    return@launch
                }

                val wd = workDir()
                val enabledAudio = audioTracks.filter { it.isEnabled }
                val enabledSubs  = subtitleTracks.filter { it.isEnabled }

                // HARİCİ DOSYALAR PARALEL HAZIRLANIR.
                // Eskiden ses/altyazı dosyaları tek tek (sırayla) önbelleğe kopyalanıyordu;
                // 3-4 dosyalık bir mux'ta bu, muxlama başlamadan saniyeler kaybettiriyordu.
                // Dosyalar birbirinden bağımsız olduğu için eşzamanlı kopyalama güvenlidir
                // ve toplam bekleme süresi en yavaş dosyanın süresine iner.
                // Ses ve altyazı dosyalarının ikisi de aynı anda eşzamanlı önbelleğe alınır.
                val audioCopies = enabledAudio.map { track ->
                    val uri = track.fileUri
                    val alreadyCached = track.fileCachePath.isNotBlank() && File(track.fileCachePath).exists()
                    if (track.source == TrackSource.NEW_FILE && !alreadyCached && uri != null) {
                        val ext = extensionFromName(track.fileDisplayName)
                        async(Dispatchers.IO) { copyUriToCache(uri, "new_audio_${track.id}.$ext") }
                    } else null
                }
                val subCopies = enabledSubs.map { track ->
                    val uri = track.fileUri
                    if (track.source == TrackSource.NEW_FILE && uri != null) {
                        val ext = extensionFromName(track.fileDisplayName)
                        async(Dispatchers.IO) { copyUriToCache(uri, "new_sub_${track.id}.$ext") }
                    } else null
                }

                val preparedAudio = mutableListOf<AudioTrackItem>()
                audioCopies.forEachIndexed { i, deferred ->
                    val track = enabledAudio[i]
                    if (deferred == null) {
                        preparedAudio.add(track)
                    } else {
                        val cp = deferred.await()
                        if (cp == null) {
                            resultMessage = app.getString(R.string.err_audio_read_failed, track.fileDisplayName)
                            return@launch
                        }
                        runTempFiles.add(File(cp))
                        preparedAudio.add(track.copy(fileCachePath = cp))
                    }
                    setProgress((2 + (i + 1) * 6 / enabledAudio.size.coerceAtLeast(1)).coerceAtMost(8))
                }

                val preparedSubs = mutableListOf<SubtitleTrackItem>()
                subCopies.forEachIndexed { i, deferred ->
                    val track = enabledSubs[i]
                    if (deferred == null) {
                        preparedSubs.add(track)
                    } else {
                        val cp = deferred.await()
                        if (cp == null) {
                            resultMessage = app.getString(R.string.err_sub_read_failed, track.fileDisplayName)
                            return@launch
                        }
                        runTempFiles.add(File(cp))
                        preparedSubs.add(track.copy(fileCachePath = cp))
                    }
                    setProgress((8 + (i + 1) * 2 / enabledSubs.size.coerceAtLeast(1)).coerceAtMost(10))
                }

                setProgress(10)

                val audioPlans = coroutineScope {
                    preparedAudio.map { track ->
                        async(Dispatchers.IO) { resolveAudioPlan(track, wd, runTempFiles) }
                    }.awaitAll()
                }
                val failedAudio = audioPlans.firstOrNull { it is TrackPlan.Failed } as? TrackPlan.Failed
                if (failedAudio != null) { resultMessage = failedAudio.reason; return@launch }

                val subPlans = mutableListOf<TrackPlan>()
                for (track in preparedSubs) {
                    val plan = resolveSubtitlePlan(track)
                    if (plan is TrackPlan.Failed) { resultMessage = plan.reason; return@launch }
                    subPlans.add(plan)
                }

                setProgress(15)
                val rawName = outputFileName.trim().ifBlank { "output_mux.mkv" }
                val finalName = if (rawName.endsWith(".mkv", true)) rawName else "$rawName.mkv"
                val directDir = withContext(Dispatchers.IO) { InputAccess.realTreeDir(app, outFolder) }
                val tempOutput = if (directDir != null) {
                    File(directDir, ".muxtmp_${System.currentTimeMillis()}.mkv").also { it.delete() }
                } else {
                    File(wd, "temp_output_${System.currentTimeMillis()}.mkv").also { it.delete() }
                }
                tempOutputRef = tempOutput
                runTempFiles.add(tempOutput)

                val args = buildMkvmergeArgs(video, preparedAudio, audioPlans, preparedSubs, subPlans, tempOutput.absolutePath)

                var lastMuxPct = -1
                var lastMuxReportMs = 0L
                val progressCb: (Int) -> Unit = { p ->
                    val mapped = (15 + (p * 70 / 100)).coerceIn(15, 85)
                    val now = SystemClock.elapsedRealtime()
                    if (mapped != lastMuxPct && (now - lastMuxReportMs >= 500L || mapped >= 85)) {
                        lastMuxPct = mapped
                        lastMuxReportMs = now
                        viewModelScope.launch { setProgress(mapped) }
                    }
                }
                var execResult = NativeTools.run(app, NativeTools.mkvmergePath(app), args, progressCb)
                // GÜVENLİK AĞI: çok eski bir mkvmerge "--disable-track-statistics-tags"
                // seçeneğini tanımazsa komut bayraksız bir kez daha denenir. Muxlama
                // hiçbir koşulda yalnızca bu yüzden başarısız olmaz.
                if (execResult.exitCode != 0 && execResult.exitCode != 1 &&
                    execResult.output.contains("unknown", ignoreCase = true)
                ) {
                    runCatching { tempOutput.delete() }
                    setProgress(15)
                    execResult = NativeTools.run(
                        app,
                        NativeTools.mkvmergePath(app),
                        args.filterNot { it == "--disable-track-statistics-tags" || it == "--flush-on-close" },
                        progressCb
                    )
                }
                setProgress(85)

                if (execResult.exitCode != 0 && execResult.exitCode != 1) {
                    val detail = execResult.output.trim().takeLast(300)
                    resultMessage = app.getString(R.string.err_mkvmerge_code, execResult.exitCode) +
                        if (detail.isNotBlank()) "\n$detail" else ""
                    return@launch
                }
                if (!tempOutput.exists() || tempOutput.length() == 0L) {
                    val detail = execResult.output.trim().takeLast(500)
                    resultMessage = app.getString(R.string.err_output_zero_bytes) +
                        " (exit=${execResult.exitCode})" +
                        if (detail.isNotBlank()) "\n$detail" else ""
                    return@launch
                }

                setProgress(88, app.getString(R.string.notif_saving_output))
                val finalBytes = tempOutput.length()

                val copyOk = withContext(Dispatchers.IO) {
                    if (directDir != null && tempOutput.parentFile == directDir) {
                        val destFile = InputAccess.createUniqueDestFile(directDir, finalName)
                        if (tempOutput.renameTo(destFile)) {
                            android.media.MediaScannerConnection.scanFile(
                                app, arrayOf(destFile.absolutePath), arrayOf("video/x-matroska"), null
                            )
                            return@withContext true
                        }
                    }
                    try {
                        val outDoc = DocumentFile.fromTreeUri(app, outFolder)?.createFile("video/x-matroska", finalName)
                        val outUri = outDoc?.uri ?: return@withContext false
                        val stream = app.contentResolver.openOutputStream(outUri) ?: return@withContext false
                        val copied = stream.use { o -> FastCopy.copyTo(tempOutput, o) }
                        if (!copied) return@withContext false
                        triggerMediaScan(outUri)
                        true
                    } catch (_: Exception) { false }
                }

                setProgress(100)

                if (copyOk) {
                    val totalSec = PerfLab.elapsedMs(startedAt) / 1000.0
                    resultMessage = app.getString(R.string.result_mux_success, finalBytes / (1024f * 1024f)) +
                        String.format(java.util.Locale.getDefault(), " (%.1f sn)", totalSec)
                    isSuccess = true
                } else {
                    resultMessage = app.getString(R.string.err_save_to_folder_failed)
                    isSuccess = false
                }
            } catch (c: CancellationException) {
                resultMessage = app.getString(R.string.result_mux_cancelled)
                isSuccess = false
                throw c
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    runTempFiles.forEach { f ->
                        runCatching { InputAccess.release(f.path) }
                        if (f.name.startsWith(".muxtmp_")) runCatching { f.delete() }
                    }
                    tempOutputRef?.let { if (it.exists()) runCatching { it.delete() } }
                    runCatching {
                        workDir().listFiles()
                            ?.filter { !it.name.startsWith("input_video") && !it.name.startsWith("converted_track_") }
                            ?.forEach { it.delete() }
                    }
                }
                isMuxing = false
                MuxCancelBus.onCancelRequested = null
                MuxForegroundService.stop(app, resultMessage, isSuccess)
            }
        }
    }

    private suspend fun resolveAudioPlan(track: AudioTrackItem, wd: File, runTempFiles: MutableList<File>): TrackPlan {
        val needsGain = abs(track.gainDb) > 0.05f
        return if (track.source == TrackSource.EXISTING) {
            if (!needsGain) {
                TrackPlan.FromSource(track.existingStreamIndex, track.delayMs)
            } else {
                val video = videoFile ?: return TrackPlan.Failed(app.getString(R.string.err_no_video))
                val processed = withContext(Dispatchers.IO) {
                    applyGainFilter(video.cachePath, "0:${track.existingStreamIndex}", track.existingCodec, track.gainDb, wd)
                } ?: return TrackPlan.Failed(app.getString(R.string.err_audio_extract_failed, track.existingStreamIndex))
                runTempFiles.add(processed)
                TrackPlan.FromFile(processed.absolutePath, track.delayMs)
            }
        } else {
            if (track.fileCachePath.isBlank()) return TrackPlan.Failed(app.getString(R.string.err_audio_file_missing, track.fileDisplayName))
            if (!needsGain) {
                TrackPlan.FromFile(track.fileCachePath, track.delayMs)
            } else {
                val codec = withContext(Dispatchers.IO) { TrackProber.probe(track.fileCachePath) }.audioStreams.firstOrNull()?.codec ?: ""
                val processed = withContext(Dispatchers.IO) {
                    applyGainFilter(track.fileCachePath, "0:a:0", codec, track.gainDb, wd)
                } ?: return TrackPlan.Failed(app.getString(R.string.err_audio_read_failed, track.fileDisplayName))
                runTempFiles.add(processed)
                TrackPlan.FromFile(processed.absolutePath, track.delayMs)
            }
        }
    }

    private fun resolveSubtitlePlan(track: SubtitleTrackItem): TrackPlan {
        return if (track.source == TrackSource.EXISTING) {
            TrackPlan.FromSource(track.existingStreamIndex, track.delayMs)
        } else if (track.fileCachePath.isBlank()) {
            TrackPlan.Failed(app.getString(R.string.err_sub_file_missing, track.fileDisplayName))
        } else {
            TrackPlan.FromFile(track.fileCachePath, track.delayMs)
        }
    }

    private fun buildMkvmergeArgs(
        video: VideoFile,
        audioTracks: List<AudioTrackItem>, audioPlans: List<TrackPlan>,
        subTracks: List<SubtitleTrackItem>, subPlans: List<TrackPlan>,
        outputPath: String
    ): List<String> {
        // HIZ NOTU: "--disable-track-statistics-tags" mux sonunda yapılan ek istatistik
        // yazımını atlar (çıktı aynı şekilde oynar). Kalan iş tamamen stream copy'dir,
        // yeniden kodlama yoktur; hız disk okuma/yazma hızıyla sınırlıdır.
        val args = mutableListOf("--gui-mode", "--disable-track-statistics-tags", "--flush-on-close", "-o", outputPath)

        val sourceAudioIds = mutableListOf<Int>()
        val sourceSubIds = mutableListOf<Int>()
        audioTracks.forEachIndexed { i, _ -> (audioPlans[i] as? TrackPlan.FromSource)?.let { sourceAudioIds.add(it.trackId) } }
        subTracks.forEachIndexed { i, _ -> (subPlans[i] as? TrackPlan.FromSource)?.let { sourceSubIds.add(it.trackId) } }

        val sourceOptions = mutableListOf<String>()
        audioTracks.forEachIndexed { i, t ->
            val plan = audioPlans[i]
            if (plan is TrackPlan.FromSource) {
                val id = plan.trackId
                sourceOptions += listOf("--language", "$id:${t.language.ifBlank { "und" }}")
                if (t.title.isNotBlank()) sourceOptions += listOf("--track-name", "$id:${t.title}")
                sourceOptions += listOf("--default-track", "$id:${if (t.isDefault) "yes" else "no"}")
                sourceOptions += listOf("--sync", "$id:${plan.delayMs}")
            }
        }
        subTracks.forEachIndexed { i, t ->
            val plan = subPlans[i]
            if (plan is TrackPlan.FromSource) {
                val id = plan.trackId
                sourceOptions += listOf("--language", "$id:${t.language.ifBlank { "und" }}")
                if (t.title.isNotBlank()) sourceOptions += listOf("--track-name", "$id:${t.title}")
                sourceOptions += listOf("--default-track", "$id:${if (t.isDefault) "yes" else "no"}")
                sourceOptions += listOf("--forced-track", "$id:${if (t.isForced) "yes" else "no"}")
                sourceOptions += listOf("--hearing-impaired-flag", "$id:${if (t.isHearingImpaired) "yes" else "no"}")
                sourceOptions += listOf("--sync", "$id:${plan.delayMs}")
            }
        }
        sourceOptions += listOf("-d", video.videoStreamIndex.coerceAtLeast(0).toString())
        sourceOptions += if (sourceAudioIds.isEmpty()) listOf("-A") else listOf("-a", sourceAudioIds.joinToString(","))
        sourceOptions += if (sourceSubIds.isEmpty()) listOf("-S") else listOf("-s", sourceSubIds.joinToString(","))
        sourceOptions += video.cachePath

        args += sourceOptions

        var fileIndex = 1
        val trackOrder = mutableListOf("0:${video.videoStreamIndex.coerceAtLeast(0)}")

        audioTracks.forEachIndexed { i, t ->
            when (val plan = audioPlans[i]) {
                is TrackPlan.FromSource -> trackOrder += "0:${plan.trackId}"
                is TrackPlan.FromFile -> {
                    args += listOf("--language", "0:${t.language.ifBlank { "und" }}")
                    if (t.title.isNotBlank()) args += listOf("--track-name", "0:${t.title}")
                    args += listOf("--default-track", "0:${if (t.isDefault) "yes" else "no"}")
                    args += listOf("--sync", "0:${plan.delayMs}")
                    args += plan.path
                    trackOrder += "$fileIndex:0"
                    fileIndex++
                }
                is TrackPlan.Failed -> {}
            }
        }
        subTracks.forEachIndexed { i, t ->
            when (val plan = subPlans[i]) {
                is TrackPlan.FromSource -> trackOrder += "0:${plan.trackId}"
                is TrackPlan.FromFile -> {
                    args += listOf("--language", "0:${t.language.ifBlank { "und" }}")
                    if (t.title.isNotBlank()) args += listOf("--track-name", "0:${t.title}")
                    args += listOf("--default-track", "0:${if (t.isDefault) "yes" else "no"}")
                    args += listOf("--forced-track", "0:${if (t.isForced) "yes" else "no"}")
                    args += listOf("--hearing-impaired-flag", "0:${if (t.isHearingImpaired) "yes" else "no"}")
                    args += listOf("--sync", "0:${plan.delayMs}")
                    args += plan.path
                    trackOrder += "$fileIndex:0"
                    fileIndex++
                }
                is TrackPlan.Failed -> {}
            }
        }

        args += listOf("--track-order", trackOrder.joinToString(","))
        return args
    }

    private val availableEncoders: Set<String> by lazy { detectAvailableEncoders() }

    private fun detectAvailableEncoders(): Set<String> {
        return try {
            val session = FFmpegKit.executeWithArguments(arrayOf("-hide_banner", "-encoders"))
            val text = session.output ?: return emptySet()
            text.lineSequence()
                .mapNotNull { line -> ENCODER_REGEX.find(line)?.groupValues?.get(1) }
                .toSet()
        } catch (_: Exception) { emptySet() }
    }

    private fun gainEncoderFor(sourceCodec: String): Pair<String, String> {
        val preferred = when (sourceCodec.lowercase()) {
            "opus" -> "libopus" to "160k"
            "vorbis" -> "libvorbis" to "160k"
            "mp3" -> "libmp3lame" to "192k"
            "ac3" -> "ac3" to "192k"
            "eac3" -> "ac3" to "192k"
            "flac", "pcm_s16le", "pcm_s16be", "pcm_s24le", "pcm_s24be", "pcm_s32le", "pcm_u8" -> "flac" to ""
            else -> "aac" to "192k"
        }
        val (encoder, _) = preferred
        return if (encoder == "aac" || encoder in availableEncoders) preferred else "aac" to "192k"
    }

    private fun gainContainerExtFor(encoder: String): String = when (encoder) {
        "libopus" -> "opus"
        "libvorbis" -> "ogg"
        "libmp3lame" -> "mp3"
        "ac3" -> "ac3"
        "eac3" -> "eac3"
        "flac" -> "flac"
        else -> "m4a"
    }

    private fun applyGainFilter(inputPath: String, mapSelector: String, codecHint: String, gainDb: Float, wd: File): File? {
        return try {
            val (encoder, bitrate) = gainEncoderFor(codecHint)
            val ext = gainContainerExtFor(encoder)
            val out = File(wd, "gain_${System.nanoTime()}_${(1000..9999).random()}.$ext")
            val gainStr = "%.1f".format(Locale.US, gainDb)
            val filter = "volume=${gainStr}dB,acompressor=threshold=-6dB:ratio=4:attack=5:release=80:makeup=1,alimiter=limit=0.999:attack=1:release=50:level=0"
            val args = mutableListOf("-y", "-i", inputPath, "-map", mapSelector, "-vn", "-filter:a", filter, "-c:a", encoder, "-threads", "2")
            if (bitrate.isNotBlank()) args += listOf("-b:a", bitrate)
            args += out.absolutePath
            val s = FFmpegKit.executeWithArguments(args.toTypedArray())
            if (ReturnCode.isSuccess(s.returnCode) && out.exists() && out.length() > 0L) {
                out
            } else {
                runCatching { out.delete() }
                null
            }
        } catch (_: Exception) { null }
    }

    private fun copyUriToCache(uri: Uri, fileName: String): String? =
        InputAccess.acquire(app, uri, workDir(), fileName, needChildRead = true)

    private suspend fun probeFromUri(uri: Uri): TrackProber.ProbeResult? = withContext(Dispatchers.IO) {
        var pfd: android.os.ParcelFileDescriptor? = null
        try {
            pfd = app.contentResolver.openFileDescriptor(uri, "r") ?: return@withContext null
            val result = TrackProber.probe("/proc/self/fd/${pfd.fd}")
            if (result.videoCodec != "Unknown") result else null
        } catch (_: Exception) {
            null
        } finally {
            try { pfd?.close() } catch (_: Exception) { }
        }
    }

    private fun extensionFromName(n: String): String { val d = n.lastIndexOf('.'); return if (d<0||d==n.length-1) "" else n.substring(d+1).lowercase().filter { it.isLetterOrDigit() } }

    private fun triggerMediaScan(docUri: Uri) {
        try {
            val docId = android.provider.DocumentsContract.getDocumentId(docUri)
            val parts = docId.split(":", limit = 2)
            if (parts.size == 2 && parts[0].equals("primary", ignoreCase = true)) {
                val realPath = "${android.os.Environment.getExternalStorageDirectory().absolutePath}/${parts[1]}"
                if (File(realPath).exists()) {
                    android.media.MediaScannerConnection.scanFile(app, arrayOf(realPath), arrayOf("video/x-matroska"), null)
                }
            }
        } catch (_: Exception) { }
    }

    companion object {
        private val ENCODER_REGEX = Regex("^\\s*[VASDT.]{6}\\s+(\\S+)")
        private val VIDEO_EXTS = setOf(
            "mkv", "mp4", "m4v", "mov", "avi", "webm", "ts", "m2ts", "mts", "flv",
            "wmv", "3gp", "mpg", "mpeg", "vob", "ogv", "divx", "asf", "rmvb"
        )
    }
}
