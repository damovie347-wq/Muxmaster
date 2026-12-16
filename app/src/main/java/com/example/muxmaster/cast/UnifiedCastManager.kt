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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Google Cast, DLNA (SSDP + SOAP) ve AirPlay protokollerini tek bir arayüz arkasında birleştiren
 * evrensel sıfır-transcode yayın yöneticisi.
 *
 * - Akıllı Yönlendirme: `http`/`https` bağlantıları (loopback hariç, özel header yoksa ve
 *   `routeThroughPhone == false` ise) doğrudan TV'ye yönlendirilir (`isDirectUrl = true`);
 *   yerel dosyalar, `127.0.0.1` loopback proxy'leri ve header gerektiren linkler
 *   [ZeroCopyCastServer] üzerinden sunulur (`isDirectUrl = false`).
 * - Pil & CPU Optimizasyonu: Direct URL modunda `CastForegroundService` / WakeLock başlatılmaz;
 *   Google Cast aktifken yalnızca oynatma sırasında hafif yerel konum okuması (1500ms),
 *   DLNA/AirPlay için 2000ms aralıklı yoklama yapılır.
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

    private val dlnaMutex = Mutex()
    private val dlnaDeviceMap = java.util.concurrent.ConcurrentHashMap<String, CastDevice>()
    private var discoveryJob: Job? = null
    private var pollingJob: Job? = null

    private var lastRequest: CastMediaRequest? = null
    private var lastMimeType: String = "video/mp4"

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
                durationMs: Long,
                audioTracks: List<CastTrackInfo>,
                activeAudioTrackId: Long?,
                subtitleTracks: List<CastTrackInfo>,
                activeSubtitleTrackId: Long?
            ) {
                if (_playbackState.value.activeDevice?.protocol == CastProtocol.GOOGLE_CAST) {
                    _playbackState.update { state ->
                        val mergedAudio = when {
                            audioTracks.size > 1 -> audioTracks
                            state.audioTracks.isEmpty() && audioTracks.isNotEmpty() -> audioTracks
                            else -> state.audioTracks
                        }
                        val mergedSubtitles = if (subtitleTracks.isEmpty()) {
                            state.subtitleTracks
                        } else {
                            val byId = LinkedHashMap<Long, CastTrackInfo>()
                            for (t in state.subtitleTracks) byId[t.id] = t
                            for (t in subtitleTracks) byId[t.id] = t
                            byId.values.toList()
                        }
                        state.copy(
                            isPlaying = isPlaying,
                            isBuffering = isBuffering,
                            positionMs = positionMs,
                            durationMs = if (durationMs > 0L) durationMs else state.durationMs,
                            audioTracks = mergedAudio,
                            activeAudioTrackId = activeAudioTrackId ?: state.activeAudioTrackId,
                            subtitleTracks = mergedSubtitles,
                            activeSubtitleTrackId = activeSubtitleTrackId ?: state.activeSubtitleTrackId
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

    /**
     * Google Cast, AirPlay ve streaming SSDP DLNA keşfini eşzamanlı başlatır.
     * Bulunan her DLNA cihazı beklemeden anında [devices] akışına eklenir.
     */
    fun discoverDevices() {
        discoveryJob?.cancel()
        _isDiscovering.value = true

        discoveryJob = scope.launch {
            dlnaMutex.withLock { dlnaDeviceMap.clear() }
            mergeDiscoveredDevices()

            runCatching { googleCastBridge.startDiscovery() }
            runCatching { airPlayDiscovery.startDiscovery() }

            runCatching {
                dlnaController.discoverDevicesStreaming(timeoutMs = 2500) { device ->
                    dlnaMutex.withLock {
                        dlnaDeviceMap[device.id] = device
                    }
                    withContext(Dispatchers.Main.immediate) {
                        mergeDiscoveredDevices()
                    }
                }
            }

            delay(1000)
            _isDiscovering.value = false
        }
    }

    /**
     * Devam eden cihaz keşfini durdurur.
     */
    fun stopDiscovery() {
        discoveryJob?.cancel()
        discoveryJob = null
        _isDiscovering.value = false
        googleCastBridge.stopDiscovery()
        airPlayDiscovery.stopDiscovery()
    }

    /**
     * Seçilen cihaza asenkron olarak medya yayını başlatır.
     */
    fun castMedia(device: CastDevice, request: CastMediaRequest) {
        scope.launch {
            castMediaInternal(device, request)
        }
    }

    /**
     * Seçilen cihaza medya yayını başlatır ve sonucu [Result] olarak döner.
     */
    suspend fun castMediaSuspend(device: CastDevice, request: CastMediaRequest): Result<Unit> {
        return castMediaInternal(device, request)
    }

    private suspend fun castMediaInternal(
        device: CastDevice,
        request: CastMediaRequest
    ): Result<Unit> {
        pollingJob?.cancel()
        lastRequest = request

        val scheme = request.mediaUri.scheme?.lowercase(Locale.US)
        val isHttp = scheme == "http" || scheme == "https"
        val hasSeparateAudio = !request.audioUrl.isNullOrBlank() && isHttp
        val fallbackMuxed = request.fallbackMuxedUrl?.takeIf { it.isNotBlank() }

        // VP9/AV1 veya Opus DASH akışında fMP4 remux başarısız olacaksa doğrudan muxed MP4 yedeğe geç
        if (hasSeparateAudio && fallbackMuxed != null &&
            ZeroCopyCastServer.isRemuxLikelyIncompatible(request.mediaUri.toString(), request.audioUrl)
        ) {
            return castMediaInternal(
                device = device,
                request = request.copy(
                    mediaUri = Uri.parse(fallbackMuxed),
                    audioUrl = null,
                    fallbackMuxedUrl = null,
                    mimeType = "video/mp4"
                )
            )
        }
        val isDirectUrl = isHttp &&
            !isLoopbackHost(request.mediaUri) &&
            !request.routeThroughPhone &&
            request.headers.isEmpty() &&
            !hasSeparateAudio

        val seededAudioId = request.initialAudioTracks.firstOrNull { it.isSelected }?.id
            ?: request.initialAudioTracks.firstOrNull()?.id
        val seededSubId = request.initialSubtitleTracks.firstOrNull { it.isSelected }?.id

        _playbackState.value = CastPlaybackState(
            connectionState = CastConnectionState.CONNECTING,
            activeDevice = device,
            mediaTitle = request.title,
            isBuffering = true,
            positionMs = request.startPositionMs,
            durationMs = request.durationMs,
            isDirectUrl = isDirectUrl,
            audioTracks = request.initialAudioTracks,
            activeAudioTrackId = seededAudioId,
            subtitleTracks = request.initialSubtitleTracks,
            activeSubtitleTrackId = seededSubId
        )

        val fallbackTriggered = AtomicBoolean(false)
        fun launchMuxedFallbackIfAvailable(): Boolean {
            if (fallbackMuxed == null || !fallbackTriggered.compareAndSet(false, true)) return false
            scope.launch {
                castMediaInternal(
                    device = device,
                    request = request.copy(
                        mediaUri = Uri.parse(fallbackMuxed),
                        audioUrl = null,
                        fallbackMuxedUrl = null,
                        mimeType = "video/mp4"
                    )
                )
            }
            return true
        }
        server.onRemuxFailed = if (hasSeparateAudio && fallbackMuxed != null) {
            { launchMuxedFallbackIfAvailable() }
        } else {
            null
        }

        val (streamUrl, subtitleUrl) = try {
            withContext(Dispatchers.IO) {
                if (isDirectUrl) {
                    server.clearMedia()
                    val subUrl = if (request.subtitleUri != null) {
                        server.start()
                        server.updateSubtitle(request.subtitleUri)
                    } else {
                        null
                    }
                    request.mediaUri.toString() to subUrl
                } else {
                    server.start()
                    server.registerMedia(request)
                }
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

        // Pil tasarrufu: Direct URL modunda telefon üzerinden akış geçmediği için ForegroundService/WakeLock başlatılmaz
        if (!isDirectUrl) {
            CastForegroundService.start(appContext, device.name, request.title)
        } else {
            CastForegroundService.stop(appContext)
        }

        val mimeType = when {
            hasSeparateAudio -> "video/mp4"
            !request.mimeType.isNullOrBlank() -> request.mimeType
            else -> guessMimeType(request.mediaUri)
        }
        lastMimeType = mimeType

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
                val setResult = dlnaController.setAVTransportURIResult(
                    device = device,
                    mediaUrl = streamUrl,
                    title = request.title,
                    mimeType = mimeType,
                    subtitleUrl = subtitleUrl
                )
                if (setResult.isFailure) {
                    setResult
                } else {
                    // Vestel PF9090 ve Smart TV'ler için SetAVTransportURI sonrası kısa bekleme
                    delay(200L)
                    val playResult = dlnaController.playResult(device)
                    if (playResult.isSuccess && request.startPositionMs > 1000L) {
                        delay(450L)
                        dlnaController.seek(device, request.startPositionMs)
                    }
                    playResult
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

        if (castResult.isFailure && hasSeparateAudio && fallbackMuxed != null &&
            fallbackTriggered.compareAndSet(false, true)
        ) {
            server.onRemuxFailed = null
            return castMediaInternal(
                device = device,
                request = request.copy(
                    mediaUri = Uri.parse(fallbackMuxed),
                    audioUrl = null,
                    fallbackMuxedUrl = null,
                    mimeType = "video/mp4"
                )
            )
        }

        return castResult.fold(
            onSuccess = {
                val hasSub = !subtitleUrl.isNullOrBlank()
                _playbackState.update {
                    it.copy(
                        connectionState = CastConnectionState.CONNECTED,
                        activeDevice = device,
                        mediaTitle = request.title,
                        isPlaying = true,
                        isBuffering = false,
                        streamUrl = streamUrl,
                        subtitleUrl = subtitleUrl,
                        errorMessage = null,
                        isDirectUrl = isDirectUrl,
                        transferRateBytesPerSec = 0L,
                        playbackRate = 1f,
                        isLooping = false,
                        hasSubtitle = hasSub,
                        subtitleLabel = if (hasSub) request.subtitleLabel else null
                    )
                }
                startPositionPolling(device)
                Result.success(Unit)
            },
            onFailure = { err ->
                server.onRemuxFailed = null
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

    /**
     * Oynatmayı başlatır veya devam ettirir.
     */
    fun play() {
        val device = _playbackState.value.activeDevice ?: return
        scope.launch {
            when (device.protocol) {
                CastProtocol.GOOGLE_CAST -> googleCastBridge.play()
                CastProtocol.DLNA -> dlnaController.play(device)
                CastProtocol.AIRPLAY -> airPlayDiscovery.setRate(device, _playbackState.value.playbackRate)
            }
            _playbackState.update { it.copy(isPlaying = true) }
        }
    }

    /**
     * Oynatmayı duraklatır.
     */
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

    /**
     * Belirtilen konuma (ms) atlar.
     */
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

    /**
     * Mevcut konumdan göreli olarak ileri/geri sarar (`+10_000L`, `-10_000L` gibi).
     */
    fun seekBy(deltaMs: Long) {
        val state = _playbackState.value
        val maxDur = if (state.durationMs > 0L) state.durationMs else Long.MAX_VALUE
        val target = (state.positionMs + deltaMs).coerceIn(0L, maxDur)
        seekTo(target)
    }

    /**
     * Oynatma hızını ayarlar (0.5x – 2.0x). Google Cast ve AirPlay'de anında uygulanır.
     */
    fun setPlaybackRate(rate: Float) {
        val clamped = rate.coerceIn(0.5f, 2.0f)
        val state = _playbackState.value
        val device = state.activeDevice ?: return
        _playbackState.update { it.copy(playbackRate = clamped) }
        scope.launch {
            when (device.protocol) {
                CastProtocol.GOOGLE_CAST -> googleCastBridge.setPlaybackRate(clamped)
                CastProtocol.AIRPLAY -> if (state.isPlaying) airPlayDiscovery.setRate(device, clamped)
                CastProtocol.DLNA -> Unit // Standart UPnP AVTransport ara hızları desteklemez
            }
        }
    }

    /**
     * Medya sonuna gelindiğinde başa sarma (döngü) modunu açıp kapatır.
     */
    fun toggleLoop() {
        _playbackState.update { it.copy(isLooping = !it.isLooping) }
    }

    /**
     * Aktif ses izini değiştirir. Google Cast alıcısı izi doğrudan tanıyorsa alıcıda değiştirir;
     * DLNA veya dahili çoklu sesli MKV/MP4 akışlarda seçilen ses iziyle canlı remux başlatır.
     */
    fun selectAudioTrack(trackId: Long) {
        val state = _playbackState.value
        val device = state.activeDevice ?: return

        _playbackState.update { s ->
            s.copy(
                activeAudioTrackId = trackId,
                audioTracks = s.audioTracks.map { it.copy(isSelected = it.id == trackId) }
            )
        }

        if (device.protocol == CastProtocol.GOOGLE_CAST && googleCastBridge.hasMediaTrack(trackId)) {
            googleCastBridge.setActiveAudioTrack(trackId)
            return
        }

        val req = lastRequest ?: return
        val audioIndex = state.audioTracks.indexOfFirst { it.id == trackId }
            .let { if (it >= 0) it else trackId.toInt().coerceAtLeast(0) }
        val resumePosMs = state.positionMs.coerceAtLeast(0L)

        scope.launch {
            _playbackState.update { it.copy(isBuffering = true) }
            val (remuxUrl, subUrl) = withContext(Dispatchers.IO) {
                server.start()
                server.registerAudioTrackRemux(req, audioIndex, resumePosMs)
            }
            lastMimeType = "video/mp4"
            CastForegroundService.start(appContext, device.name, state.mediaTitle)

            val result: Result<Unit> = when (device.protocol) {
                CastProtocol.GOOGLE_CAST -> {
                    googleCastBridge.castMedia(
                        device = device,
                        streamUrl = remuxUrl,
                        title = state.mediaTitle,
                        mimeType = "video/mp4",
                        subtitleUrl = subUrl ?: state.subtitleUrl,
                        subtitleLanguage = req.subtitleLanguage,
                        subtitleLabel = state.subtitleLabel ?: req.subtitleLabel,
                        startPositionMs = 0L
                    )
                }
                CastProtocol.DLNA -> {
                    val setRes = dlnaController.setAVTransportURIResult(
                        device = device,
                        mediaUrl = remuxUrl,
                        title = state.mediaTitle,
                        mimeType = "video/mp4",
                        subtitleUrl = subUrl ?: state.subtitleUrl
                    )
                    if (setRes.isFailure) {
                        setRes
                    } else {
                        delay(200L)
                        dlnaController.playResult(device)
                    }
                }
                CastProtocol.AIRPLAY -> {
                    airPlayDiscovery.playUrl(device, remuxUrl, 0.0)
                }
            }

            result.fold(
                onSuccess = {
                    _playbackState.update {
                        it.copy(
                            isBuffering = false,
                            isPlaying = true,
                            isDirectUrl = false,
                            streamUrl = remuxUrl
                        )
                    }
                },
                onFailure = { err ->
                    _playbackState.update {
                        it.copy(
                            isBuffering = false,
                            errorMessage = err.message ?: "Ses izi değiştirilemedi"
                        )
                    }
                }
            )
        }
    }

    /**
     * Aktif altyazı izini seçer veya kapatır (`trackId == null`).
     * Google Cast alıcı izlerini doğrudan değiştirir; dahili MKV/MP4 altyazılarını ise
     * FFmpegKit ile WebVTT'ye çıkarıp canlı olarak TV'ye gönderir.
     */
    fun selectSubtitleTrack(trackId: Long?) {
        val state = _playbackState.value
        val device = state.activeDevice ?: return

        if (trackId == null) {
            _playbackState.update { s ->
                s.copy(
                    activeSubtitleTrackId = null,
                    subtitleTracks = s.subtitleTracks.map { it.copy(isSelected = false) }
                )
            }
            removeSubtitle()
            return
        }

        val track = state.subtitleTracks.firstOrNull { it.id == trackId }
        _playbackState.update { s ->
            s.copy(
                activeSubtitleTrackId = trackId,
                subtitleTracks = s.subtitleTracks.map { it.copy(isSelected = it.id == trackId) }
            )
        }

        if (device.protocol == CastProtocol.GOOGLE_CAST && googleCastBridge.hasMediaTrack(trackId)) {
            googleCastBridge.setActiveSubtitleTrack(trackId)
            _playbackState.update {
                it.copy(
                    hasSubtitle = true,
                    subtitleLabel = track?.name ?: "Altyazı"
                )
            }
            return
        }

        val req = lastRequest ?: return
        val subIndex = state.subtitleTracks.indexOfFirst { it.id == trackId }
            .let { if (it >= 0) it else trackId.toInt().coerceAtLeast(0) }

        scope.launch {
            val vttFile = withContext(Dispatchers.IO) {
                server.extractSubtitleToVttFile(req.mediaUri, subIndex, req.headers)
            } ?: return@launch
            updateSubtitle(Uri.fromFile(vttFile), track?.name ?: "Altyazı #$trackId")
        }
    }

    /**
     * Cast devam ederken altyazıyı canlı olarak ekler veya günceller.
     */
    fun updateSubtitle(subtitleUri: Uri?, label: String? = null) {
        val state = _playbackState.value
        val device = state.activeDevice ?: return
        if (subtitleUri == null) {
            removeSubtitle()
            return
        }

        scope.launch {
            val newSubUrl = withContext(Dispatchers.IO) {
                server.updateSubtitle(subtitleUri)
            } ?: return@launch

            val finalLabel = label ?: lastRequest?.subtitleLabel ?: "Altyazı"
            val lang = lastRequest?.subtitleLanguage ?: "tr"
            val streamUrl = state.streamUrl ?: return@launch

            _playbackState.update {
                it.copy(
                    subtitleUrl = newSubUrl,
                    hasSubtitle = true,
                    subtitleLabel = finalLabel
                )
            }

            when (device.protocol) {
                CastProtocol.GOOGLE_CAST -> {
                    googleCastBridge.reloadMediaWithSubtitle(
                        streamUrl = streamUrl,
                        title = state.mediaTitle,
                        mimeType = lastMimeType,
                        subtitleUrl = newSubUrl,
                        subtitleLanguage = lang,
                        subtitleLabel = finalLabel,
                        currentPosMs = state.positionMs
                    )
                }
                CastProtocol.DLNA -> {
                    val setOk = dlnaController.setAVTransportURI(
                        device = device,
                        mediaUrl = streamUrl,
                        title = state.mediaTitle,
                        mimeType = lastMimeType,
                        subtitleUrl = newSubUrl
                    )
                    if (setOk) {
                        delay(200L)
                        if (dlnaController.play(device) && state.positionMs > 1000L) {
                            delay(450L)
                            dlnaController.seek(device, state.positionMs)
                        }
                    }
                }
                CastProtocol.AIRPLAY -> Unit
            }
        }
    }

    /**
     * Aktif Cast oturumundaki altyazıyı kaldırır / gizler.
     */
    fun removeSubtitle() {
        val state = _playbackState.value
        val device = state.activeDevice ?: return
        server.clearSubtitle()
        _playbackState.update {
            it.copy(
                subtitleUrl = null,
                hasSubtitle = false,
                subtitleLabel = null,
                activeSubtitleTrackId = null,
                subtitleTracks = it.subtitleTracks.map { t -> t.copy(isSelected = false) }
            )
        }
        if (device.protocol == CastProtocol.GOOGLE_CAST) {
            googleCastBridge.setSubtitleEnabled(false)
        }
    }

    /**
     * TV'ye görüntü giderken sesin telefonda da çalınması bayrağını günceller (UI/oynatıcı senkronu için).
     */
    fun setPlayAudioOnPhone(enabled: Boolean) {
        _playbackState.update { it.copy(playAudioOnPhone = enabled) }
    }

    /**
     * Telefon sesi ile TV görüntüsü arasındaki gecikme telafisini (ms) günceller.
     */
    fun setPhoneAudioDelayMs(delayMs: Long) {
        _playbackState.update { it.copy(phoneAudioDelayMs = delayMs) }
    }

    /**
     * Uzak cihazın ses seviyesini ayarlar (0.0 – 1.0).
     */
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

    /**
     * Aktif Cast oturumunu durdurur ve kaynakları temizler.
     */
    fun stop() {
        val device = _playbackState.value.activeDevice
        pollingJob?.cancel()
        pollingJob = null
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

    /**
     * Hata durumunu sıfırlar.
     */
    fun clearError() {
        _playbackState.update {
            if (it.connectionState == CastConnectionState.ERROR) {
                CastPlaybackState()
            } else {
                it.copy(errorMessage = null)
            }
        }
    }

    /**
     * Tüm keşif, yoklama, sunucu soketleri ve ForegroundService kilitlerini kalıcı olarak serbest bırakır.
     */
    fun release() {
        stopDiscovery()
        pollingJob?.cancel()
        pollingJob = null
        CastServiceBus.onStopRequested = null
        CastForegroundService.stop(appContext)
        server.stop()
        googleCastBridge.release()
        scope.cancel()
    }

    private fun cleanupPlaybackSession() {
        pollingJob?.cancel()
        pollingJob = null
        lastRequest = null
        server.onRemuxFailed = null
        CastForegroundService.stop(appContext)
        server.stop()
        _playbackState.value = CastPlaybackState()
    }

    private fun startPositionPolling(device: CastDevice) {
        pollingJob?.cancel()
        val intervalMs = if (device.protocol == CastProtocol.GOOGLE_CAST) 1500L else 2000L

        pollingJob = scope.launch {
            while (isActive && _playbackState.value.connectionState == CastConnectionState.CONNECTED) {
                delay(intervalMs)
                val current = _playbackState.value
                val rateBytes = if (!current.isDirectUrl) {
                    server.getAndResetTransferRateBytesPerSec()
                } else {
                    0L
                }

                when (device.protocol) {
                    CastProtocol.GOOGLE_CAST -> {
                        if (current.isPlaying) {
                            val posDur = googleCastBridge.getPositionAndDuration()
                            if (posDur != null) {
                                val nextDur = if (posDur.second > 0L) posDur.second else current.durationMs
                                _playbackState.update { s ->
                                    s.copy(
                                        isPlaying = googleCastBridge.isPlaying(),
                                        positionMs = posDur.first,
                                        durationMs = nextDur,
                                        transferRateBytesPerSec = rateBytes
                                    )
                                }
                                checkLoopRestart(posDur.first, nextDur)
                            } else if (!current.isDirectUrl) {
                                _playbackState.update { it.copy(transferRateBytesPerSec = rateBytes) }
                            }
                        } else if (!current.isDirectUrl && current.transferRateBytesPerSec != rateBytes) {
                            _playbackState.update { it.copy(transferRateBytesPerSec = rateBytes) }
                        }
                    }

                    CastProtocol.DLNA -> {
                        val posDur = dlnaController.getPositionInfo(device)
                        if (posDur != null) {
                            val nextDur = if (posDur.second > 0L) posDur.second else current.durationMs
                            _playbackState.update { s ->
                                s.copy(
                                    positionMs = posDur.first,
                                    durationMs = nextDur,
                                    transferRateBytesPerSec = rateBytes
                                )
                            }
                            checkLoopRestart(posDur.first, nextDur)
                        } else if (!current.isDirectUrl) {
                            _playbackState.update { it.copy(transferRateBytesPerSec = rateBytes) }
                        }
                    }

                    CastProtocol.AIRPLAY -> {
                        val posDur = airPlayDiscovery.getPlaybackInfo(device)
                        if (posDur != null) {
                            val nextDur = if (posDur.second > 0L) posDur.second else current.durationMs
                            _playbackState.update { s ->
                                s.copy(
                                    positionMs = posDur.first,
                                    durationMs = nextDur,
                                    transferRateBytesPerSec = rateBytes
                                )
                            }
                            checkLoopRestart(posDur.first, nextDur)
                        } else if (!current.isDirectUrl) {
                            _playbackState.update { it.copy(transferRateBytesPerSec = rateBytes) }
                        }
                    }
                }
            }
        }
    }

    private fun checkLoopRestart(positionMs: Long, durationMs: Long) {
        val state = _playbackState.value
        if (state.isLooping && state.isPlaying && durationMs > 5000L && positionMs >= durationMs - 1500L) {
            seekTo(0L)
            play()
        }
    }

    private fun mergeDiscoveredDevices() {
        val combined = LinkedHashMap<String, CastDevice>()
        for (d in googleCastBridge.devices.value) combined[d.id] = d
        for (d in dlnaDeviceMap.values) combined[d.id] = d
        for (d in airPlayDiscovery.devices.value) combined[d.id] = d
        _devices.value = combined.values.toList()
    }

    private fun isLoopbackHost(uri: Uri): Boolean {
        val host = uri.host?.lowercase(Locale.US) ?: return false
        return host == "127.0.0.1" ||
            host == "localhost" ||
            host == "::1" ||
            host == "[::1]" ||
            host.startsWith("127.")
    }

    private fun guessMimeType(uri: Uri): String {
        val s = uri.toString().lowercase(Locale.US)
        val pathOnly = s.substringBefore('?').substringBefore('#')
        return when {
            pathOnly.contains(".m3u8") ||
                s.contains("/hls/") ||
                s.contains("master.txt") ||
                s.contains("playlist.txt") ||
                s.contains("index.txt") ||
                s.contains("chunklist") -> "application/x-mpegURL"
            pathOnly.contains(".mkv") -> "video/x-matroska"
            pathOnly.contains(".webm") -> "video/webm"
            pathOnly.endsWith(".ts") -> "video/mp2t"
            pathOnly.contains(".mov") -> "video/quicktime"
            else -> "video/mp4"
        }
    }
}
