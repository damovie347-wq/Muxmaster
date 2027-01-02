package com.example.muxmaster.cast

import android.content.Context
import android.net.Uri
import com.example.muxmaster.data.YouTubeResolver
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
import java.util.concurrent.atomic.AtomicLong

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
    private var activeAudioRemuxIndex: Int? = null
    private var isRemoteRemuxActive: Boolean = false
    private var remuxBasePositionMs: Long = 0L
    private var preservedTotalDurationMs: Long = 0L
    private val castGeneration = AtomicLong(0L)
    @Volatile
    private var activeFallbackHandler: (() -> Boolean)? = null

    init {
        CastDiagLogger.init(appContext)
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
                        val isRemuxNow = activeAudioRemuxIndex != null || isRemoteRemuxActive
                        if (!isRemuxNow && durationMs > preservedTotalDurationMs) {
                            preservedTotalDurationMs = durationMs
                        }
                        val effectivePos = if (isRemuxNow) {
                            val rawPos = remuxBasePositionMs + positionMs.coerceAtLeast(0L)
                            if (preservedTotalDurationMs > 0L) rawPos.coerceAtMost(preservedTotalDurationMs) else rawPos
                        } else {
                            positionMs
                        }
                        val effectiveDur = when {
                            isRemuxNow && preservedTotalDurationMs > 0L -> preservedTotalDurationMs
                            durationMs > 0L -> durationMs
                            else -> state.durationMs
                        }
                        state.copy(
                            isPlaying = isPlaying,
                            isBuffering = isBuffering,
                            positionMs = effectivePos,
                            durationMs = effectiveDur,
                            audioTracks = mergedAudio,
                            activeAudioTrackId = activeAudioTrackId ?: state.activeAudioTrackId,
                            subtitleTracks = mergedSubtitles,
                            activeSubtitleTrackId = activeSubtitleTrackId ?: state.activeSubtitleTrackId
                        )
                    }
                }
            }

            override fun onMediaError(message: String) {
                val fallback = activeFallbackHandler
                activeFallbackHandler = null
                if (fallback?.invoke() == true) return
                pollingJob?.cancel()
                pollingJob = null
                server.onRemuxFailed = null
                CastForegroundService.stop(appContext)
                server.clearMedia()
                _playbackState.update {
                    it.copy(
                        connectionState = CastConnectionState.ERROR,
                        isPlaying = false,
                        isBuffering = false,
                        errorMessage = message
                    )
                }
            }

            override fun onError(message: String) {
                activeFallbackHandler = null
                _playbackState.update {
                    it.copy(
                        connectionState = CastConnectionState.ERROR,
                        isPlaying = false,
                        isBuffering = false,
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
        request: CastMediaRequest,
        allowDash: Boolean = true
    ): Result<Unit> {
        val myGen = castGeneration.incrementAndGet()
        pollingJob?.cancel()
        // Paralel bağlantı: YouTube akış doğrulaması sürerken Chromecast oturumunu önceden aç
        if (device.protocol == CastProtocol.GOOGLE_CAST) {
            googleCastBridge.preConnect(device)
        }
        // YouTube: URL'ler istemciye bağlıdır ve YouTube bir istemciyi aniden kapatabilir (403).
        // Yayını başlatmadan önce çiftleri vekilin kullanacağı başlıklarla doğrula, ilk çalışanı seç.
        val probedRequest = if (request.alternateStreams.isNotEmpty()) {
            _playbackState.update {
                it.copy(
                    connectionState = CastConnectionState.CONNECTING,
                    activeDevice = device,
                    mediaTitle = request.title,
                    isBuffering = true
                )
            }
            withContext(Dispatchers.IO) { YouTubeCastProbe.chooseWorkingStream(request) }
        } else {
            request
        }
        if (castGeneration.get() != myGen) return Result.success(Unit)
        val normalizedHeaders = YouTubeResolver.buildStreamHeaders(
            probedRequest.mediaUri.toString(),
            probedRequest.headers
        )
        val effectiveRequest = if (normalizedHeaders == probedRequest.headers) {
            probedRequest
        } else {
            probedRequest.copy(headers = normalizedHeaders)
        }
        lastRequest = effectiveRequest
        activeAudioRemuxIndex = null
        isRemoteRemuxActive = false
        remuxBasePositionMs = 0L
        preservedTotalDurationMs = effectiveRequest.durationMs.coerceAtLeast(0L)

        val rawMediaStr = effectiveRequest.mediaUri.toString()
        val isRawYouTubePage = YouTubeResolver.isYouTubeUrl(rawMediaStr) &&
            !rawMediaStr.contains("googlevideo.com", ignoreCase = true)
        if (isRawYouTubePage) {
            val msg = "YouTube bağlantısı henüz çözümlenmedi. Lütfen videonun yüklenmesini bekleyip tekrar deneyin."
            CastDiagLogger.log("CAST", "REJECT raw YouTube page url=${CastDiagLogger.maskUrl(rawMediaStr)}")
            _playbackState.update {
                it.copy(
                    connectionState = CastConnectionState.ERROR,
                    isBuffering = false,
                    errorMessage = msg
                )
            }
            return Result.failure(IllegalStateException(msg))
        }

        val scheme = effectiveRequest.mediaUri.scheme?.lowercase(Locale.US)
        val isHttp = scheme == "http" || scheme == "https"
        val hasSeparateAudio = !effectiveRequest.audioUrl.isNullOrBlank() && isHttp
        val fallbackMuxed = effectiveRequest.fallbackMuxedUrl?.takeIf { it.isNotBlank() }
        val isYouTubeStream = YouTubeResolver.isYouTubeStreamUrl(rawMediaStr)
        isRemoteRemuxActive = hasSeparateAudio

        // Desteklenmeyen codec kombinasyonlarında (ör. AV1 veya VP9+AAC/AirPlay) doğrudan muxed MP4 yedeğe geç
        if (hasSeparateAudio && fallbackMuxed != null &&
            ZeroCopyCastServer.isRemuxLikelyIncompatible(
                effectiveRequest.mediaUri.toString(),
                effectiveRequest.audioUrl,
                device.protocol
            )
        ) {
            return castMediaInternal(
                device = device,
                request = effectiveRequest.copy(
                    mediaUri = Uri.parse(fallbackMuxed),
                    audioUrl = null,
                    fallbackMuxedUrl = null,
                    headers = YouTubeResolver.buildStreamHeaders(fallbackMuxed, effectiveRequest.headers),
                    mimeType = "video/mp4"
                )
            )
        }
        // YouTube/googlevideo.com URL'leri IP ve User-Agent bağlı olduğundan asla doğrudan TV'ye gönderilmez
        val isDirectUrl = isHttp &&
            !isLoopbackHost(effectiveRequest.mediaUri) &&
            !effectiveRequest.routeThroughPhone &&
            effectiveRequest.headers.isEmpty() &&
            !isYouTubeStream &&
            !hasSeparateAudio

        CastDiagLogger.log(
            "CAST",
            "PLAN device=${device.name} proto=${device.protocol} yt=$isYouTubeStream direct=$isDirectUrl sepAudio=$hasSeparateAudio hasFb=${fallbackMuxed != null} reqMime=${effectiveRequest.mimeType ?: "-"} v=[${CastDiagLogger.maskStreamMeta(effectiveRequest.mediaUri.toString())}] a=[${CastDiagLogger.maskStreamMeta(effectiveRequest.audioUrl)}] fb=[${CastDiagLogger.maskStreamMeta(fallbackMuxed)}]"
        )
        val seededAudioId = effectiveRequest.initialAudioTracks.firstOrNull { it.isSelected }?.id
            ?: effectiveRequest.initialAudioTracks.firstOrNull()?.id
        val seededSubId = effectiveRequest.initialSubtitleTracks.firstOrNull { it.isSelected }?.id

        _playbackState.value = CastPlaybackState(
            connectionState = CastConnectionState.CONNECTING,
            activeDevice = device,
            mediaTitle = effectiveRequest.title,
            isBuffering = true,
            positionMs = effectiveRequest.startPositionMs,
            durationMs = effectiveRequest.durationMs,
            isDirectUrl = isDirectUrl,
            audioTracks = effectiveRequest.initialAudioTracks,
            activeAudioTrackId = seededAudioId,
            subtitleTracks = effectiveRequest.initialSubtitleTracks,
            activeSubtitleTrackId = seededSubId
        )

        val fallbackTriggered = AtomicBoolean(false)
        fun isLikelyHlsString(u: String): Boolean {
            val l = u.lowercase(Locale.US)
            return guessMimeType(Uri.parse(u)) == "application/x-mpegURL" ||
                l.contains("hls_variant") ||
                l.contains("hls_playlist") ||
                l.contains("manifest/hls")
        }

        fun launchMuxedFallbackIfAvailable(): Boolean {
            if (fallbackMuxed == null || castGeneration.get() != myGen) return false
            val primaryUrl = effectiveRequest.mediaUri.toString()
            val primaryIsHls = effectiveRequest.mimeType.equals("application/x-mpegURL", ignoreCase = true) || isLikelyHlsString(primaryUrl)
            // Aynı HLS URL'sini veya başka bir HLS manifestini sahte video/mp4 etiketiyle tekrar gönderme!
            if (fallbackMuxed == primaryUrl || (primaryIsHls && isLikelyHlsString(fallbackMuxed))) {
                CastDiagLogger.log("CAST", "Fallback atlandı: gerçek muxed MP4 URL'si yok (primaryIsHls=$primaryIsHls)")
                return false
            }
            if (!fallbackTriggered.compareAndSet(false, true)) return false
            activeFallbackHandler = null
            server.onRemuxFailed = null
            val fallbackMime = if (isLikelyHlsString(fallbackMuxed)) {
                "application/x-mpegURL"
            } else {
                "video/mp4"
            }
            CastDiagLogger.log("CAST", "FALLBACK start mime=$fallbackMime fb=[${CastDiagLogger.maskStreamMeta(fallbackMuxed)}]")
            scope.launch {
                if (castGeneration.get() != myGen) return@launch
                castMediaInternal(
                    device = device,
                    request = effectiveRequest.copy(
                        mediaUri = Uri.parse(fallbackMuxed),
                        audioUrl = null,
                        fallbackMuxedUrl = null,
                        headers = YouTubeResolver.buildStreamHeaders(fallbackMuxed, effectiveRequest.headers),
                        mimeType = fallbackMime
                    )
                )
            }
            return true
        }
        // İlk yükleme sırasında castResult.isFailure senkron olarak fallback'i tetikleyeceğinden
        // onRemuxFailed/activeFallbackHandler'ı yarış (race) olmaması için yalnızca başarı sonrası bağlıyoruz.
        activeFallbackHandler = null
        server.onRemuxFailed = null

        var useDash = false
        val (streamUrl, subtitleUrl) = try {
            withContext(Dispatchers.IO) {
                // Google Cast: süre ve anında sarma için önce DASH dene
                val dash = if (allowDash && hasSeparateAudio && device.protocol == CastProtocol.GOOGLE_CAST) {
                    server.start()
                    server.registerDash(effectiveRequest)
                } else {
                    null
                }
                if (dash != null) {
                    useDash = true
                    dash
                } else if (isDirectUrl) {
                    server.clearMedia()
                    val subUrl = if (effectiveRequest.subtitleUri != null) {
                        server.start()
                        server.updateSubtitle(effectiveRequest.subtitleUri)
                    } else {
                        null
                    }
                    effectiveRequest.mediaUri.toString() to subUrl
                } else {
                    server.start()
                    server.registerMedia(effectiveRequest)
                }
            }
        } catch (e: Exception) {
            activeFallbackHandler = null
            server.onRemuxFailed = null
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

        if (castGeneration.get() != myGen) return Result.success(Unit)

        // Pil tasarrufu: Direct URL modunda telefon üzerinden akış geçmediği için ForegroundService/WakeLock başlatılmaz
        if (!isDirectUrl) {
            CastForegroundService.start(appContext, device.name, effectiveRequest.title)
        } else {
            CastForegroundService.stop(appContext)
        }

        if (useDash) isRemoteRemuxActive = false
        CastDiagLogger.log("CAST", "DASH=$useDash")

        val mimeType = when {
            useDash -> "application/dash+xml"
            hasSeparateAudio -> ZeroCopyCastServer.remuxMimeType(
                effectiveRequest.mediaUri.toString(),
                effectiveRequest.audioUrl
            )
            !effectiveRequest.mimeType.isNullOrBlank() -> effectiveRequest.mimeType
            !isDirectUrl -> server.getRegisteredMimeType()?.takeIf { it.isNotBlank() }
                ?: guessMimeType(effectiveRequest.mediaUri)
            else -> guessMimeType(effectiveRequest.mediaUri)
        }
        lastMimeType = mimeType

        val castResult: Result<Unit> = when (device.protocol) {
            CastProtocol.GOOGLE_CAST -> {
                val castStreamUrl = if (!isDirectUrl && !mimeType.equals("application/x-mpegURL", ignoreCase = true) && streamUrl.endsWith("/media")) {
                    "$streamUrl?cb=$myGen"
                } else {
                    streamUrl
                }
                googleCastBridge.castMedia(
                    device = device,
                    streamUrl = castStreamUrl,
                    title = effectiveRequest.title,
                    mimeType = mimeType,
                    subtitleUrl = subtitleUrl,
                    subtitleLanguage = effectiveRequest.subtitleLanguage,
                    subtitleLabel = effectiveRequest.subtitleLabel,
                    startPositionMs = effectiveRequest.startPositionMs,
                    hlsIsFmp4 = server.lastHlsIsFmp4,
                    durationMs = preservedTotalDurationMs
                )
            }

            CastProtocol.DLNA -> {
                val contentLengthBytes = if (!isDirectUrl) {
                    withContext(Dispatchers.IO) { server.getRegisteredContentLengthBytes() }
                } else {
                    -1L
                }
                val setResult = dlnaController.setAVTransportURIResult(
                    device = device,
                    mediaUrl = streamUrl,
                    title = effectiveRequest.title,
                    mimeType = mimeType,
                    subtitleUrl = subtitleUrl,
                    contentLengthBytes = contentLengthBytes
                )
                if (setResult.isFailure) {
                    setResult
                } else {
                    // Vestel PF9090 ve Smart TV'ler için SetAVTransportURI sonrası kısa bekleme
                    delay(200L)
                    val playResult = dlnaController.playResult(device)
                    if (playResult.isSuccess && effectiveRequest.startPositionMs > 1000L) {
                        delay(450L)
                        dlnaController.seek(device, effectiveRequest.startPositionMs)
                    }
                    playResult
                }
            }

            CastProtocol.AIRPLAY -> {
                val startFraction = if (effectiveRequest.durationMs > 0L) {
                    (effectiveRequest.startPositionMs.toDouble() / effectiveRequest.durationMs.toDouble()).coerceIn(0.0, 1.0)
                } else {
                    0.0
                }
                airPlayDiscovery.playUrl(device, streamUrl, startFraction)
            }
        }

        if (castGeneration.get() != myGen) return Result.success(Unit)

        val primaryUrlStr = effectiveRequest.mediaUri.toString()
        val primaryIsHlsReq = mimeType.equals("application/x-mpegURL", ignoreCase = true) || isLikelyHlsString(primaryUrlStr)
        // DASH yüklenemezse aynı istekle eski remux yoluna dön
        if (useDash && castResult.isFailure) {
            return castMediaInternal(device, effectiveRequest, allowDash = false)
        }
        if (castResult.isFailure &&
            fallbackMuxed != null &&
            fallbackMuxed != primaryUrlStr &&
            !(primaryIsHlsReq && isLikelyHlsString(fallbackMuxed)) &&
            fallbackTriggered.compareAndSet(false, true)
        ) {
            activeFallbackHandler = null
            server.onRemuxFailed = null
            val fallbackMime = if (guessMimeType(Uri.parse(fallbackMuxed)) == "application/x-mpegURL") {
                "application/x-mpegURL"
            } else {
                "video/mp4"
            }
            return castMediaInternal(
                device = device,
                request = effectiveRequest.copy(
                    mediaUri = Uri.parse(fallbackMuxed),
                    audioUrl = null,
                    fallbackMuxedUrl = null,
                    headers = YouTubeResolver.buildStreamHeaders(fallbackMuxed, effectiveRequest.headers),
                    mimeType = fallbackMime
                )
            )
        }

        return castResult.fold(
            onSuccess = {
                if (castGeneration.get() != myGen) return@fold Result.success(Unit)
                activeFallbackHandler = if (useDash) {
                    {
                        CastDiagLogger.log("CAST", "DASH alıcıda hata verdi, remux yoluna dönülüyor")
                        scope.launch {
                            if (castGeneration.get() == myGen) {
                                val pos = _playbackState.value.positionMs
                                castMediaInternal(
                                    device,
                                    effectiveRequest.copy(startPositionMs = pos),
                                    allowDash = false
                                )
                            }
                        }
                        true
                    }
                } else if (fallbackMuxed != null) {
                    { launchMuxedFallbackIfAvailable() }
                } else {
                    null
                }
                server.onRemuxFailed = if (!useDash && hasSeparateAudio && fallbackMuxed != null) {
                    { launchMuxedFallbackIfAvailable() }
                } else {
                    null
                }
                val hasSub = !subtitleUrl.isNullOrBlank()
                _playbackState.update {
                    it.copy(
                        connectionState = CastConnectionState.CONNECTED,
                        activeDevice = device,
                        mediaTitle = effectiveRequest.title,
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
                        subtitleLabel = if (hasSub) effectiveRequest.subtitleLabel else null
                    )
                }
                startPositionPolling(device)
                Result.success(Unit)
            },
            onFailure = { err ->
                if (castGeneration.get() != myGen) return@fold Result.success(Unit)
                activeFallbackHandler = null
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
        val state = _playbackState.value
        val device = state.activeDevice ?: return
        val clamped = positionMs.coerceAtLeast(0L)
        val remuxIdx = activeAudioRemuxIndex
        if (remuxIdx != null) {
            val req = lastRequest ?: return
            startAudioTrackRemuxStream(device, req, remuxIdx, clamped)
            return
        }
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
        val knownDur = maxOf(state.durationMs, preservedTotalDurationMs, lastRequest?.durationMs ?: 0L)
        val maxDur = if (knownDur > 0L) knownDur else Long.MAX_VALUE
        val basePos = if (isRemoteRemuxActive && state.isBuffering && remuxBasePositionMs > 0L) {
            remuxBasePositionMs
        } else {
            state.positionMs
        }
        val target = (basePos + deltaMs).coerceIn(0L, maxDur)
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

        val audioIndex = state.audioTracks.indexOfFirst { it.id == trackId }
            .let { if (it >= 0) it else trackId.toInt().coerceAtLeast(0) }
        val selectedTrack = state.audioTracks.firstOrNull { it.id == trackId }
        if (device.protocol == CastProtocol.GOOGLE_CAST && activeAudioRemuxIndex == null) {
            val receiverAudioId = googleCastBridge.findAudioTrackId(
                requestedId = trackId,
                fallbackIndex = audioIndex,
                language = selectedTrack?.language
            )
            if (receiverAudioId != null) {
                googleCastBridge.setActiveAudioTrack(receiverAudioId)
                return
            }
        }

        val req = lastRequest ?: return
        val bestDur = maxOf(preservedTotalDurationMs, state.durationMs, req.durationMs)
        if (bestDur > preservedTotalDurationMs) {
            preservedTotalDurationMs = bestDur
        }
        val resumePosMs = state.positionMs.coerceAtLeast(0L)
        startAudioTrackRemuxStream(device, req, audioIndex, resumePosMs)
    }

    private var remoteSeekJob: kotlinx.coroutines.Job? = null

    private fun seekRemoteRemuxStream(
        device: CastDevice,
        req: CastMediaRequest,
        targetPosMs: Long
    ) {
        val state = _playbackState.value
        val bestKnownDur = maxOf(preservedTotalDurationMs, state.durationMs, req.durationMs)
        if (bestKnownDur > preservedTotalDurationMs) {
            preservedTotalDurationMs = bestKnownDur
        }
        remuxBasePositionMs = targetPosMs.coerceAtLeast(0L)
        _playbackState.update {
            it.copy(
                isBuffering = true,
                positionMs = remuxBasePositionMs,
                durationMs = if (preservedTotalDurationMs > 0L) preservedTotalDurationMs else it.durationMs
            )
        }
        remoteSeekJob?.cancel()
        remoteSeekJob = scope.launch {
            delay(180L)
            val (remuxUrl, subUrl) = withContext(Dispatchers.IO) {
                server.start()
                server.registerRemoteRemuxSeek(req, remuxBasePositionMs)
            }
            val mime = ZeroCopyCastServer.remuxMimeType(req.mediaUri.toString(), req.audioUrl)
            lastMimeType = mime
            val result: Result<Unit> = when (device.protocol) {
                CastProtocol.GOOGLE_CAST -> {
                    googleCastBridge.castMedia(
                        device = device,
                        streamUrl = remuxUrl,
                        title = state.mediaTitle,
                        mimeType = mime,
                        subtitleUrl = subUrl ?: state.subtitleUrl,
                        subtitleLanguage = req.subtitleLanguage,
                        subtitleLabel = state.subtitleLabel ?: req.subtitleLabel,
                        startPositionMs = 0L,
                        durationMs = if (preservedTotalDurationMs > remuxBasePositionMs) {
                            preservedTotalDurationMs - remuxBasePositionMs
                        } else {
                            preservedTotalDurationMs
                        }
                    )
                }
                CastProtocol.DLNA -> {
                    val setRes = dlnaController.setAVTransportURIResult(
                        device = device,
                        mediaUrl = remuxUrl,
                        title = state.mediaTitle,
                        mimeType = mime,
                        subtitleUrl = subUrl ?: state.subtitleUrl
                    )
                    if (setRes.isFailure) setRes else {
                        delay(200L)
                        dlnaController.playResult(device)
                    }
                }
                CastProtocol.AIRPLAY -> airPlayDiscovery.playUrl(device, remuxUrl, 0.0)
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
                            errorMessage = err.message ?: "İleri/geri sarma başarısız"
                        )
                    }
                }
            )
        }
    }

    private fun startAudioTrackRemuxStream(
        device: CastDevice,
        req: CastMediaRequest,
        audioIndex: Int,
        resumePosMs: Long,
        forceAac: Boolean = (device.protocol == CastProtocol.GOOGLE_CAST),
        allowFallback: Boolean = true
    ) {
        val state = _playbackState.value
        val bestDur = maxOf(preservedTotalDurationMs, state.durationMs, req.durationMs)
        if (bestDur > preservedTotalDurationMs) {
            preservedTotalDurationMs = bestDur
        }
        val prevAudioRemuxIdx = activeAudioRemuxIndex
        val clampedPosMs = resumePosMs.coerceAtLeast(0L)
        activeAudioRemuxIndex = audioIndex
        remuxBasePositionMs = clampedPosMs

        // Google Cast Default Media Receiver reliably supports fragmented MP4 + AAC
        // (MKV with -c:a copy drops connections on DTS/TrueHD/AC3/EAC3/Atmos).
        val useMatroska = !forceAac && device.protocol == CastProtocol.DLNA
        val remuxMime = if (useMatroska) "video/x-matroska" else "video/mp4"

        remoteSeekJob?.cancel()
        remoteSeekJob = scope.launch {
            delay(180L)
            val savedFallback: (() -> Boolean)? = if (allowFallback && useMatroska) {
                {
                    startAudioTrackRemuxStream(
                        device = device,
                        req = req,
                        audioIndex = audioIndex,
                        resumePosMs = clampedPosMs,
                        forceAac = true,
                        allowFallback = false
                    )
                    true
                }
            } else {
                null
            }
            activeFallbackHandler = savedFallback

            _playbackState.update {
                it.copy(
                    connectionState = CastConnectionState.CONNECTED,
                    isBuffering = true,
                    errorMessage = null,
                    positionMs = clampedPosMs,
                    durationMs = if (preservedTotalDurationMs > 0L) preservedTotalDurationMs else it.durationMs
                )
            }
            val (remuxUrl, subUrl) = withContext(Dispatchers.IO) {
                server.start()
                server.registerAudioTrackRemux(
                    request = req,
                    audioStreamIndex = audioIndex,
                    startPositionMs = clampedPosMs,
                    useMatroska = useMatroska,
                    forceAacTranscode = forceAac
                )
            }
            lastMimeType = remuxMime
            CastForegroundService.start(appContext, device.name, state.mediaTitle)
            CastDiagLogger.log(
                "AUDIO",
                "switchAudioTrack idx=$audioIndex posMs=$clampedPosMs mime=$remuxMime aac=$forceAac"
            )

            val remainingDur = if (preservedTotalDurationMs > clampedPosMs) {
                preservedTotalDurationMs - clampedPosMs
            } else {
                preservedTotalDurationMs
            }

            val result: Result<Unit> = when (device.protocol) {
                CastProtocol.GOOGLE_CAST -> {
                    googleCastBridge.castMedia(
                        device = device,
                        streamUrl = remuxUrl,
                        title = state.mediaTitle,
                        mimeType = remuxMime,
                        subtitleUrl = subUrl ?: state.subtitleUrl,
                        subtitleLanguage = req.subtitleLanguage,
                        subtitleLabel = state.subtitleLabel ?: req.subtitleLabel,
                        startPositionMs = 0L,
                        durationMs = remainingDur
                    )
                }
                CastProtocol.DLNA -> {
                    val setRes = dlnaController.setAVTransportURIResult(
                        device = device,
                        mediaUrl = remuxUrl,
                        title = state.mediaTitle,
                        mimeType = remuxMime,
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
                    activeFallbackHandler = null
                    _playbackState.update {
                        it.copy(
                            connectionState = CastConnectionState.CONNECTED,
                            isBuffering = false,
                            isPlaying = true,
                            isDirectUrl = false,
                            errorMessage = null,
                            streamUrl = remuxUrl
                        )
                    }
                },
                onFailure = { err ->
                    val fb = activeFallbackHandler
                    activeFallbackHandler = null
                    if (fb?.invoke() == true) {
                        return@fold
                    }
                    // Restore previous index only on terminal failure without killing connected session
                    activeAudioRemuxIndex = prevAudioRemuxIdx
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

        val remoteSubUrl = track?.url?.takeIf { it.startsWith("http", ignoreCase = true) }
        if (remoteSubUrl != null) {
            scope.launch {
                val subOffsetMs = if (activeAudioRemuxIndex != null || isRemoteRemuxActive) remuxBasePositionMs else 0L
                val newSubUrl = withContext(Dispatchers.IO) {
                    server.start()
                    server.updateSubtitleFromUrl(remoteSubUrl, offsetMs = subOffsetMs)
                } ?: run {
                    _playbackState.update { it.copy(errorMessage = "Altyazı yüklenemedi") }
                    return@launch
                }
                val finalLabel = track.name.ifBlank { "Altyazı" }
                val lang = track.language ?: req.subtitleLanguage
                val streamUrl = _playbackState.value.streamUrl ?: return@launch
                _playbackState.update {
                    it.copy(
                        subtitleUrl = newSubUrl,
                        hasSubtitle = true,
                        subtitleLabel = finalLabel
                    )
                }
                val reloadPosMs = if (activeAudioRemuxIndex != null || isRemoteRemuxActive) {
                    (_playbackState.value.positionMs - remuxBasePositionMs).coerceAtLeast(0L)
                } else {
                    _playbackState.value.positionMs.coerceAtLeast(0L)
                }
                when (device.protocol) {
                    CastProtocol.GOOGLE_CAST -> {
                        googleCastBridge.reloadMediaWithSubtitle(
                            streamUrl = streamUrl,
                            title = _playbackState.value.mediaTitle,
                            mimeType = lastMimeType,
                            subtitleUrl = newSubUrl,
                            subtitleLanguage = lang,
                            subtitleLabel = finalLabel,
                            currentPosMs = reloadPosMs,
                            durationMs = _playbackState.value.durationMs
                        )
                    }
                    CastProtocol.DLNA -> {
                        val setOk = dlnaController.setAVTransportURI(
                            device = device,
                            mediaUrl = streamUrl,
                            title = _playbackState.value.mediaTitle,
                            mimeType = lastMimeType,
                            subtitleUrl = newSubUrl
                        )
                        if (setOk) {
                            delay(200L)
                            if (dlnaController.play(device) && _playbackState.value.positionMs > 1000L) {
                                delay(450L)
                                dlnaController.seek(device, _playbackState.value.positionMs)
                            }
                        }
                    }
                    CastProtocol.AIRPLAY -> Unit
                }
            }
            return
        }

        scope.launch {
            val vttFile = withContext(Dispatchers.IO) {
                server.extractSubtitleToVttFile(req.mediaUri, subIndex, req.headers)
            } ?: run {
                _playbackState.update {
                    it.copy(errorMessage = "Seçilen altyazı çıkarılamadı (görüntü tabanlı PGS/VobSub olabilir)")
                }
                return@launch
            }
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
            val subOffsetMs = if (activeAudioRemuxIndex != null || isRemoteRemuxActive) remuxBasePositionMs else 0L
            val newSubUrl = withContext(Dispatchers.IO) {
                server.start()
                server.updateSubtitle(subtitleUri, offsetMs = subOffsetMs)
            } ?: run {
                _playbackState.update { it.copy(errorMessage = "Altyazı TV'ye gönderilemedi") }
                return@launch
            }

            val latest = _playbackState.value
            val finalLabel = label ?: lastRequest?.subtitleLabel ?: "Altyazı"
            val lang = lastRequest?.subtitleLanguage ?: "tr"
            val streamUrl = latest.streamUrl ?: return@launch
            val reloadPosMs = if (activeAudioRemuxIndex != null || isRemoteRemuxActive) {
                (latest.positionMs - remuxBasePositionMs).coerceAtLeast(0L)
            } else {
                latest.positionMs.coerceAtLeast(0L)
            }

            _playbackState.update {
                it.copy(
                    subtitleUrl = newSubUrl,
                    hasSubtitle = true,
                    subtitleLabel = finalLabel
                )
            }

            when (device.protocol) {
                CastProtocol.GOOGLE_CAST -> {
                    val activeRemuxIdx = activeAudioRemuxIndex
                    val reqNow = lastRequest
                    if (activeRemuxIdx != null && reqNow != null) {
                        val resumeAt = latest.positionMs.coerceAtLeast(0L)
                        remuxBasePositionMs = resumeAt
                        val shiftedSubUrl = withContext(Dispatchers.IO) {
                            server.updateSubtitle(subtitleUri, offsetMs = resumeAt)
                        } ?: newSubUrl
                        val (freshUrl, _) = withContext(Dispatchers.IO) {
                            server.start()
                            server.registerAudioTrackRemux(
                                request = reqNow,
                                audioStreamIndex = activeRemuxIdx,
                                startPositionMs = resumeAt,
                                useMatroska = false,
                                forceAacTranscode = true
                            )
                        }
                        val remDur = if (preservedTotalDurationMs > resumeAt) {
                            preservedTotalDurationMs - resumeAt
                        } else {
                            preservedTotalDurationMs
                        }
                        _playbackState.update {
                            it.copy(
                                streamUrl = freshUrl,
                                subtitleUrl = shiftedSubUrl,
                                positionMs = resumeAt,
                                durationMs = if (preservedTotalDurationMs > 0L) preservedTotalDurationMs else it.durationMs
                            )
                        }
                        googleCastBridge.reloadMediaWithSubtitle(
                            streamUrl = freshUrl,
                            title = latest.mediaTitle,
                            mimeType = lastMimeType,
                            subtitleUrl = shiftedSubUrl,
                            subtitleLanguage = lang,
                            subtitleLabel = finalLabel,
                            currentPosMs = 0L,
                            durationMs = remDur
                        )
                    } else {
                        googleCastBridge.reloadMediaWithSubtitle(
                            streamUrl = streamUrl,
                            title = latest.mediaTitle,
                            mimeType = lastMimeType,
                            subtitleUrl = newSubUrl,
                            subtitleLanguage = lang,
                            subtitleLabel = finalLabel,
                            currentPosMs = reloadPosMs,
                            durationMs = latest.durationMs
                        )
                    }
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
        activeFallbackHandler = null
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
                                    val isRemuxNow = activeAudioRemuxIndex != null || isRemoteRemuxActive
                                    if (!isRemuxNow && nextDur > preservedTotalDurationMs) {
                                        preservedTotalDurationMs = nextDur
                                    }
                                    val effPos = if (isRemuxNow) {
                                        val rawPos = remuxBasePositionMs + posDur.first.coerceAtLeast(0L)
                                        if (preservedTotalDurationMs > 0L) rawPos.coerceAtMost(preservedTotalDurationMs) else rawPos
                                    } else {
                                        posDur.first
                                    }
                                    val effDur = if (isRemuxNow && preservedTotalDurationMs > 0L) {
                                        preservedTotalDurationMs
                                    } else {
                                        nextDur
                                    }
                                    s.copy(
                                        isPlaying = googleCastBridge.isPlaying(),
                                        positionMs = effPos,
                                        durationMs = effDur,
                                        transferRateBytesPerSec = rateBytes
                                    )
                                }
                                val loopPos = if (activeAudioRemuxIndex != null || isRemoteRemuxActive) {
                                    remuxBasePositionMs + posDur.first.coerceAtLeast(0L)
                                } else posDur.first
                                val loopDur = if ((activeAudioRemuxIndex != null || isRemoteRemuxActive) && preservedTotalDurationMs > 0L) {
                                    maxOf(preservedTotalDurationMs, nextDur)
                                } else nextDur
                                checkLoopRestart(loopPos, loopDur)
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
                            val isRemux = activeAudioRemuxIndex != null || isRemoteRemuxActive
                            val effPos = if (isRemux) {
                                remuxBasePositionMs + posDur.first.coerceAtLeast(0L)
                            } else {
                                posDur.first
                            }
                            val nextDur = if (isRemux && preservedTotalDurationMs > 0L) {
                                maxOf(preservedTotalDurationMs, posDur.second)
                            } else if (posDur.second > 0L) {
                                posDur.second
                            } else {
                                current.durationMs
                            }
                            _playbackState.update { s ->
                                s.copy(
                                    positionMs = effPos,
                                    durationMs = nextDur,
                                    transferRateBytesPerSec = rateBytes
                                )
                            }
                            checkLoopRestart(effPos, nextDur)
                        } else if (!current.isDirectUrl) {
                            _playbackState.update { it.copy(transferRateBytesPerSec = rateBytes) }
                        }
                    }

                    CastProtocol.AIRPLAY -> {
                        val posDur = airPlayDiscovery.getPlaybackInfo(device)
                        if (posDur != null) {
                            val isRemux = activeAudioRemuxIndex != null || isRemoteRemuxActive
                            val effPos = if (isRemux) {
                                remuxBasePositionMs + posDur.first.coerceAtLeast(0L)
                            } else {
                                posDur.first
                            }
                            val nextDur = if (isRemux && preservedTotalDurationMs > 0L) {
                                maxOf(preservedTotalDurationMs, posDur.second)
                            } else if (posDur.second > 0L) {
                                posDur.second
                            } else {
                                current.durationMs
                            }
                            _playbackState.update { s ->
                                s.copy(
                                    positionMs = effPos,
                                    durationMs = nextDur,
                                    transferRateBytesPerSec = rateBytes
                                )
                            }
                            checkLoopRestart(effPos, nextDur)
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
        val decoded = Uri.decode(s).lowercase(Locale.US)
        val pathOnly = s.substringBefore('?').substringBefore('#')
        return when {
            pathOnly.contains(".m3u8") ||
                s.contains("/hls/") ||
                s.contains("master.txt") ||
                s.contains("playlist.txt") ||
                s.contains("index.txt") ||
                s.contains("chunklist") -> "application/x-mpegURL"
            pathOnly.contains(".mkv") -> "video/x-matroska"
            pathOnly.contains(".webm") || decoded.contains("mime=video/webm") -> "video/webm"
            pathOnly.endsWith(".ts") -> "video/mp2t"
            pathOnly.contains(".mov") -> "video/quicktime"
            else -> "video/mp4"
        }
    }

    fun isCastActive(): Boolean {
        val st = _playbackState.value.connectionState
        return st == CastConnectionState.CONNECTED || st == CastConnectionState.CONNECTING
    }

    companion object {
        @Volatile
        private var instance: UnifiedCastManager? = null

        fun getInstance(context: Context): UnifiedCastManager {
            return instance ?: synchronized(this) {
                instance ?: UnifiedCastManager(context.applicationContext).also { instance = it }
            }
        }
    }
}
