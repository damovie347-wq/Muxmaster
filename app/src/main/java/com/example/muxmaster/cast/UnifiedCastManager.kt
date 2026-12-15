package com.example.muxmaster.cast

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Google Cast, DLNA (SSDP + SOAP) ve AirPlay protokollerini tek bir arayüz arkasında birleştiren
 * evrensel sıfır-transcode yayın yöneticisi.
 */
class UnifiedCastManager(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val server = ZeroCopyCastServer(appContext)
    private val dlnaController = DlnaController(appContext)
    private val airPlayDiscovery = AirPlayDiscovery(appContext)
    private val googleCastBridge = GoogleCastBridge(appContext)

    private val _devices = MutableStateFlow<List<CastDevice>>(emptyList())
    val devices: StateFlow<List<CastDevice>> = _devices.asStateFlow()

    private val _isDiscovering = MutableStateFlow(false)
    val isDiscovering: StateFlow<Boolean> = _isDiscovering.asStateFlow()

    private val _playbackState = MutableStateFlow(CastPlaybackState())
    val playbackState: StateFlow<CastPlaybackState> = _playbackState.asStateFlow()

    private var dlnaDevices: List<CastDevice> = emptyList()
    private var discoveryJob: Job? = null
    private var pollingJob: Job? = null

    init {
        CastServiceBus.onStopRequested = { stop() }

        googleCastBridge.setPlaybackCallbacks(object : GoogleCastBridge.PlaybackCallbacks {
            override fun onSessionEnded() {
                if (_playbackState.value.activeDevice?.protocol == CastProtocol.GOOGLE_CAST) {
                    cleanupPlaybackSession()
                }
            }

            override fun onStatusUpdated(
                isPlaying: Boolean,
                isBuffering: Boolean,
                positionMs: Long,
                durationMs: Long
            ) {
                if (_playbackState.value.activeDevice?.protocol == CastProtocol.GOOGLE_CAST) {
                    _playbackState.update { state ->
                        state.copy(
                            isPlaying = isPlaying,
                            isBuffering = isBuffering,
                            positionMs = positionMs,
                            durationMs = if (durationMs > 0L) durationMs else state.durationMs
                        )
                    }
                }
            }

            override fun onError(message: String) {
                _playbackState.update {
                    it.copy(
                        connectionState = CastConnectionState.ERROR,
                        errorMessage = message
                    )
                }
            }
        })

        scope.launch {
            googleCastBridge.devices.collect { mergeDiscoveredDevices() }
        }
        scope.launch {
            airPlayDiscovery.devices.collect { mergeDiscoveredDevices() }
        }
    }

    fun discoverDevices() {
        discoveryJob?.cancel()
        _isDiscovering.value = true

        discoveryJob = scope.launch {
            runCatching { googleCastBridge.startDiscovery() }
            runCatching { airPlayDiscovery.startDiscovery() }

            val foundDlna = runCatching { dlnaController.discoverDevices(timeoutMs = 3500) }
                .getOrDefault(emptyList())
            dlnaDevices = foundDlna
            mergeDiscoveredDevices()

            delay(1500)
            _isDiscovering.value = false
        }
    }

    fun stopDiscovery() {
        discoveryJob?.cancel()
        _isDiscovering.value = false
        googleCastBridge.stopDiscovery()
        airPlayDiscovery.stopDiscovery()
    }

    fun castMedia(device: CastDevice, request: CastMediaRequest) {
        scope.launch {
            castMediaInternal(device, request)
        }
    }

    suspend fun castMediaSuspend(device: CastDevice, request: CastMediaRequest): Result<Unit> {
        return castMediaInternal(device, request)
    }

    private suspend fun castMediaInternal(
        device: CastDevice,
        request: CastMediaRequest
    ): Result<Unit> {
        pollingJob?.cancel()
        _playbackState.value = CastPlaybackState(
            connectionState = CastConnectionState.CONNECTING,
            activeDevice = device,
            mediaTitle = request.title,
            isBuffering = true,
            positionMs = request.startPositionMs,
            durationMs = request.durationMs
        )

        val (streamUrl, subtitleUrl) = try {
            withContext(Dispatchers.IO) {
                server.start()
                server.registerMedia(request)
            }
        } catch (e: Exception) {
            val msg = "Yerel yayın sunucusu başlatılamadı: ${e.message ?: "Bilinmeyen hata"}"
            _playbackState.update {
                it.copy(
                    connectionState = CastConnectionState.ERROR,
                    isBuffering = false,
                    errorMessage = msg
                )
            }
            return Result.failure(e)
        }

        CastForegroundService.start(appContext, device.name, request.title)

        val mimeType = request.mimeType ?: guessMimeType(request.mediaUri)
        val castResult: Result<Unit> = when (device.protocol) {
            CastProtocol.GOOGLE_CAST -> {
                googleCastBridge.castMedia(
                    device = device,
                    streamUrl = streamUrl,
                    title = request.title,
                    mimeType = mimeType,
                    subtitleUrl = subtitleUrl,
                    subtitleLanguage = request.subtitleLanguage,
                    subtitleLabel = request.subtitleLabel,
                    startPositionMs = request.startPositionMs
                )
            }

            CastProtocol.DLNA -> {
                val setOk = dlnaController.setAVTransportURI(
                    device = device,
                    mediaUrl = streamUrl,
                    title = request.title,
                    mimeType = mimeType,
                    subtitleUrl = subtitleUrl
                )
                if (!setOk) {
                    Result.failure(IllegalStateException("DLNA SetAVTransportURI başarısız oldu"))
                } else {
                    val playOk = dlnaController.play(device)
                    if (playOk && request.startPositionMs > 1000L) {
                        delay(450)
                        dlnaController.seek(device, request.startPositionMs)
                    }
                    if (playOk) Result.success(Unit)
                    else Result.failure(IllegalStateException("DLNA Play komutu başarısız oldu"))
                }
            }

            CastProtocol.AIRPLAY -> {
                val startFraction = if (request.durationMs > 0L) {
                    (request.startPositionMs.toDouble() / request.durationMs.toDouble()).coerceIn(0.0, 1.0)
                } else {
                    0.0
                }
                airPlayDiscovery.playUrl(device, streamUrl, startFraction)
            }
        }

        return castResult.fold(
            onSuccess = {
                _playbackState.update {
                    it.copy(
                        connectionState = CastConnectionState.CONNECTED,
                        activeDevice = device,
                        mediaTitle = request.title,
                        isPlaying = true,
                        isBuffering = false,
                        streamUrl = streamUrl,
                        subtitleUrl = subtitleUrl,
                        errorMessage = null
                    )
                }
                startPositionPolling(device)
                Result.success(Unit)
            },
            onFailure = { err ->
                CastForegroundService.stop(appContext)
                server.clearMedia()
                _playbackState.update {
                    it.copy(
                        connectionState = CastConnectionState.ERROR,
                        isPlaying = false,
                        isBuffering = false,
                        errorMessage = err.message ?: "Yayın başlatılamadı"
                    )
                }
                Result.failure(err)
            }
        )
    }

    fun play() {
        val device = _playbackState.value.activeDevice ?: return
        scope.launch {
            when (device.protocol) {
                CastProtocol.GOOGLE_CAST -> googleCastBridge.play()
                CastProtocol.DLNA -> dlnaController.play(device)
                CastProtocol.AIRPLAY -> airPlayDiscovery.setRate(device, 1.0f)
            }
            _playbackState.update { it.copy(isPlaying = true) }
        }
    }

    fun pause() {
        val device = _playbackState.value.activeDevice ?: return
        scope.launch {
            when (device.protocol) {
                CastProtocol.GOOGLE_CAST -> googleCastBridge.pause()
                CastProtocol.DLNA -> dlnaController.pause(device)
                CastProtocol.AIRPLAY -> airPlayDiscovery.setRate(device, 0.0f)
            }
            _playbackState.update { it.copy(isPlaying = false) }
        }
    }

    fun seekTo(positionMs: Long) {
        val device = _playbackState.value.activeDevice ?: return
        val clamped = positionMs.coerceAtLeast(0L)
        _playbackState.update { it.copy(positionMs = clamped) }
        scope.launch {
            when (device.protocol) {
                CastProtocol.GOOGLE_CAST -> googleCastBridge.seekTo(clamped)
                CastProtocol.DLNA -> dlnaController.seek(device, clamped)
                CastProtocol.AIRPLAY -> airPlayDiscovery.seek(device, clamped / 1000.0)
            }
        }
    }

    fun setVolume(volume: Float) {
        val device = _playbackState.value.activeDevice ?: return
        val clamped = volume.coerceIn(0f, 1f)
        _playbackState.update { it.copy(volume = clamped, isMuted = clamped <= 0.001f) }
        scope.launch {
            when (device.protocol) {
                CastProtocol.GOOGLE_CAST -> googleCastBridge.setVolume(clamped)
                CastProtocol.DLNA -> dlnaController.setVolume(device, clamped)
                CastProtocol.AIRPLAY -> airPlayDiscovery.setVolume(device, clamped)
            }
        }
    }

    fun stop() {
        val device = _playbackState.value.activeDevice
        scope.launch {
            if (device != null) {
                runCatching {
                    when (device.protocol) {
                        CastProtocol.GOOGLE_CAST -> googleCastBridge.stop()
                        CastProtocol.DLNA -> dlnaController.stop(device)
                        CastProtocol.AIRPLAY -> airPlayDiscovery.stop(device)
                    }
                }
            }
            cleanupPlaybackSession()
        }
    }

    fun clearError() {
        _playbackState.update {
            if (it.connectionState == CastConnectionState.ERROR) {
                CastPlaybackState()
            } else {
                it.copy(errorMessage = null)
            }
        }
    }

    fun release() {
        stopDiscovery()
        pollingJob?.cancel()
        CastServiceBus.onStopRequested = null
        CastForegroundService.stop(appContext)
        server.stop()
        googleCastBridge.release()
        scope.cancel()
    }

    private fun cleanupPlaybackSession() {
        pollingJob?.cancel()
        pollingJob = null
        CastForegroundService.stop(appContext)
        server.clearMedia()
        _playbackState.value = CastPlaybackState()
    }

    private fun startPositionPolling(device: CastDevice) {
        pollingJob?.cancel()
        pollingJob = scope.launch {
            while (isActive && _playbackState.value.connectionState == CastConnectionState.CONNECTED) {
                delay(1000L)
                when (device.protocol) {
                    CastProtocol.GOOGLE_CAST -> {
                        val posDur = googleCastBridge.getPositionAndDuration()
                        if (posDur != null) {
                            _playbackState.update { s ->
                                s.copy(
                                    isPlaying = googleCastBridge.isPlaying(),
                                    positionMs = posDur.first,
                                    durationMs = if (posDur.second > 0L) posDur.second else s.durationMs
                                )
                            }
                        }
                    }

                    CastProtocol.DLNA -> {
                        val posDur = dlnaController.getPositionInfo(device)
                        if (posDur != null) {
                            _playbackState.update { s ->
                                s.copy(
                                    positionMs = posDur.first,
                                    durationMs = if (posDur.second > 0L) posDur.second else s.durationMs
                                )
                            }
                        }
                    }

                    CastProtocol.AIRPLAY -> {
                        val posDur = airPlayDiscovery.getPlaybackInfo(device)
                        if (posDur != null) {
                            _playbackState.update { s ->
                                s.copy(
                                    positionMs = posDur.first,
                                    durationMs = if (posDur.second > 0L) posDur.second else s.durationMs
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun mergeDiscoveredDevices() {
        val combined = LinkedHashMap<String, CastDevice>()
        for (d in googleCastBridge.devices.value) combined[d.id] = d
        for (d in dlnaDevices) combined[d.id] = d
        for (d in airPlayDiscovery.devices.value) combined[d.id] = d
        _devices.value = combined.values.toList()
    }

    private fun guessMimeType(uri: Uri): String {
        val s = uri.toString().lowercase(Locale.US)
        return when {
            s.contains(".mkv") -> "video/x-matroska"
            s.contains(".webm") -> "video/webm"
            s.contains(".m3u8") -> "application/x-mpegURL"
            s.contains(".ts") -> "video/mp2t"
            s.contains(".mov") -> "video/quicktime"
            else -> "video/mp4"
        }
    }
}
