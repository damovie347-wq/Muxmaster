package com.example.muxmaster.cast

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.HlsSegmentFormat
import com.google.android.gms.cast.HlsVideoSegmentFormat
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.MediaTrack
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.SessionProvider
import com.google.android.gms.cast.framework.media.CastMediaOptions
import com.google.android.gms.cast.framework.media.NotificationOptions
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * `AndroidManifest.xml` içindeki `com.google.android.gms.cast.framework.OPTIONS_PROVIDER_CLASS_NAME`
 * meta-datası tarafından kullanılan CastOptions sağlayıcısı.
 * Varsayılan bildirim seçenekleri ve oturum sonlandırmada alıcıyı durdurma ile kararlı oturum yönetimi sağlar.
 */
class MuxCastOptionsProvider : OptionsProvider {
    override fun getCastOptions(context: Context): CastOptions {
        val notificationOptions = NotificationOptions.Builder().build()
        val mediaOptions = CastMediaOptions.Builder()
            .setNotificationOptions(notificationOptions)
            .build()

        return CastOptions.Builder()
            .setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
            .setCastMediaOptions(mediaOptions)
            .setStopReceiverApplicationWhenEndingSession(true)
            .build()
    }

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}

/**
 * Google Cast (`CastContext` + `MediaRouter` + `RemoteMediaClient`) köprüsü.
 * Cihaz keşfi, `MediaMetadata` / `MediaTrack` (`.vtt` altyazı & ses izi seçimi),
 * oynatma hızı ve uzaktan Play/Pause/Seek/Stop/Volume kontrolünü yönetir.
 */
class GoogleCastBridge(private val context: Context) {

    interface PlaybackCallbacks {
        fun onSessionEnded()
        fun onStatusUpdated(
            isPlaying: Boolean,
            isBuffering: Boolean,
            positionMs: Long,
            durationMs: Long,
            audioTracks: List<CastTrackInfo>,
            activeAudioTrackId: Long?,
            subtitleTracks: List<CastTrackInfo> = emptyList(),
            activeSubtitleTrackId: Long? = null
        )
        fun onMediaError(message: String)
        fun onError(message: String)
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private var castContext: CastContext? = null
    private var mediaRouter: MediaRouter? = null
    private var selector: MediaRouteSelector? = null
    private var routeCallback: MediaRouter.Callback? = null

    private var pendingSessionDeferred: CompletableDeferred<CastSession?>? = null
    private var callbacks: PlaybackCallbacks? = null
    @Volatile
    private var ignoreIdleErrorUntilLoad = false
    @Volatile
    private var idleErrorDuringLoad = false
    @Volatile
    private var loadingContentId: String? = null
    private val loadGeneration = java.util.concurrent.atomic.AtomicLong(0L)

    private val _devices = MutableStateFlow<List<CastDevice>>(emptyList())
    val devices: StateFlow<List<CastDevice>> = _devices.asStateFlow()

    private val remoteMediaCallback = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() {
            val client = currentRemoteMediaClient() ?: return
            val status = client.mediaStatus
            if (status != null &&
                status.playerState == MediaStatus.PLAYER_STATE_IDLE &&
                status.idleReason == MediaStatus.IDLE_REASON_ERROR
            ) {
                val statusContentId = client.mediaInfo?.contentId
                val matchesLoading = loadingContentId != null && statusContentId == loadingContentId
                if (ignoreIdleErrorUntilLoad && !matchesLoading) {
                    return
                }
                if (ignoreIdleErrorUntilLoad && matchesLoading) {
                    idleErrorDuringLoad = true
                    return
                }
                val mime = client.mediaInfo?.contentType
                val errMsg = "Chromecast medya akışını oynatamadı (${mime ?: "bilinmeyen format"})"
                Log.w(
                    "GoogleCastBridge",
                    "Receiver reported IDLE_REASON_ERROR for content=$statusContentId mime=$mime customData=${status.customData}"
                )
                CastDiagLogger.log(
                    "CAST",
                    "MediaError playerState=${status.playerState} idleReason=${status.idleReason} mime=$mime url=${CastDiagLogger.maskUrl(statusContentId)} customData=${status.customData}"
                )
                callbacks?.onMediaError(errMsg)
                return
            }
            val activeIds = status?.activeTrackIds?.toSet().orEmpty()
            val audioTracks = client.mediaInfo?.mediaTracks
                .orEmpty()
                .filter { it.type == MediaTrack.TYPE_AUDIO }
                .map { track ->
                    CastTrackInfo(
                        id = track.id,
                        name = track.name.orEmpty().ifBlank {
                            track.language?.uppercase() ?: "Ses ${track.id}"
                        },
                        language = track.language,
                        isSelected = activeIds.contains(track.id)
                    )
                }
            val activeAudioId = audioTracks.firstOrNull { it.isSelected }?.id
            val subtitleTracks = client.mediaInfo?.mediaTracks
                .orEmpty()
                .filter { it.type == MediaTrack.TYPE_TEXT }
                .map { track ->
                    CastTrackInfo(
                        id = track.id,
                        name = track.name.orEmpty().ifBlank {
                            track.language?.uppercase() ?: "Altyazı ${track.id}"
                        },
                        language = track.language,
                        isSelected = activeIds.contains(track.id)
                    )
                }
            val activeSubtitleId = subtitleTracks.firstOrNull { it.isSelected }?.id

            callbacks?.onStatusUpdated(
                isPlaying = client.isPlaying,
                isBuffering = client.isBuffering,
                positionMs = client.approximateStreamPosition.coerceAtLeast(0L),
                durationMs = client.streamDuration.coerceAtLeast(0L),
                audioTracks = audioTracks,
                activeAudioTrackId = activeAudioId,
                subtitleTracks = subtitleTracks,
                activeSubtitleTrackId = activeSubtitleId
            )
        }
    }

    private val sessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(session: CastSession) {}

        override fun onSessionStarted(session: CastSession, sessionId: String) {
            session.remoteMediaClient?.registerCallback(remoteMediaCallback)
            pendingSessionDeferred?.complete(session)
            pendingSessionDeferred = null
        }

        override fun onSessionStartFailed(session: CastSession, error: Int) {
            pendingSessionDeferred?.complete(null)
            pendingSessionDeferred = null
            callbacks?.onError("Google Cast oturumu başlatılamadı (kod: $error)")
        }

        override fun onSessionEnding(session: CastSession) {}

        override fun onSessionEnded(session: CastSession, error: Int) {
            session.remoteMediaClient?.unregisterCallback(remoteMediaCallback)
            callbacks?.onSessionEnded()
        }

        override fun onSessionResuming(session: CastSession, sessionId: String) {}

        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) {
            session.remoteMediaClient?.registerCallback(remoteMediaCallback)
        }

        override fun onSessionResumeFailed(session: CastSession, error: Int) {}
        override fun onSessionSuspended(session: CastSession, reason: Int) {}
    }

    fun setPlaybackCallbacks(cb: PlaybackCallbacks?) {
        callbacks = cb
    }

    suspend fun startDiscovery() = withContext(Dispatchers.Main.immediate) {
        ensureInitialized()
        val router = mediaRouter ?: return@withContext
        val sel = selector ?: return@withContext

        routeCallback?.let { router.removeCallback(it) }
        val cb = object : MediaRouter.Callback() {
            override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) {
                refreshRoutes(router)
            }

            override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) {
                refreshRoutes(router)
            }

            override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) {
                refreshRoutes(router)
            }
        }
        routeCallback = cb
        router.addCallback(
            sel,
            cb,
            MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY or MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN
        )
        refreshRoutes(router)
    }

    fun stopDiscovery() {
        mainHandler.post {
            val router = mediaRouter ?: return@post
            routeCallback?.let { router.removeCallback(it) }
            routeCallback = null
        }
    }

    /**
     * Cihaz seçildiği anda YouTube akış doğrulama ve sunucu hazırlığı sürerken
     * Chromecast oturumunu paralel başlatır; böylece load komutu 5-8 sn beklemez.
     */
    fun preConnect(device: CastDevice) {
        if (device.protocol != CastProtocol.GOOGLE_CAST) return
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            runCatching {
                ensureInitialized()
                val ctx = castContext ?: return@runCatching
                val router = mediaRouter ?: return@runCatching
                val route = router.routes.firstOrNull { it.id == device.castRouteId || it.id == device.id }
                    ?: return@runCatching
                if (route.isSelected && ctx.sessionManager.currentCastSession?.isConnected == true) {
                    return@runCatching
                }
                if (pendingSessionDeferred == null || pendingSessionDeferred?.isCompleted == true) {
                    val deferred = CompletableDeferred<CastSession?>()
                    pendingSessionDeferred = deferred
                    router.selectRoute(route)
                }
            }
        }
    }

    suspend fun castMedia(
        device: CastDevice,
        streamUrl: String,
        title: String,
        mimeType: String,
        subtitleUrl: String?,
        subtitleLanguage: String,
        subtitleLabel: String,
        startPositionMs: Long,
        hlsIsFmp4: Boolean = false,
        durationMs: Long = 0L
    ): Result<Unit> = withContext(Dispatchers.Main.immediate) {
        ensureInitialized()
        val ctx = castContext
            ?: return@withContext Result.failure(IllegalStateException("Google Cast bu cihazda kullanılamıyor"))
        val router = mediaRouter
            ?: return@withContext Result.failure(IllegalStateException("MediaRouter başlatılamadı"))

        val route = router.routes.firstOrNull { it.id == device.castRouteId || it.id == device.id }
            ?: return@withContext Result.failure(IllegalStateException("Cast cihazı artık ağda görünmüyor"))

        val session: CastSession? = if (route.isSelected && ctx.sessionManager.currentCastSession?.isConnected == true) {
            ctx.sessionManager.currentCastSession
        } else {
            val activeDeferred = pendingSessionDeferred
            if (activeDeferred != null && route.isSelected && !activeDeferred.isCompleted) {
                withTimeoutOrNull(12_000L) { activeDeferred.await() }
            } else {
                pendingSessionDeferred?.cancel()
                val deferred = CompletableDeferred<CastSession?>()
                pendingSessionDeferred = deferred
                router.selectRoute(route)
                withTimeoutOrNull(12_000L) { deferred.await() }
            }
        }

        if (session == null || !session.isConnected) {
            pendingSessionDeferred = null
            return@withContext Result.failure(IllegalStateException("Google Cast cihazına bağlanılamadı"))
        }

        val remoteClient = session.remoteMediaClient
            ?: return@withContext Result.failure(IllegalStateException("RemoteMediaClient hazır değil"))
        remoteClient.unregisterCallback(remoteMediaCallback)
        remoteClient.registerCallback(remoteMediaCallback)

        val loadRequest = buildLoadRequest(
            streamUrl = streamUrl,
            title = title,
            mimeType = mimeType,
            subtitleUrl = subtitleUrl,
            subtitleLanguage = subtitleLanguage,
            subtitleLabel = subtitleLabel,
            startPositionMs = startPositionMs,
            hlsIsFmp4 = hlsIsFmp4,
            durationMs = durationMs
        )

        val isLocalProxy = streamUrl.contains("/media") || streamUrl.contains("/remux/") || streamUrl.contains("/hls-proxy")
        val isHlsMime = mimeType.equals("application/x-mpegURL", ignoreCase = true) || mimeType.contains("mpegurl", ignoreCase = true)
        val hlsFmtTag = if (isHlsMime) " hlsFormat=${if (hlsIsFmp4) "FMP4" else "TS"}" else ""
        CastDiagLogger.log(
            "CAST",
            "load -> device=${device.name} mode=${if (isLocalProxy) "PROXY" else "DIRECT"} mime=$mimeType$hlsFmtTag streamType=BUFFERED startMs=$startPositionMs url=${CastDiagLogger.maskUrl(streamUrl)}"
        )
        val myLoadGen = loadGeneration.incrementAndGet()
        loadingContentId = streamUrl
        idleErrorDuringLoad = false
        ignoreIdleErrorUntilLoad = true
        val loadDeferred = CompletableDeferred<Result<Unit>>()
        remoteClient.load(loadRequest).setResultCallback { result ->
            if (loadGeneration.get() == myLoadGen) {
                ignoreIdleErrorUntilLoad = false
            }
            if (result.status.isSuccess) {
                if (idleErrorDuringLoad && loadGeneration.get() == myLoadGen) {
                    Log.w("GoogleCastBridge", "Receiver reported IDLE_REASON_ERROR during load for content=$streamUrl")
                    loadDeferred.complete(
                        Result.failure(IllegalStateException("Chromecast medya akışını oynatamadı"))
                    )
                } else {
                    loadDeferred.complete(Result.success(Unit))
                }
            } else {
                val msg = result.status.statusMessage?.takeIf { it.isNotBlank() } ?: "Medya yüklenemedi"
                Log.w("GoogleCastBridge", "Cast load failed (${result.status.statusCode}): $msg")
                CastDiagLogger.log("CAST", "load FAILED code=${result.status.statusCode} msg=$msg mime=$mimeType url=${CastDiagLogger.maskUrl(streamUrl)}")
                loadDeferred.complete(
                    Result.failure(
                        IllegalStateException("Google Cast medya hatası (${result.status.statusCode}): $msg")
                    )
                )
            }
        }

        val loadResult = withTimeoutOrNull(16_000L) { loadDeferred.await() }
        if (loadGeneration.get() == myLoadGen) {
            ignoreIdleErrorUntilLoad = false
        }
        loadResult ?: Result.failure(IllegalStateException("Google Cast medya yükleme zaman aşımı"))
    }

    /**
     * Aktif Cast oturumunda altyazı değişikliği sonrası medyayı mevcut konumdan yeniden yükler.
     */
    fun reloadMediaWithSubtitle(
        streamUrl: String,
        title: String,
        mimeType: String,
        subtitleUrl: String?,
        subtitleLanguage: String,
        subtitleLabel: String,
        currentPosMs: Long,
        durationMs: Long = 0L
    ) {
        mainHandler.post {
            val client = currentRemoteMediaClient() ?: return@post
            val loadRequest = buildLoadRequest(
                streamUrl = streamUrl,
                title = title,
                mimeType = mimeType,
                subtitleUrl = subtitleUrl,
                subtitleLanguage = subtitleLanguage,
                subtitleLabel = subtitleLabel,
                startPositionMs = currentPosMs,
                durationMs = durationMs
            )
            val myLoadGen = loadGeneration.incrementAndGet()
            loadingContentId = streamUrl
            idleErrorDuringLoad = false
            ignoreIdleErrorUntilLoad = true
            CastDiagLogger.log(
                "SUB",
                "reloadWithSubtitle startMs=$currentPosMs sub=${CastDiagLogger.maskUrl(subtitleUrl)} label=$subtitleLabel"
            )
            client.load(loadRequest).setResultCallback { result ->
                if (loadGeneration.get() == myLoadGen) {
                    ignoreIdleErrorUntilLoad = false
                }
                if (!result.status.isSuccess) {
                    CastDiagLogger.log(
                        "SUB",
                        "reloadWithSubtitle FAILED code=${result.status.statusCode} msg=${result.status.statusMessage}"
                    )
                }
            }
        }
    }

    fun play() {
        mainHandler.post { currentRemoteMediaClient()?.play() }
    }

    fun pause() {
        mainHandler.post { currentRemoteMediaClient()?.pause() }
    }

    fun seekTo(positionMs: Long) {
        mainHandler.post {
            val options = MediaSeekOptions.Builder()
                .setPosition(positionMs.coerceAtLeast(0L))
                .build()
            currentRemoteMediaClient()?.seek(options)
        }
    }

    fun setPlaybackRate(rate: Float) {
        mainHandler.post {
            currentRemoteMediaClient()?.setPlaybackRate(rate.toDouble().coerceIn(0.5, 2.0))
        }
    }

    fun setActiveAudioTrack(trackId: Long) {
        mainHandler.post {
            val client = currentRemoteMediaClient() ?: return@post
            val tracks = client.mediaInfo?.mediaTracks.orEmpty()
            val audioIds = tracks.filter { it.type == MediaTrack.TYPE_AUDIO }.map { it.id }.toSet()
            val preserved = client.mediaStatus?.activeTrackIds
                ?.filter { !audioIds.contains(it) }
                .orEmpty()
            val updated = (preserved + trackId).distinct().toLongArray()
            client.setActiveMediaTracks(updated)
        }
    }

    fun hasMediaTrack(trackId: Long): Boolean {
        val tracks = currentRemoteMediaClient()?.mediaInfo?.mediaTracks ?: return false
        return tracks.any { it.id == trackId }
    }

    fun findAudioTrackId(requestedId: Long, fallbackIndex: Int, language: String?): Long? {
        val audioTracks = currentRemoteMediaClient()?.mediaInfo?.mediaTracks
            ?.filter { it.type == MediaTrack.TYPE_AUDIO }
            ?: return null
        if (audioTracks.isEmpty()) return null
        audioTracks.firstOrNull { it.id == requestedId }?.let { return it.id }
        if (!language.isNullOrBlank()) {
            audioTracks.firstOrNull { it.language.equals(language, ignoreCase = true) }?.let { return it.id }
        }
        return audioTracks.getOrNull(fallbackIndex)?.id
    }

    fun setActiveSubtitleTrack(trackId: Long?) {
        if (trackId == null) {
            setSubtitleEnabled(false)
        } else {
            setSubtitleEnabled(true, trackId)
        }
    }

    fun setSubtitleEnabled(enabled: Boolean, trackId: Long = 1L) {
        mainHandler.post {
            val client = currentRemoteMediaClient() ?: return@post
            val tracks = client.mediaInfo?.mediaTracks.orEmpty()
            val textIds = tracks.filter { it.type == MediaTrack.TYPE_TEXT }.map { it.id }.toSet()
            val preserved = client.mediaStatus?.activeTrackIds
                ?.filter { !textIds.contains(it) }
                .orEmpty()
            val updated = if (enabled) {
                (preserved + trackId).distinct().toLongArray()
            } else {
                preserved.toLongArray()
            }
            client.setActiveMediaTracks(updated)
        }
    }

    fun setVolume(volume0to1: Float) {
        mainHandler.post {
            val session = castContext?.sessionManager?.currentCastSession ?: return@post
            runCatching { session.volume = volume0to1.toDouble().coerceIn(0.0, 1.0) }
        }
    }

    fun stop() {
        mainHandler.post {
            runCatching { currentRemoteMediaClient()?.stop() }
            runCatching { castContext?.sessionManager?.endCurrentSession(true) }
            runCatching { mediaRouter?.unselect(MediaRouter.UNSELECT_REASON_STOPPED) }
        }
    }

    fun getPositionAndDuration(): Pair<Long, Long>? {
        val client = currentRemoteMediaClient() ?: return null
        return client.approximateStreamPosition.coerceAtLeast(0L) to
            client.streamDuration.coerceAtLeast(0L)
    }

    fun isPlaying(): Boolean = currentRemoteMediaClient()?.isPlaying == true

    fun release() {
        stopDiscovery()
        callbacks = null
        mainHandler.post {
            runCatching {
                currentRemoteMediaClient()?.unregisterCallback(remoteMediaCallback)
                castContext?.sessionManager?.removeSessionManagerListener(
                    sessionListener,
                    CastSession::class.java
                )
            }
        }
    }

    private fun buildLoadRequest(
        streamUrl: String,
        title: String,
        mimeType: String,
        subtitleUrl: String?,
        subtitleLanguage: String,
        subtitleLabel: String,
        startPositionMs: Long,
        hlsIsFmp4: Boolean = false,
        durationMs: Long = 0L
    ): MediaLoadRequestData {
        val metadata = MediaMetadata(MediaMetadata.MEDIA_TYPE_MOVIE).apply {
            putString(MediaMetadata.KEY_TITLE, title)
        }

        val tracks = if (!subtitleUrl.isNullOrBlank()) {
            val safeLang = subtitleLanguage.trim().ifBlank { "und" }
            val safeLabel = subtitleLabel.trim().ifBlank { "Altyazı" }
            val vttTrack = MediaTrack.Builder(1L, MediaTrack.TYPE_TEXT)
                .setSubtype(MediaTrack.SUBTYPE_SUBTITLES)
                .setContentId(subtitleUrl)
                .setContentType("text/vtt")
                .setLanguage(safeLang)
                .setName(safeLabel)
                .build()
            listOf(vttTrack)
        } else {
            emptyList()
        }

        val mediaInfoBuilder = MediaInfo.Builder(streamUrl)
            .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
            .setContentType(mimeType)
            .setMetadata(metadata)

        if (durationMs > 0L) {
            mediaInfoBuilder.setStreamDuration(durationMs)
        }

        if (mimeType.equals("application/x-mpegURL", ignoreCase = true) ||
            mimeType.contains("mpegurl", ignoreCase = true)
        ) {
            if (hlsIsFmp4) {
                mediaInfoBuilder.setHlsSegmentFormat(HlsSegmentFormat.FMP4)
                mediaInfoBuilder.setHlsVideoSegmentFormat(HlsVideoSegmentFormat.FMP4)
            } else {
                mediaInfoBuilder.setHlsSegmentFormat(HlsSegmentFormat.TS)
                mediaInfoBuilder.setHlsVideoSegmentFormat(HlsVideoSegmentFormat.MPEG2_TS)
            }
        }

        if (tracks.isNotEmpty()) {
            mediaInfoBuilder.setMediaTracks(tracks)
        }

        val loadBuilder = MediaLoadRequestData.Builder()
            .setMediaInfo(mediaInfoBuilder.build())
            .setAutoplay(true)
            .setCurrentTime(startPositionMs.coerceAtLeast(0L))

        if (tracks.isNotEmpty()) {
            loadBuilder.setActiveTrackIds(longArrayOf(1L))
        }

        return loadBuilder.build()
    }

    @Suppress("DEPRECATION")
    private fun ensureInitialized() {
        if (castContext == null) {
            castContext = runCatching { CastContext.getSharedInstance(appContext) }.getOrNull()
            castContext?.sessionManager?.addSessionManagerListener(
                sessionListener,
                CastSession::class.java
            )
            selector = castContext?.mergedSelector
        }
        if (mediaRouter == null) {
            mediaRouter = runCatching { MediaRouter.getInstance(appContext) }.getOrNull()
        }
    }

    private fun refreshRoutes(router: MediaRouter) {
        val sel = selector ?: return
        val deduped = LinkedHashMap<String, CastDevice>()
        val matching = router.routes.filter { !it.isDefault && it.matchesSelector(sel) }
        for (route in matching) {
            val sdkDev = runCatching {
                com.google.android.gms.cast.CastDevice.getFromBundle(route.extras)
            }.getOrNull()
            val name = route.name.orEmpty().ifBlank { "Chromecast" }
            val dedupKey = sdkDev?.deviceId?.takeIf { it.isNotBlank() }
                ?: name.lowercase(java.util.Locale.US)
            val candidate = CastDevice(
                id = route.id,
                name = name,
                protocol = CastProtocol.GOOGLE_CAST,
                address = sdkDev?.inetAddress?.hostAddress ?: route.id,
                modelName = route.description,
                castRouteId = route.id
            )
            val existing = deduped[dedupKey]
            if (existing == null || route.isSelected) {
                deduped[dedupKey] = candidate
            }
        }
        _devices.value = deduped.values.toList()
    }

    private fun currentRemoteMediaClient(): RemoteMediaClient? {
        return castContext?.sessionManager?.currentCastSession?.remoteMediaClient
    }
}
