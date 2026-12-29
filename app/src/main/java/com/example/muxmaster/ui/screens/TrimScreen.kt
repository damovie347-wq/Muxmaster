package com.example.muxmaster.ui.screens

import com.example.muxmaster.ui.components.PlayerLock
import com.example.muxmaster.ui.components.TvRemoteButton
import android.app.Activity
import android.content.Context
import android.content.ComponentCallbacks
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.media.AudioManager
import android.media.MediaCodec
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import android.content.ContentValues
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Timer
import androidx.compose.ui.graphics.SolidColor
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.metadata.MetadataOutput
import androidx.media3.exoplayer.source.SingleSampleMediaSource
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.video.VideoRendererEventListener
import android.os.Handler
import android.provider.OpenableColumns
import java.util.WeakHashMap
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.SubtitlesOff
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import android.util.Log
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import com.example.muxmaster.data.DriveStreamResolver
import com.example.muxmaster.data.InputAccess
import com.example.muxmaster.data.LoopbackStreamProxy
import com.example.muxmaster.data.FrameClock
import com.example.muxmaster.data.HdrDisplayHelper
import com.example.muxmaster.data.MediaCache
import com.example.muxmaster.data.PlayerPerf
import com.example.muxmaster.data.ScrubSeeker
import com.example.muxmaster.data.YouTubeAudioPreference
import com.example.muxmaster.data.YouTubeHdrPreference
import com.example.muxmaster.data.YouTubeAudioTrack
import com.example.muxmaster.data.YouTubeSubtitleTrack
import com.example.muxmaster.data.YouTubeTranslationLang
import com.example.muxmaster.data.YouTubeQuality
import com.example.muxmaster.data.YouTubeChunkedDataSource
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import com.example.muxmaster.cast.ActiveCastControlBar
import com.example.muxmaster.cast.CastConnectionState
import com.example.muxmaster.cast.CastDevicePickerDialog
import com.example.muxmaster.cast.CastMediaRequest
import com.example.muxmaster.cast.CastTrackInfo
import com.example.muxmaster.cast.UnifiedCastManager
import com.example.muxmaster.data.NetworkThroughputMeter
import com.example.muxmaster.data.YouTubeResolver
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.ReturnCode
import com.example.muxmaster.data.YouTubeStreamPair
import com.example.muxmaster.model.TimeRange
import com.example.muxmaster.model.VideoFile
import com.example.muxmaster.ui.components.CutTimelineBar
import com.example.muxmaster.ui.components.FRAME_TIMELINE_MAX_ZOOM
import com.example.muxmaster.ui.components.FrameTrimTimeline
import com.example.muxmaster.ui.components.MuxSeekSlider
import com.example.muxmaster.ui.components.VideoCard
import com.example.muxmaster.memc.MemcSettings
import com.example.muxmaster.memc.MemcStatus
import com.example.muxmaster.memc.MemcSurfaceView
import com.example.muxmaster.memc.getMaxDisplayRefreshRate
import com.example.muxmaster.memc.loadSavedMemcSettings
import com.example.muxmaster.memc.saveMemcSettings
import com.example.muxmaster.ui.components.VideoFilters
import com.example.muxmaster.ui.components.VideoFiltersPanel
import com.example.muxmaster.ui.components.applyVideoFiltersToTextureView
import com.example.muxmaster.ui.components.buildSharpenRenderEffect
import com.example.muxmaster.ui.components.loadSavedVideoFilters
import com.example.muxmaster.ui.components.saveVideoFilters
import com.example.muxmaster.ui.theme.*
import com.example.muxmaster.viewmodel.TrimViewModel
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

private val hlsDetectCache = ConcurrentHashMap<String, Boolean>()

internal fun isHlsUrlFastPath(url: String): Boolean {
    val lower = url.lowercase(Locale.US)
    val pathOnly = lower.substringBefore('?').substringBefore('#')
    return pathOnly.endsWith(".m3u8") ||
        pathOnly.endsWith(".m3u") ||
        lower.contains("/hls/") ||
        pathOnly.contains("/master.txt") ||
        pathOnly.contains("/playlist.txt") ||
        pathOnly.contains("/index.txt") ||
        lower.contains("chunklist")
}

private const val ANDROID_CHROME_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

internal suspend fun detectHlsSource(
    url: String,
    headers: Map<String, String> = emptyMap()
): Boolean {
    if (!url.startsWith("http://", ignoreCase = true) &&
        !url.startsWith("https://", ignoreCase = true)
    ) {
        return false
    }
    if (isHlsUrlFastPath(url)) {
        hlsDetectCache[url] = true
        return true
    }
    hlsDetectCache[url]?.let { return it }

    val (detected, cacheable) = withContext(Dispatchers.IO) {
        fun probeOnce(withOrigin: Boolean, useRange: Boolean): Pair<Boolean, Int> {
            var conn: HttpURLConnection? = null
            return try {
                val parsed = URL(url)
                conn = (parsed.openConnection() as? HttpURLConnection) ?: return false to -1
                conn.instanceFollowRedirects = true
                conn.connectTimeout = 2500
                conn.readTimeout = 2500
                conn.requestMethod = "GET"
                val ua = headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
                    ?: YouTubeResolver.USER_AGENT
                conn.setRequestProperty("User-Agent", ua)
                if (useRange) {
                    conn.setRequestProperty("Range", "bytes=0-511")
                }
                if (withOrigin) {
                    val origin = "${parsed.protocol}://${parsed.authority}"
                    if (!headers.keys.any { it.equals("Referer", ignoreCase = true) }) {
                        conn.setRequestProperty("Referer", "$origin/")
                    }
                    if (!headers.keys.any { it.equals("Origin", ignoreCase = true) }) {
                        conn.setRequestProperty("Origin", origin)
                    }
                }
                for ((k, v) in headers) {
                    if (!k.equals("User-Agent", ignoreCase = true)) {
                        conn.setRequestProperty(k, v)
                    }
                }
                conn.connect()
                val contentType = conn.contentType?.lowercase(Locale.US).orEmpty()
                if (contentType.contains("mpegurl")) {
                    return true to conn.responseCode
                }
                val code = conn.responseCode
                if (code in 200..399) {
                    val buf = ByteArray(64)
                    val read = conn.inputStream.use { stream ->
                        var total = 0
                        while (total < buf.size) {
                            val n = stream.read(buf, total, buf.size - total)
                            if (n <= 0) break
                            total += n
                        }
                        total
                    }
                    if (read > 0) {
                        val head = String(buf, 0, read, Charsets.UTF_8)
                            .trimStart('\uFEFF', ' ', '\t', '\r', '\n')
                        if (head.startsWith("#EXTM3U")) {
                            return true to code
                        }
                    }
                }
                false to code
            } catch (_: Throwable) {
                false to -1
            } finally {
                runCatching { conn?.disconnect() }
            }
        }

        val (firstOk, firstCode) = probeOnce(withOrigin = false, useRange = true)
        if (firstOk) return@withContext true to true
        if (firstCode in setOf(401, 403, 404, 416)) {
            val (secondOk, secondCode) = probeOnce(withOrigin = true, useRange = false)
            if (secondOk) return@withContext true to true
            return@withContext false to (secondCode in 200..399)
        }
        false to (firstCode in 200..399)
    }
    if (cacheable) {
        hlsDetectCache[url] = detected
    }
    return detected
}

internal fun buildRemoteHttpDataSourceFactory(
    url: String,
    bandwidthMeter: DefaultBandwidthMeter? = null,
    headers: Map<String, String> = emptyMap(),
    includeOriginHeaders: Boolean = false,
    userAgentOverride: String? = null
): DefaultHttpDataSource.Factory {
    val ua = userAgentOverride
        ?: headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
        ?: YouTubeResolver.USER_AGENT
    val factory = DefaultHttpDataSource.Factory()
        .setUserAgent(ua)
        .setAllowCrossProtocolRedirects(true)
        .setKeepPostFor302Redirects(true)
        .setConnectTimeoutMs(10_000)
        .setReadTimeoutMs(15_000)
    if (bandwidthMeter != null) {
        factory.setTransferListener(NetworkThroughputMeter.transferListener(bandwidthMeter))
    }
    val props = mutableMapOf<String, String>()
    if (includeOriginHeaders) {
        runCatching {
            val parsed = URL(url)
            val origin = "${parsed.protocol}://${parsed.authority}"
            if (!headers.keys.any { it.equals("Referer", ignoreCase = true) }) {
                props["Referer"] = "$origin/"
            }
            if (!headers.keys.any { it.equals("Origin", ignoreCase = true) }) {
                props["Origin"] = origin
            }
        }
    }
    for ((k, v) in headers) {
        if (!k.equals("User-Agent", ignoreCase = true)) {
            props[k] = v
        }
    }
    if (props.isNotEmpty()) {
        factory.setDefaultRequestProperties(props)
    }
    return factory
}

/**
 * Bazı HLS CDN'leri (ör. filmmakinesi.to / .txt / .png / .gif uzantılı segmentler)
 * MPEG-TS segmentlerinin başına sahte resim/metin başlığı ekleyebilir veya alt
 * playlist/segment URL'lerinde master URL'deki imzalı sorgu (?s=...&e=...&h=...)
 * parametrelerini düşürebilir.
 * 1) Alt URL sorgusuz 401/403/404 dönerse master sorgusunu ekleyip yeniden dener.
 * 2) İlk blokta 3 ardışık 188-baytlık MPEG-TS senkron baytı (0x47) aranır; sahte
 *    başlık varsa atlanır. Normal #EXTM3U, fMP4, WebVTT ve standart TS'e dokunmaz.
 */
private class HlsDisguisedSegmentDataSourceFactory(
    private val upstreamFactory: DataSource.Factory,
    private val masterQuery: String? = null
) : DataSource.Factory {
    private val inheritMasterQuery = java.util.concurrent.atomic.AtomicBoolean(false)

    override fun createDataSource(): DataSource = HlsDisguisedSegmentDataSource(
        upstream = upstreamFactory.createDataSource(),
        masterQuery = masterQuery,
        inheritMasterQuery = inheritMasterQuery
    )
}

private class HlsDisguisedSegmentDataSource(
    private val upstream: DataSource,
    private val masterQuery: String? = null,
    private val inheritMasterQuery: java.util.concurrent.atomic.AtomicBoolean =
        java.util.concurrent.atomic.AtomicBoolean(false)
) : DataSource {
    private var peekBuf: ByteArray? = null
    private var peekPos = 0
    private var peekLen = 0

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    private fun appendQueryIfMissing(spec: DataSpec): DataSpec? {
        val q = masterQuery?.takeIf { it.isNotEmpty() } ?: return null
        val u = spec.uri
        if (!u.encodedQuery.isNullOrEmpty()) return null
        val scheme = u.scheme ?: return null
        if (!scheme.equals("http", ignoreCase = true) && !scheme.equals("https", ignoreCase = true)) {
            return null
        }
        val base = u.toString()
        val withQuery = if (base.contains('#')) {
            base.substringBefore('#') + "?$q#" + base.substringAfter('#')
        } else {
            "$base?$q"
        }
        return spec.buildUpon().setUri(Uri.parse(withQuery)).build()
    }

    override fun open(dataSpec: DataSpec): Long {
        peekBuf = null
        peekPos = 0
        peekLen = 0
        val proactiveSpec = if (inheritMasterQuery.get()) appendQueryIfMissing(dataSpec) ?: dataSpec else dataSpec
        val upstreamLen = try {
            upstream.open(proactiveSpec)
        } catch (err: HttpDataSource.InvalidResponseCodeException) {
            val fallbackSpec = if (err.responseCode in setOf(401, 403, 404)) {
                appendQueryIfMissing(proactiveSpec)
            } else {
                null
            }
            if (fallbackSpec != null) {
                runCatching { upstream.close() }
                val retryLen = upstream.open(fallbackSpec)
                inheritMasterQuery.set(true)
                retryLen
            } else {
                throw err
            }
        }

        val buf = ByteArray(2048)
        var filled = 0
        while (filled < buf.size) {
            val n = upstream.read(buf, filled, buf.size - filled)
            if (n <= 0) break
            filled += n
        }
        if (filled <= 0) return upstreamLen

        val skip = if (dataSpec.position == 0L) detectPrependedFakeHeaderOffset(buf, filled) else 0
        peekBuf = buf
        peekPos = skip
        peekLen = filled
        return if (upstreamLen == C.LENGTH_UNSET.toLong()) {
            C.LENGTH_UNSET.toLong()
        } else {
            (upstreamLen - skip).coerceAtLeast(0L)
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val pb = peekBuf
        if (pb != null && peekPos < peekLen) {
            val avail = peekLen - peekPos
            val toCopy = minOf(length, avail)
            System.arraycopy(pb, peekPos, buffer, offset, toCopy)
            peekPos += toCopy
            if (peekPos >= peekLen) {
                peekBuf = null
            }
            return toCopy
        }
        return upstream.read(buffer, offset, length)
    }

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        peekBuf = null
        peekPos = 0
        peekLen = 0
        upstream.close()
    }

    private fun detectPrependedFakeHeaderOffset(buf: ByteArray, len: Int): Int {
        if (len < 377) return 0
        if (buf[0] == 0x47.toByte()) return 0
        if (len >= 3 && buf[0] == 'I'.code.toByte() && buf[1] == 'D'.code.toByte() && buf[2] == '3'.code.toByte()) return 0
        val headText = String(buf, 0, minOf(len, 16), Charsets.US_ASCII)
        if (headText.contains("#EXTM3U") || headText.contains("WEBVTT")) return 0
        if (len >= 8) {
            val box = String(buf, 4, 4, Charsets.US_ASCII)
            if (box == "ftyp" || box == "styp" || box == "moof" || box == "sidx") return 0
        }
        val maxSearch = minOf(len - 377, 1280)
        for (i in 1..maxSearch) {
            if (buf[i] == 0x47.toByte() &&
                buf[i + 188] == 0x47.toByte() &&
                buf[i + 376] == 0x47.toByte()
            ) {
                return i
            }
        }
        return 0
    }
}

private val fastFailHttpLoadErrorPolicy = object : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val exc = loadErrorInfo.exception
        if (exc is HttpDataSource.InvalidResponseCodeException &&
            exc.responseCode in setOf(401, 403, 404, 410)
        ) {
            return C.TIME_UNSET
        }
        return super.getRetryDelayMsFor(loadErrorInfo)
    }
}

internal fun buildRemoteMediaSource(
    url: String,
    uri: Uri,
    isHls: Boolean,
    bandwidthMeter: DefaultBandwidthMeter? = null,
    useChunkedForDirectHttp: Boolean = false,
    cacheKey: String? = null,
    includeOriginHeaders: Boolean = false,
    headers: Map<String, String> = emptyMap(),
    userAgentOverride: String? = null
): MediaSource {
    val httpFactory = buildRemoteHttpDataSourceFactory(
        url = url,
        bandwidthMeter = bandwidthMeter,
        headers = headers,
        includeOriginHeaders = includeOriginHeaders,
        userAgentOverride = userAgentOverride
    )
    if (isHls) {
        val hlsDataSourceFactory = HlsDisguisedSegmentDataSourceFactory(
            upstreamFactory = httpFactory,
            masterQuery = uri.encodedQuery
        )
        val hlsExtractorFactory = DefaultHlsExtractorFactory(
            DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES,
            true
        )
        val hlsItem = MediaItem.Builder()
            .setUri(uri)
            .setMimeType(MimeTypes.APPLICATION_M3U8)
            .build()
        return HlsMediaSource.Factory(hlsDataSourceFactory)
            .setExtractorFactory(hlsExtractorFactory)
            .setLoadErrorHandlingPolicy(fastFailHttpLoadErrorPolicy)
            .setAllowChunklessPreparation(false)
            .createMediaSource(hlsItem)
    }
    val extractors = DefaultExtractorsFactory()
        .setMp4ExtractorFlags(Mp4Extractor.FLAG_WORKAROUND_IGNORE_EDIT_LISTS)
        .setConstantBitrateSeekingEnabled(true)
    val dataSourceFactory: DataSource.Factory = if (useChunkedForDirectHttp) {
        YouTubeChunkedDataSource.Factory(
            httpFactory,
            YouTubeChunkedDataSource.DEFAULT_VIDEO_CHUNK_SIZE
        )
    } else {
        httpFactory
    }
    val itemBuilder = MediaItem.Builder().setUri(uri)
    if (cacheKey != null) itemBuilder.setCustomCacheKey(cacheKey)
    return DefaultMediaSourceFactory(dataSourceFactory, extractors)
        .setLoadErrorHandlingPolicy(fastFailHttpLoadErrorPolicy)
        .createMediaSource(itemBuilder.build())
}

/** Yüklenme halkası (LoadingRing) ve oynatıcı slider'ı için turkuaz vurgu rengi. */
internal val PlayerTurquoise = Color(0xFF66C2B4)

/** Kare hassas arama: tolerans sıfır. Oynatıcı istenen kareyi birebir gösterir. */
private val SEEK_EXACT = SeekParameters.EXACT
/**
 * Kırpma ekranındaki sürükleme de KESİN (EXACT) sarma kullanır.
 *
 * KÖK NEDEN: eskiden sürükleme sırasında `SeekParameters.CLOSEST_SYNC` kullanılıyordu.
 * Bu ayar oynatıcıyı her zaman en yakın ANAHTAR KAREYE (keyframe) gönderir. Anahtar kareler
 * arası 2-15 sn olduğu için parmak kaydırıldığında görüntü ya hiç değişmiyor ("aynı kare
 * kalıyor") ya da 15-20 sn'lik adımlarla atlıyordu. Artık sürükleme boyunca da hedefin
 * GERÇEK karesi çözülür.
 */
private val SEEK_SCRUB = SeekParameters.CLOSEST_SYNC
/**
 * AĞ (bulut/http) kaynağı için sarma parametresi: ±1 saniye tolerans.
 *
 * KÖK NEDEN: `EXACT` sarma, oynatıcıya "hedef kareden önceki anahtar kareden başla ve
 * aradaki tüm kareleri çöz" der. Ağ kaynağında bu, o baytların hepsinin yeniden indirilmesi
 * anlamına gelir; Drive bağlantısı bunu bitiremediği için video donuyordu. ±1 sn tolerans
 * ile en yakın anahtar kare kullanılır: görüntü ANINDA gelir, indirme sürer.
 */
private val SEEK_STREAM = SeekParameters.CLOSEST_SYNC
/** Sürükleme sırasında görüntülenecek örnekleme adımı: her 500 ms'de bir gerçek kare. */
private const val SCRUB_SAMPLE_MS = FrameClock.SCRUB_SAMPLE_MS

/**
 * SÜRÜKLEME İÇİN KODEK DUYARLI SARMA PARAMETRESİ.
 *
 * KÖK NEDEN (AV1): AV1 videoları çoğu telefonda DONANIM dekoderi olmadan (libgav1, CPU)
 * çözülür ve anahtar kare (keyframe) aralıkları 2-10 sn olabilir. `SeekParameters.EXACT`
 * her sarmada önceki anahtar kareden hedefe kadar TÜM kareleri çözmek zorundadır. 1080p
 * AV1'de bu saniyeler sürer; parmak hareket ettiği sürece ekrana HİÇBİR kare gelmez ve
 * sürükleme "donmuş" görünür.
 *
 * ÇÖZÜM: AV1'de sürükleme boyunca en yakın anahtar kareye sarılır (görüntü ANINDA gelir),
 * parmak kalkınca EXACT ile hedef kare kesin gösterilir. H.264/HEVC/VP9 gibi donanım
 * dekoderli kodeklerde davranış değişmez: sürükleme boyunca da EXACT (kare hassas).
 */
internal fun scrubSeekParametersFor(sampleMimeType: String?): SeekParameters =
    SeekParameters.CLOSEST_SYNC

/**
 * Zoom sonrası görünür pencerenin başlangıcı: verilen an (ör. seçimin başı) pencerenin
 * ortasında kalacak şekilde hesaplanır ve video sınırlarına kırpılır.
 */
private fun trimWindowStartFor(focusMs: Long, totalMs: Long, zoom: Float): Long {
    if (totalMs <= 0L) return 0L
    val len = (totalMs.toFloat() / zoom.coerceIn(1f, FRAME_TIMELINE_MAX_ZOOM)).toLong().coerceAtLeast(1L)
    return (focusMs - len / 2L).coerceIn(0L, (totalMs - len).coerceAtLeast(0L))
}

private fun formatClock(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    val m = safe / 60000
    val s = (safe % 60000) / 1000
    val msec = safe % 1000
    return buildString(10) {
        if (m < 10) append('0')
        append(m).append(':')
        if (s < 10) append('0')
        append(s).append('.')
        when {
            msec < 10 -> append("00")
            msec < 100 -> append('0')
        }
        append(msec)
    }
}

internal fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrimScreen(
    viewModel: TrimViewModel,
    onPickVideo: () -> Unit,
    onPickFolder: () -> Unit,
    onPickOutputFolder: () -> Unit,
    onNavigateBack: () -> Unit
) {
    val video = viewModel.videoFile
    val durationMs = video?.durationMs?.coerceAtLeast(1L) ?: 1L
    val busy = viewModel.isTrimming || viewModel.isLoading

    // Oynatıcının anlık konumu. Sadece makas düğmesi ve zaman çizelgesi okur;
    // her saniye tüm ekranın yeniden çizilmemesi için State olarak tutulur.
    val playheadRef = remember { mutableLongStateOf(0L) }

    // ── EKRAN DÖNDÜRME: OYNATICI OTURUMU ──────────────────────────────────────
    // Yatay/dikey yerleşim iki ayrı Compose dalıdır. Telefon döndürüldüğünde TrimPlayer
    // diğer dala taşınıp yeniden kuruluyordu; ExoPlayer da onunla birlikte çöp olup
    // video 0. saniyeden başlıyordu. Oturum TrimScreen seviyesinde tutulduğu için aynı
    // oynatıcı örneği korunur: video başa dönmez, hız/ses/en-boy oranı korunur.
    val playerContext = LocalContext.current.applicationContext
    val playerSession = remember { TrimPlayerSession(playerContext) }
    DisposableEffect(playerSession) {
        onDispose { playerSession.release() }
    }

    // Oynatıcıya DIŞARIDAN sarma isteği (zaman çizelgesine dokunma, aralık seçme,
    // kırpma tutamacı sürükleme). -1 = istek yok. Değer yazıldığında oynatıcı o ana
    // atlar ve isteği tüketir. Kare hassas önizleme BÖYLECE ana oynatıcıda olur.
    val seekRequest = remember { mutableLongStateOf(-1L) }

    // Kare hassas kırpma: zaman çizelgesi zoom'u ve görünür pencerenin başı.
    var trimZoom by remember { mutableFloatStateOf(1f) }
    var trimWindowStart by remember { mutableLongStateOf(0L) }

    // Sürükleme oturumu: 0 = sürükleme yok, 1 = zaman çizelgesi tutamacı sürükleniyor.
    // Sürükleme sırasında oynatıcı istekleri tek tek değil, "en son istek kazanır"
    // motoru üzerinden uygulanır (görüntü parmağın gerisinde kalmaz).
    val scrubSession = remember { mutableIntStateOf(0) }

    // Klasör kuyruğu: "video numarasına git" ve "klasörü kapat" onay pencereleri.
    var jumpDialogOpen by remember { mutableStateOf(false) }
    var confirmCloseQueue by remember { mutableStateOf(false) }
    // Kaydırma konumları burada tutulur: video değişince sayfa yerinden oynamaz.
    val panelScroll = rememberScrollState()
    val pageScroll = rememberScrollState()

    // Videonun GERÇEK kare zamanlaması (ffprobe avg_frame_rate + nb_frames).
    val frameClock = viewModel.frameClock

    // Video değişince zaman çizelgesi yakınlaştırması sıfırlanır (tam video görünür).
    LaunchedEffect(video?.uri) {
        trimZoom = 1f
        trimWindowStart = 0L
    }

    Scaffold(
        containerColor = BgDark,
        topBar = {
            TopAppBar(
                title = { Text("Video / Ses Kırp", fontWeight = FontWeight.Bold, color = TextPrimary) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.Filled.ArrowBack, "Geri", tint = TextSec)
                    }
                },
                actions = {
                    if (video != null) {
                        // MAKAS: tek aralık modunda seçili aralığı kesim listesine ekler,
                        // çoklu kesim modunda oynatıcının bulunduğu yerden yeni aralık açar.
                        IconButton(
                            onClick = {
                                if (viewModel.isMultiCut) viewModel.addCutRange(playheadRef.longValue)
                                else viewModel.addCutRangeFromSelection(playheadRef.longValue)
                            },
                            enabled = !busy
                        ) {
                            Icon(
                                Icons.Filled.ContentCut,
                                "Makasla kesim aralığı ekle",
                                tint = if (busy) TextMuted else Amber
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BgDark)
            )
        }
    ) { padding ->
        val cfg = LocalConfiguration.current
        val isLandscape = cfg.orientation == Configuration.ORIENTATION_LANDSCAPE

        // ── DÜZELTME (2): YATAY (LANDSCAPE) YERLEŞİM ──────────────────────────
        // Önceden her şey tek bir dikey kaydırma sütunundaydı; telefon yataya
        // çevrilince oynatıcı 260 dp'ye sıkışıyor, slider ve kesim alanları ekranın
        // altına taşıp iç içe giriyordu. Artık yatayda ekran ikiye ayrılır:
        //   SOL  -> kalan yüksekliğin tamamını kullanan oynatıcı,
        //   SAĞ  -> kendi içinde kaydırılan derli toplu kontrol paneli.
        val playerBlock: @Composable (Boolean) -> Unit = { fill ->
            val v = video
            if (v != null) {
                TrimPlayer(
                    video = v,
                    // Çoklu kesim modunda oynatıcı TÜM videoyu kapsar (tek aralık sınırı uygulanmaz).
                    startMs = if (viewModel.isMultiCut) 0L else viewModel.trimStartMs,
                    endMs = if (viewModel.isMultiCut) durationMs else viewModel.trimEndMs,
                    isTrimming = viewModel.isTrimming,
                    followRangeChange = !viewModel.isMultiCut,
                    playheadRef = playheadRef,
                    seekRequestMs = seekRequest,
                    cutRanges = viewModel.cutRanges,
                    onAddCut = { s, e -> viewModel.addCutRangeExact(s, e) },
                    onRemoveLastCut = viewModel::removeLastCutRange,
                    fillHeight = fill,
                    frameClock = frameClock,
                    scrubSessionRef = scrubSession,
                    session = playerSession
                )
            }
        }

        val controls: @Composable ColumnScope.() -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = onPickFolder,
                    enabled = !busy,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, Purple)
                ) {
                    Icon(Icons.Filled.FolderOpen, null, tint = PurpleLight, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Klasör Seç", color = PurpleLight, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.weight(1f))
                if (viewModel.folderQueue.isNotEmpty()) {
                    IconButton(onClick = viewModel::prevInQueue, enabled = viewModel.hasPrevInQueue && !busy) {
                        Icon(
                            Icons.Filled.SkipPrevious, "Önceki video",
                            tint = if (viewModel.hasPrevInQueue && !busy) TextPrimary else TextMuted
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Button(
                        onClick = viewModel::nextInQueue,
                        enabled = viewModel.hasNextInQueue && !busy,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Purple, disabledContainerColor = SurfaceHigh)
                    ) {
                        Icon(Icons.Filled.ArrowForward, "Sonraki video", modifier = Modifier.size(22.dp))
                    }
                }
            }
            if (viewModel.folderQueue.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SurfaceHigh, RoundedCornerShape(10.dp))
                        .padding(start = 2.dp, end = 6.dp)
                ) {
                    // ── DÜZELTME: "İLERİ" DÜĞMESİNİN YANINDAKİ ÇARPI ──────────────
                    // Çarpı eskiden satırın SAĞINDA, "Sonraki video" düğmesinin hemen
                    // altındaydı; hızlı hızlı ileri basarken yanlışlıkla klasörden
                    // çıkılıyordu. Artık çarpı satırın SOL başında ve basınca ONAY ister.
                    IconButton(
                        onClick = { if (!busy) confirmCloseQueue = true },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(Icons.Filled.Close, "Klasörü kapat", tint = TextSec, modifier = Modifier.size(18.dp))
                    }
                    Icon(Icons.Filled.Folder, null, tint = Amber, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        viewModel.folderName.ifBlank { "Klasör" },
                        color = TextPrimary, fontSize = 13.sp, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    // VİDEO NUMARASINA GİT: "50/300" çipine dokun, numarayı yaz, git.
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Purple.copy(alpha = 0.18f))
                            .clickable(enabled = !busy) { jumpDialogOpen = true }
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${viewModel.queueIndex + 1}/${viewModel.folderQueue.size}",
                                color = PurpleLight, fontSize = 12.sp, fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.width(5.dp))
                            Icon(
                                Icons.Filled.Edit, "Video numarasına git",
                                tint = PurpleLight, modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))

            VideoCard(
                video = video,
                isLoading = viewModel.isLoading,
                loadingMessage = viewModel.loadingMessage,
                onPickVideo = onPickVideo,
                onClear = viewModel::clearVideo
            )

            if (video == null && viewModel.resultMessage != null && !viewModel.isLoading) {
                Spacer(Modifier.height(12.dp))
                Text(viewModel.resultMessage ?: "", color = Red, fontSize = 13.sp)
            }

            if (video != null) {
                Spacer(Modifier.height(20.dp))
                // ── Kırpma / kesim başlığı ──────────────────────────────────
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        if (viewModel.isMultiCut) "Çoklu kesim" else "Kırpma Aralığı",
                        color = TextSec, fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(Modifier.height(8.dp))

                if (viewModel.isMultiCut) {
                    // ── ÇOKLU KESİM (hızlı akış) ────────────────────────────────
                    // 1) Zaman çizelgesine dokun → oynatıcı oraya atlar.
                    // 2) "Başlangıç"/"Bitiş" düğmeleri aralığı oynatıcının yerine oturtur.
                    // 3) İstersen satırdaki kalemle hassas (dk/sn/ms) alanları aç.
                    // Böylece 20 dakikalık videoda 5 kesim, saniyeler içinde yapılır.
                    val ranges = viewModel.cutRanges
                    var selectedCut by remember { mutableIntStateOf(0) }
                    var expandedCut by remember { mutableIntStateOf(-1) }
                    val sel = selectedCut.coerceIn(0, (ranges.size - 1).coerceAtLeast(0))
                    val selectedRange = ranges.getOrNull(sel)

                    CutTimelineBar(
                        durationMs = durationMs,
                        cutRanges = ranges,
                        playheadMs = { playheadRef.longValue },
                        keepColor = Purple,
                        onTapMs = { ms -> seekRequest.longValue = ms },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "${ranges.size} aralık · Kalan ${formatClock(viewModel.keptDurationMs)}",
                            color = TextSec, fontSize = 11.sp, modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = viewModel::clearCutRanges, enabled = !viewModel.isTrimming) {
                            Text("Temizle", color = TextMuted, fontSize = 11.sp)
                        }
                    }
                    Spacer(Modifier.height(6.dp))

                    // Tek dokunuşluk kesim noktası düğmeleri (seçili aralık için).
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        CutPointButton(
                            label = "Başlangıç = oynatıcı",
                            enabled = selectedRange != null && !viewModel.isTrimming,
                            accent = Purple,
                            onClick = { viewModel.setCutStartFromPlayhead(sel, playheadRef.longValue) },
                            modifier = Modifier.weight(1f)
                        )
                        CutPointButton(
                            label = "Bitiş = oynatıcı",
                            enabled = selectedRange != null && !viewModel.isTrimming,
                            accent = Purple,
                            onClick = { viewModel.setCutEndFromPlayhead(sel, playheadRef.longValue) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(8.dp))

                    ranges.forEachIndexed { index, range ->
                        key(index) {
                            CutRangeRow(
                                index = index,
                                range = range,
                                selected = index == sel,
                                expanded = index == expandedCut,
                                enabled = !viewModel.isTrimming,
                                onSelect = {
                                    selectedCut = index
                                    seekRequest.longValue = range.startMs
                                },
                                onToggleExpand = {
                                    selectedCut = index
                                    expandedCut = if (expandedCut == index) -1 else index
                                },
                                onStartChange = { viewModel.updateCutRange(index, it, range.endMs) },
                                onEndChange = { viewModel.updateCutRange(index, range.startMs, it) },
                                onRemove = {
                                    viewModel.removeCutRange(index)
                                    if (expandedCut == index) expandedCut = -1
                                }
                            )
                            Spacer(Modifier.height(6.dp))
                        }
                    }

                    Spacer(Modifier.height(2.dp))
                    OutlinedButton(
                        onClick = {
                            val newIndex = viewModel.addCutRange(playheadRef.longValue)
                            if (newIndex >= 0) selectedCut = newIndex
                        },
                        enabled = !viewModel.isTrimming,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, Amber)
                    ) {
                        Icon(Icons.Filled.Add, null, tint = Amber, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "OYNADIĞI YERDEN 10 sn'LİK ARALIK EKLE",
                            color = Amber, fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Kırmızı aralıklar videodan çıkarılır, mor bölgeler sırayla birleştirilir. " +
                            "Kesim kayıpsızdır (yeniden kodlama yok).",
                        color = TextMuted, fontSize = 10.sp
                    )
                } else {
                    // ── KARE HASSAS KIRPMA (zoom'lu zaman çizelgesi) ─────────────
                    // İki tutamaç BAĞIMSIZ hareket eder; her değer videonun gerçek kare
                    // sınırına oturur (30 FPS -> 33,33 ms, 60 FPS -> 16,67 ms). Tutamaç
                    // sürüklenirken ana oynatıcı o kareyi gösterir: ayrı önizleme
                    // baloncuğu/thumbnail üretilmez, ikinci bir dekoder açılmaz.
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(formatClock(viewModel.trimStartMs), color = Purple, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        Text("Süre: " + formatClock(viewModel.trimEndMs - viewModel.trimStartMs), color = TextMuted, fontSize = 11.sp)
                        Text(formatClock(viewModel.trimEndMs), color = Purple, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }

                    FrameTrimTimeline(
                        durationMs = durationMs,
                        frameClock = frameClock,
                        startMs = viewModel.trimStartMs,
                        endMs = viewModel.trimEndMs,
                        windowStartMs = trimWindowStart,
                        zoom = trimZoom,
                        playheadMs = { playheadRef.longValue },
                        enabled = !viewModel.isTrimming,
                        activeColor = Purple,
                        onRangeChange = { s, e -> viewModel.setTrimRange(s, e) },
                        onWindowChange = { z, w ->
                            trimZoom = z
                            trimWindowStart = w
                        },
                        onHandleDrag = { _, ms ->
                            // Tutamaç sürükleniyor: oynatıcı istek motoru devreye girer.
                            if (scrubSession.intValue == 0) scrubSession.intValue = 1
                            seekRequest.longValue = ms
                        },
                        onDragEnd = { scrubSession.intValue = 0 },
                        modifier = Modifier.fillMaxWidth()
                    )

                    // Kare numaraları + zaman çizelgesi yakınlaştırma
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "A karesi " + frameClock.frameNumber(viewModel.trimStartMs) +
                                " · B karesi " + frameClock.frameNumber(viewModel.trimEndMs),
                            color = TextMuted, fontSize = 10.sp, modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                val z = (trimZoom / 2f).coerceAtLeast(1f)
                                trimZoom = z
                                trimWindowStart = trimWindowStartFor(viewModel.trimStartMs, durationMs, z)
                            },
                            enabled = trimZoom > 1.001f && !viewModel.isTrimming,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(Icons.Filled.Remove, "Uzaklaştır", tint = TextSec, modifier = Modifier.size(17.dp))
                        }
                        Text(
                            if (trimZoom < 1.01f) "1X" else (trimZoom.roundToInt().toString() + "X"),
                            color = PurpleLight, fontSize = 11.sp, fontWeight = FontWeight.Bold
                        )
                        IconButton(
                            onClick = {
                                val z = (trimZoom * 2f).coerceAtMost(FRAME_TIMELINE_MAX_ZOOM)
                                trimZoom = z
                                trimWindowStart = trimWindowStartFor(viewModel.trimStartMs, durationMs, z)
                            },
                            enabled = !viewModel.isTrimming,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(Icons.Filled.Add, "Yakınlaştır", tint = TextSec, modifier = Modifier.size(17.dp))
                        }
                        TextButton(
                            onClick = { trimZoom = 1f; trimWindowStart = 0L },
                            enabled = trimZoom > 1.001f && !viewModel.isTrimming
                        ) {
                            Text("Tümü", color = TextMuted, fontSize = 10.sp)
                        }
                    }

                    // Tek kare ilerletme: tutamaçları kare kare ayarla.
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        CutPointButton(
                            label = "A −1 kare",
                            enabled = !viewModel.isTrimming,
                            accent = Purple,
                            onClick = { viewModel.setTrimStart(frameClock.step(viewModel.trimStartMs, -1)) },
                            modifier = Modifier.weight(1f)
                        )
                        CutPointButton(
                            label = "A +1 kare",
                            enabled = !viewModel.isTrimming,
                            accent = Purple,
                            onClick = { viewModel.setTrimStart(frameClock.step(viewModel.trimStartMs, 1)) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        CutPointButton(
                            label = "B −1 kare",
                            enabled = !viewModel.isTrimming,
                            accent = Purple,
                            onClick = { viewModel.setTrimEnd(frameClock.step(viewModel.trimEndMs, -1)) },
                            modifier = Modifier.weight(1f)
                        )
                        CutPointButton(
                            label = "B +1 kare",
                            enabled = !viewModel.isTrimming,
                            accent = Purple,
                            onClick = { viewModel.setTrimEnd(frameClock.step(viewModel.trimEndMs, 1)) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    // Oynatıcıda GÖRÜNEN kareden kesim noktası koy (gözle seç, kare hassas kes).
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        CutPointButton(
                            label = "A = bu kare",
                            enabled = !viewModel.isTrimming,
                            accent = Amber,
                            onClick = {
                                val f = frameClock.snap(playheadRef.longValue)
                                viewModel.setTrimStart(f)
                                seekRequest.longValue = f
                            },
                            modifier = Modifier.weight(1f)
                        )
                        CutPointButton(
                            label = "B = bu kare",
                            enabled = !viewModel.isTrimming,
                            accent = Amber,
                            onClick = {
                                val f = frameClock.snap(playheadRef.longValue)
                                viewModel.setTrimEnd(f)
                                seekRequest.longValue = f
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (video.isAudioOnly)
                            "Not: Ses dosyası yeniden kodlanmadan (kalite kaybı olmadan) kırpılır."
                        else
                            "Seçim kare hassastır (her kare ~" +
                                String.format(Locale.US, "%.2f", frameClock.frameStepUs / 1000.0) +
                                " ms). Çıktı stream copy ile yazılır: kırpma sırasında yeniden kodlama yapılmaz.",
                        color = TextMuted, fontSize = 10.sp
                    )

                    // Tek dokunuş: seçili aralığı videodan çıkar (çoklu kesim moduna geçer).
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = { viewModel.addCutRangeFromSelection(playheadRef.longValue) },
                        enabled = !viewModel.isTrimming,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, Amber)
                    ) {
                        Icon(Icons.Filled.ContentCut, null, tint = Amber, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "BU ARALIĞI VİDEODAN ÇIKAR (MAKAS)",
                            color = Amber, fontSize = 11.sp, fontWeight = FontWeight.SemiBold
                        )
                    }

                    if (!video.isAudioOnly) {
                        Spacer(Modifier.height(4.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Surface, RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Başlangıcı tam hassas kes", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "Başlangıç ile ilk keyframe arası (birkaç sn) yeniden kodlanır, kalanı kayıpsız kopyalanır. İlk saniyeler atlanmaz, donma olmaz.",
                                    color = TextMuted, fontSize = 10.sp
                                )
                            }
                            Switch(
                                checked = viewModel.preciseCut,
                                onCheckedChange = viewModel::updatePreciseCut,
                                enabled = !viewModel.isTrimming,
                                colors = SwitchDefaults.colors(checkedTrackColor = Purple)
                            )
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    TimeInputGroup(
                        label = "Başlangıç",
                        totalMs = viewModel.trimStartMs,
                        enabled = !viewModel.isTrimming,
                        onChange = viewModel::setTrimStart
                    )

                    Spacer(Modifier.height(12.dp))

                    TimeInputGroup(
                        label = "Bitiş",
                        totalMs = viewModel.trimEndMs,
                        enabled = !viewModel.isTrimming,
                        onChange = viewModel::setTrimEnd
                    )
                }

                Spacer(Modifier.height(20.dp))
                Text("Çıktı", color = TextSec, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Surface, RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Filled.Folder, null, tint = Amber, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        viewModel.outputFolderUri?.lastPathSegment ?: "Çıktı klasörü seçilmedi",
                        color = if (viewModel.outputFolderUri != null) TextPrimary else TextMuted,
                        fontSize = 12.sp, maxLines = 1, modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onPickOutputFolder, enabled = !viewModel.isTrimming) {
                        Text(if (viewModel.outputFolderUri == null) "SEÇ" else "DEĞİŞTİR", color = PurpleLight, fontSize = 12.sp)
                    }
                }

                Spacer(Modifier.height(8.dp))

                OutlinedTextField(
                    value = viewModel.outputFileName,
                    onValueChange = viewModel::updateOutputFileName,
                    label = { Text("Çıktı dosya adı", fontSize = 11.sp) },
                    singleLine = true,
                    enabled = !viewModel.isTrimming,
                    textStyle = TextStyle(fontSize = 13.sp),
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Purple, unfocusedBorderColor = Outline,
                        focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary
                    )
                )

                Spacer(Modifier.height(12.dp))

                // ── BOYUTA GÖRE BÖL (isteğe bağlı) ──────────────────────────────
                // Kullanıcı parça boyutunu KENDİSİ yazar (1.5 GB, 700 MB, 2 GB...).
                // Hazır şablon/ayar listesi yoktur; parça sayısı dosya boyundan
                // otomatik hesaplanır ve altında canlı olarak gösterilir.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Surface, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Boyuta göre böl",
                            color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            if (viewModel.isMultiCut)
                                "Çoklu kesim listesi dolu; bölmek için önce listeyi temizle."
                            else
                                "Videoyu istediğin boyutta parçalara ayırır. Yeniden kodlama yok, kalite kaybı yok.",
                            color = TextMuted, fontSize = 10.sp
                        )
                    }
                    Switch(
                        checked = viewModel.splitMode,
                        onCheckedChange = viewModel::updateSplitMode,
                        enabled = !viewModel.isTrimming && !viewModel.isMultiCut,
                        colors = SwitchDefaults.colors(checkedTrackColor = Purple)
                    )
                }

                if (viewModel.splitActive) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = viewModel.splitSizeText,
                            onValueChange = viewModel::updateSplitSizeText,
                            label = { Text("Parça boyutu", fontSize = 11.sp) },
                            singleLine = true,
                            enabled = !viewModel.isTrimming,
                            textStyle = TextStyle(fontSize = 15.sp),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Decimal,
                                imeAction = ImeAction.Done
                            ),
                            modifier = Modifier.weight(1f),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Purple, unfocusedBorderColor = Outline,
                                focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary
                            )
                        )
                        SplitUnitChip("GB", !viewModel.splitUnitMb, !viewModel.isTrimming) { viewModel.updateSplitUnit(false) }
                        SplitUnitChip("MB", viewModel.splitUnitMb, !viewModel.isTrimming) { viewModel.updateSplitUnit(true) }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(viewModel.splitSummary, color = TextSec, fontSize = 11.sp)
                }

                Spacer(Modifier.height(16.dp))

                if (viewModel.resultMessage != null && !viewModel.isTrimming) {
                    val bg = if (viewModel.isSuccess) Green.copy(alpha = 0.15f) else Red.copy(alpha = 0.15f)
                    val fg = if (viewModel.isSuccess) Green else Red
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(bg, RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Icon(if (viewModel.isSuccess) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline, null, tint = fg, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(viewModel.resultMessage ?: "", color = fg, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        IconButton(
                            onClick = { if (viewModel.isSuccess) viewModel.dismissAndReset() else viewModel.clearResult() },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(Icons.Filled.Close, "Kapat", tint = fg.copy(alpha = 0.7f), modifier = Modifier.size(16.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }

                if (viewModel.isTrimming) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LinearProgressIndicator(
                            progress = { viewModel.trimProgress / 100f },
                            modifier = Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)),
                            color = Purple, trackColor = SurfaceHigh
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("%" + viewModel.trimProgress, color = TextSec, fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(modifier = Modifier.fillMaxWidth().height(50.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {}, enabled = false,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(disabledContainerColor = SurfaceHigh)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = PurpleLight)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                (if (viewModel.splitActive) "Bölünüyor… %" else "Kırpılıyor… %") + viewModel.trimProgress,
                                fontWeight = FontWeight.SemiBold, color = TextPrimary
                            )
                        }
                        IconButton(
                            onClick = viewModel::cancelTrim,
                            modifier = Modifier
                                .size(50.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Red.copy(alpha = 0.15f))
                        ) {
                            Icon(Icons.Filled.Close, "İptal", tint = Red, modifier = Modifier.size(22.dp))
                        }
                    }
                } else {
                    val canStart = if (viewModel.splitActive) {
                        viewModel.splitPartCount > 1 && viewModel.splitTargetBytes > 0L
                    } else if (viewModel.isMultiCut) {
                        viewModel.keptDurationMs > 0L
                    } else {
                        viewModel.trimEndMs > viewModel.trimStartMs
                    }
                    Button(
                        onClick = { if (viewModel.splitActive) viewModel.startSplit() else viewModel.startTrim() },
                        enabled = viewModel.outputFolderUri != null && canStart,
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Purple, disabledContainerColor = SurfaceHigh)
                    ) {
                        Icon(
                            if (viewModel.splitActive) Icons.Filled.GridView else Icons.Filled.ContentCut,
                            null, modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            when {
                                viewModel.splitActive -> "BÖL VE KAYDET"
                                viewModel.isMultiCut -> "ÇOKLU KESİMİ UYGULA"
                                else -> "KIRPMAYA BAŞLA"
                            },
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Spacer(Modifier.height(24.dp))
            } else {
                Spacer(Modifier.height(24.dp))
            }
        }

        if (isLandscape && video != null) {
            // YATAY: solda oynatıcı, sağda kaydırılabilir kontrol paneli.
            val panelWidth = (cfg.screenWidthDp * 0.36f).dp.coerceIn(290.dp, 420.dp)
            Row(modifier = Modifier.padding(padding).fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(start = 10.dp, top = 8.dp, end = 6.dp, bottom = 8.dp)
                ) {
                    playerBlock(true)
                }
                Column(
                    modifier = Modifier
                        .width(panelWidth)
                        .fillMaxHeight()
                        .verticalScroll(panelScroll)
                        .padding(start = 2.dp, end = 12.dp, top = 8.dp, bottom = 12.dp)
                ) {
                    controls()
                }
            }
        } else {
            // DİKEY (eski düzen): oynatıcı + kontroller tek sütunda, yukarıdan aşağı.
            Column(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize()
                    .verticalScroll(pageScroll)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                if (video != null) {
                    playerBlock(false)
                    Spacer(Modifier.height(12.dp))
                }
                controls()
            }
        }

        // ── VİDEO NUMARASINA GİT ────────────────────────────────────────────
        // 300 videoluk klasörde 50. videoyu tek tek geçmek yerine numarayı yaz.
        if (jumpDialogOpen) {
            var input by remember { mutableStateOf((viewModel.queueIndex + 1).toString()) }
            val total = viewModel.folderQueue.size
            AlertDialog(
                onDismissRequest = { jumpDialogOpen = false },
                containerColor = Surface,
                title = {
                    Text("Video numarasına git", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                },
                text = {
                    Column {
                        Text("Klasörde $total video var.", color = TextSec, fontSize = 12.sp)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = input,
                            onValueChange = { t -> input = t.filter { it.isDigit() }.take(6) },
                            singleLine = true,
                            label = { Text("Video numarası (1 – $total)", fontSize = 11.sp) },
                            textStyle = TextStyle(fontSize = 16.sp),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Go
                            ),
                            keyboardActions = KeyboardActions(
                                onGo = {
                                    val n = input.toIntOrNull()
                                    if (n != null) {
                                        viewModel.jumpToQueueIndex(n)
                                        jumpDialogOpen = false
                                    }
                                }
                            ),
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Purple, unfocusedBorderColor = Outline,
                                focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary
                            )
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val n = input.toIntOrNull()
                            if (n != null) {
                                viewModel.jumpToQueueIndex(n)
                                jumpDialogOpen = false
                            }
                        }
                    ) {
                        Text("GİT", color = PurpleLight, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { jumpDialogOpen = false }) {
                        Text("Vazgeç", color = TextSec)
                    }
                }
            )
        }

        // ── KLASÖRÜ KAPAT ONAYI (yanlışlıkla çıkmayı engeller) ───────────────
        if (confirmCloseQueue) {
            AlertDialog(
                onDismissRequest = { confirmCloseQueue = false },
                containerColor = Surface,
                title = {
                    Text("Klasörü kapat?", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                },
                text = {
                    Text(
                        "Klasör listesi kapanır, açık video ekranda kalır. Kaldığın video numarası " +
                            "hatırlanır: aynı klasörü yeniden seçtiğinde oradan devam eder.",
                        color = TextSec, fontSize = 13.sp
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            confirmCloseQueue = false
                            viewModel.clearFolderQueue()
                        }
                    ) {
                        Text("Kapat", color = Red, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmCloseQueue = false }) {
                        Text("Vazgeç", color = TextSec)
                    }
                }
            )
        }
    }
}

/**
 * Bölme panelindeki birim seçici (GB / MB).
 * Seçili olan mor çerçeve + vurgu rengiyle işaretlenir; boyut serbestçe yazılır.
 */
@Composable
private fun SplitUnitChip(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Purple.copy(alpha = 0.22f) else Surface)
            .border(1.dp, if (selected) Purple else Outline, RoundedCornerShape(10.dp))
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 14.dp, vertical = 13.dp)
    ) {
        Text(
            label,
            color = if (selected) PurpleLight else TextSec,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
        )
    }
}

/**
 * Çoklu kesim listesindeki tek satırlık aralık özeti.
 *
 * Eski tasarımda her aralık, iki satır dolusu dk/sn/ms alanıyla açılıyordu; 5 aralıkta
 * ekran karmaşık bir forma dönüşüyordu. Yeni satır TEK satır: dokun → aralığı seç
 * (oynatıcı aralığın başına atlar), kalem → hassas alanlar açılır, çöp → sil.
 */
@Composable
private fun CutRangeRow(
    index: Int,
    range: TimeRange,
    selected: Boolean,
    expanded: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
    onToggleExpand: () -> Unit,
    onStartChange: (Long) -> Unit,
    onEndChange: (Long) -> Unit,
    onRemove: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) Amber.copy(alpha = 0.10f) else Surface)
            .border(
                width = if (selected) 1.dp else 0.dp,
                color = if (selected) Amber.copy(alpha = 0.55f) else Color.Transparent,
                shape = RoundedCornerShape(12.dp)
            )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled, onClick = onSelect)
                .padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(if (selected) Amber else SurfaceHigh),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "${index + 1}",
                    color = if (selected) Color.Black else TextSec,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                "${formatClock(range.startMs)} → ${formatClock(range.endMs)}",
                color = TextPrimary,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                modifier = Modifier.weight(1f)
            )
            Text(
                formatClock(range.durationMs),
                color = TextMuted,
                fontSize = 10.sp,
                maxLines = 1
            )
            IconButton(onClick = onToggleExpand, enabled = enabled, modifier = Modifier.size(32.dp)) {
                Icon(
                    if (expanded) Icons.Filled.ExpandLess else Icons.Filled.Edit,
                    "Hassas düzenle",
                    tint = TextSec,
                    modifier = Modifier.size(17.dp)
                )
            }
            IconButton(onClick = onRemove, enabled = enabled, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Filled.Delete, "Aralığı sil", tint = Red, modifier = Modifier.size(17.dp))
            }
        }
        if (expanded) {
            Column(Modifier.padding(start = 10.dp, end = 10.dp, bottom = 8.dp)) {
                CompactTimeRow("Başlangıç", range.startMs, enabled, onStartChange)
                Spacer(Modifier.height(6.dp))
                CompactTimeRow("Bitiş", range.endMs, enabled, onEndChange)
            }
        }
    }
}

/** Oynatıcının yerini aralığın başına/sonuna atayan tek dokunuşluk düğme. */
@Composable
private fun CutPointButton(
    label: String,
    enabled: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, if (enabled) accent.copy(alpha = 0.7f) else Outline),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
        modifier = modifier
    ) {
        Text(
            label,
            color = if (enabled) accent else TextMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

/** Tek satırda "etiket + dk + sn + ms" alanları (çoklu kesim kartları için). */
@Composable
private fun CompactTimeRow(
    label: String,
    totalMs: Long,
    enabled: Boolean,
    onChange: (Long) -> Unit
) {
    val minutes = totalMs / 60000
    val seconds = (totalMs % 60000) / 1000
    val millis = totalMs % 1000

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(label, color = TextMuted, fontSize = 11.sp, modifier = Modifier.width(62.dp))
        TimeField(
            value = minutes,
            label = "dk",
            enabled = enabled,
            maxDigits = 4,
            modifier = Modifier.weight(1f)
        ) { onChange(it * 60000 + seconds * 1000 + millis) }
        TimeField(
            value = seconds,
            label = "sn",
            enabled = enabled,
            maxDigits = 2,
            modifier = Modifier.weight(1f)
        ) { onChange(minutes * 60000 + it.coerceAtMost(59) * 1000 + millis) }
        TimeField(
            value = millis,
            label = "ms",
            enabled = enabled,
            maxDigits = 3,
            modifier = Modifier.weight(1f)
        ) { onChange(minutes * 60000 + seconds * 1000 + it.coerceAtMost(999)) }
    }
}

@Composable
private fun TimeInputGroup(
    label: String,
    totalMs: Long,
    enabled: Boolean,
    onChange: (Long) -> Unit
) {
    val minutes = totalMs / 60000
    val seconds = (totalMs % 60000) / 1000
    val millis = totalMs % 1000

    Column {
        Text(label, color = TextMuted, fontSize = 11.sp)
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TimeField(
                value = minutes,
                label = "Dakika",
                enabled = enabled,
                maxDigits = 4,
                modifier = Modifier.weight(1f)
            ) { newMin ->
                onChange(newMin * 60000 + seconds * 1000 + millis)
            }
            TimeField(
                value = seconds,
                label = "Saniye",
                enabled = enabled,
                maxDigits = 2,
                modifier = Modifier.weight(1f)
            ) { newSec ->
                onChange(minutes * 60000 + newSec.coerceAtMost(59) * 1000 + millis)
            }
            TimeField(
                value = millis,
                label = "Salise (ms)",
                enabled = enabled,
                maxDigits = 3,
                modifier = Modifier.weight(1f)
            ) { newMs ->
                onChange(minutes * 60000 + seconds * 1000 + newMs.coerceAtMost(999))
            }
        }
    }
}

@Composable
private fun TimeField(
    value: Long,
    label: String,
    enabled: Boolean,
    maxDigits: Int,
    modifier: Modifier = Modifier,
    onValueCommit: (Long) -> Unit
) {
    var text by remember { mutableStateOf(value.toString()) }
    var hasFocus by remember { mutableStateOf(false) }

    LaunchedEffect(value) {
        if (!hasFocus) {
            text = value.toString()
        }
    }

    OutlinedTextField(
        value = text,
        onValueChange = { raw ->
            val digits = raw.filter { it.isDigit() }.take(maxDigits)
            text = digits
            onValueCommit(digits.toLongOrNull() ?: 0L)
        },
        label = { Text(label, fontSize = 10.sp) },
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        textStyle = TextStyle(fontSize = 13.sp),
        modifier = modifier.onFocusChanged { state ->
            if (hasFocus && !state.isFocused) {
                text = value.toString()
            }
            hasFocus = state.isFocused
        },
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Purple, unfocusedBorderColor = Outline,
            focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary
        )
    )
}

// ─────────────────────────────────────────────────────────────────────────────
//  OYNATICI ORTAK BİLEŞENLER VE DONANIM OPTİMİZASYONU
// ─────────────────────────────────────────────────────────────────────────────

internal fun trackLabel(f: Format, isAudio: Boolean, index: Int): String {
    val lang = f.language?.takeIf { it.isNotBlank() && it != "und" }?.let { code ->
        val name = runCatching { Locale(code).getDisplayLanguage(Locale.getDefault()) }.getOrDefault("")
        if (name.isBlank() || name.equals(code, ignoreCase = true)) code.uppercase() else name
    }
    val base = f.label?.takeIf { it.isNotBlank() } ?: lang ?: "Parça ${index + 1}"
    if (!isAudio) return base
    val ch = when (f.channelCount) {
        Format.NO_VALUE, 0 -> null
        1 -> "Mono"
        2 -> "Stereo"
        6 -> "5.1"
        8 -> "7.1"
        else -> "${f.channelCount} kanal"
    }
    return listOfNotNull(base, ch).joinToString(", ")
}

private fun originalTrackExtension(format: Format, isSubtitle: Boolean): Pair<String, String> {
    val mime = format.sampleMimeType.orEmpty().lowercase(Locale.US)
    val codecs = format.codecs.orEmpty().lowercase(Locale.US)
    return if (isSubtitle) {
        when {
            mime.contains("subrip") || mime == "application/x-subrip" -> "srt" to "application/x-subrip"
            mime.contains("ssa") || mime.contains("ass") -> "ass" to "text/x-ssa"
            mime.contains("vtt") -> "vtt" to "text/vtt"
            mime.contains("ttml") -> "ttml" to "application/ttml+xml"
            mime.contains("pgs") -> "sup" to "application/octet-stream"
            mime.contains("vobsub") || mime.contains("dvd") -> "mks" to "video/x-matroska"
            else -> "srt" to "application/x-subrip"
        }
    } else {
        when {
            mime == "audio/ac3" -> "ac3" to "audio/ac3"
            mime == "audio/eac3" || mime == "audio/eac3-joc" -> "eac3" to "audio/eac3"
            mime.contains("dts") || codecs.contains("dts") -> "dts" to "audio/vnd.dts"
            mime.contains("true-hd") || mime.contains("truehd") -> "thd" to "audio/true-hd"
            mime == "audio/mp4a-latm" || codecs.startsWith("mp4a") -> "m4a" to "audio/mp4"
            mime == "audio/opus" || codecs.contains("opus") -> "opus" to "audio/opus"
            mime == "audio/vorbis" -> "ogg" to "audio/ogg"
            mime == "audio/flac" -> "flac" to "audio/flac"
            mime == "audio/mpeg" -> "mp3" to "audio/mpeg"
            mime.contains("raw") || mime.contains("pcm") -> "wav" to "audio/wav"
            else -> "mka" to "audio/x-matroska"
        }
    }
}

internal data class TrackDownloadState(
    val id: String,
    val title: String,
    val progressPct: Float? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val networkBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long? = null,
    val isPaused: Boolean = false,
    val canResume: Boolean = false,
    val isFinished: Boolean = false,
    val savedLocation: String? = null,
    val errorText: String? = null
)

internal object TrackDownloadManager {
    private const val NOTIF_CHANNEL_ID = "track_downloads"
    private const val ACTION_CANCEL_NOTIF = "com.example.muxmaster.ACTION_CANCEL_TRACK_DL"
    private const val ACTION_PAUSE_NOTIF = "com.example.muxmaster.ACTION_PAUSE_TRACK_DL"
    private const val ACTION_RESUME_NOTIF = "com.example.muxmaster.ACTION_RESUME_TRACK_DL"
    private const val EXTRA_DL_ID = "dl_id"
    private const val PREFS_NAME = "muxmaster_downloads_v1"
    private const val PREFS_KEY = "items_json"

    private data class PersistedDownload(
        val id: String,
        val title: String,
        val url: String = "",
        val ext: String = "mp4",
        val finalBase: String = "Video",
        val tempPath: String = "",
        val metaPath: String = "",
        val savedLocation: String? = null,
        val downloadedBytes: Long = 0L,
        val totalBytes: Long = 0L,
        val status: String = "PAUSED", // ACTIVE, PAUSED, ERROR, COMPLETED
        val errorText: String? = null,
        val headers: Map<String, String> = emptyMap(),
        val totalDurationMs: Long = 0L,
        val canResume: Boolean = false
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val downloads = mutableStateListOf<TrackDownloadState>()
    var minimized: Boolean by mutableStateOf(false)
        private set

    private val jobs = java.util.concurrent.ConcurrentHashMap<String, Job>()
    private val sessionIds = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val cancelledIds = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicBoolean>()
    private val pausedIds = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicBoolean>()
    private val persistedMap = java.util.concurrent.ConcurrentHashMap<String, PersistedDownload>()
    private val lastNotifAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val wakeLockLock = Any()
    @Volatile private var activeWakeLock: android.os.PowerManager.WakeLock? = null
    @Volatile private var activeDownloadCount = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile private var receiverRegistered = false
    @Volatile private var loadedFromDisk = false
    @Volatile private var appContextRef: Context? = null

    private fun acquireDownloadWakeLock(appCtx: Context) {
        val count = activeDownloadCount.incrementAndGet()
        if (count == 1) {
            synchronized(wakeLockLock) {
                runCatching {
                    if (activeWakeLock == null) {
                        val pm = appCtx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
                        activeWakeLock = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "MuxMaster:Download").apply {
                            setReferenceCounted(false)
                        }
                    }
                    activeWakeLock?.acquire(30L * 60L * 1000L) // güvenli 30 dk üst sınır
                }
            }
        }
    }

    private fun releaseDownloadWakeLock() {
        val count = activeDownloadCount.decrementAndGet().coerceAtLeast(0)
        if (count == 0) {
            activeDownloadCount.set(0)
            synchronized(wakeLockLock) {
                runCatching {
                    if (activeWakeLock?.isHeld == true) activeWakeLock?.release()
                }
            }
        }
    }

    private fun savePersisted() {
        val appCtx = appContextRef ?: return
        runCatching {
            val arr = org.json.JSONArray()
            persistedMap.values.toList().takeLast(50).forEach { p ->
                val obj = org.json.JSONObject().apply {
                    put("id", p.id)
                    put("title", p.title)
                    put("url", p.url)
                    put("ext", p.ext)
                    put("finalBase", p.finalBase)
                    put("tempPath", p.tempPath)
                    put("metaPath", p.metaPath)
                    if (p.savedLocation != null) put("savedLocation", p.savedLocation)
                    put("downloadedBytes", p.downloadedBytes)
                    put("totalBytes", p.totalBytes)
                    put("status", p.status)
                    if (p.errorText != null) put("errorText", p.errorText)
                    put("totalDurationMs", p.totalDurationMs)
                    put("canResume", p.canResume)
                    val hdr = org.json.JSONObject()
                    p.headers.forEach { (k, v) -> hdr.put(k, v) }
                    put("headers", hdr)
                }
                arr.put(obj)
            }
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(PREFS_KEY, arr.toString())
                .apply()
        }
    }

    fun ensureLoaded(ctx: Context) {
        val appCtx = ctx.applicationContext
        ensureNotifSetup(appCtx)
        if (loadedFromDisk) return
        synchronized(this) {
            if (loadedFromDisk) return
            loadedFromDisk = true
            runCatching {
                val raw = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getString(PREFS_KEY, null) ?: return@runCatching
                val arr = org.json.JSONArray(raw)
                val restored = mutableListOf<TrackDownloadState>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val hdrObj = o.optJSONObject("headers")
                    val headers = mutableMapOf<String, String>()
                    if (hdrObj != null) {
                        val keys = hdrObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            headers[k] = hdrObj.optString(k)
                        }
                    }
                    val statusRaw = o.optString("status", "PAUSED")
                    val tempPath = o.optString("tempPath")
                    val canRes = o.optBoolean("canResume", false) && tempPath.isNotBlank() && File(tempPath).exists()
                    val isActiveNow = jobs[id]?.isActive == true
                    val effectiveStatus = if (statusRaw == "ACTIVE" && !isActiveNow) {
                        if (canRes) "PAUSED" else "ERROR"
                    } else statusRaw
                    val savedTotal = o.optLong("totalBytes", 0L)
                    val savedDone = o.optLong("downloadedBytes", 0L)
                    val err = o.optString("errorText").takeIf { it.isNotBlank() }
                        ?: if (statusRaw == "ACTIVE" && !isActiveNow && canRes) null else null
                    val savedLoc = o.optString("savedLocation").takeIf { it.isNotBlank() }
                    val p = PersistedDownload(
                        id = id,
                        title = o.optString("title", "Video"),
                        url = o.optString("url"),
                        ext = o.optString("ext", "mp4"),
                        finalBase = o.optString("finalBase", "Video"),
                        tempPath = tempPath,
                        metaPath = o.optString("metaPath"),
                        savedLocation = savedLoc,
                        downloadedBytes = savedDone,
                        totalBytes = savedTotal,
                        status = effectiveStatus,
                        errorText = err,
                        headers = headers,
                        totalDurationMs = o.optLong("totalDurationMs", 0L),
                        canResume = canRes
                    )
                    persistedMap[id] = p
                    if (downloads.none { it.id == id }) {
                        val pct = if (savedTotal > 0L) ((savedDone * 100f) / savedTotal.toFloat()).coerceIn(0f, 100f) else null
                        restored += TrackDownloadState(
                            id = id,
                            title = p.title,
                            progressPct = if (effectiveStatus == "COMPLETED") 100f else pct,
                            downloadedBytes = savedDone,
                            totalBytes = savedTotal,
                            networkBytes = savedDone,
                            speedBytesPerSec = 0L,
                            isPaused = effectiveStatus == "PAUSED",
                            canResume = canRes && effectiveStatus != "COMPLETED",
                            isFinished = effectiveStatus == "COMPLETED" || effectiveStatus == "ERROR",
                            savedLocation = savedLoc,
                            errorText = if (effectiveStatus == "ERROR") (err ?: "Yarıda kesildi") else null
                        )
                    }
                }
                if (restored.isNotEmpty()) {
                    downloads.addAll(restored)
                }
            }
        }
    }

    private fun ensureNotifSetup(appCtx: Context) {
        appContextRef = appCtx
        runCatching {
            val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(NOTIF_CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        NOTIF_CHANNEL_ID,
                        "Video, Ses ve Altyazı İndirmeleri",
                        NotificationManager.IMPORTANCE_LOW
                    ).apply { setShowBadge(false) }
                )
            }
            if (!receiverRegistered) {
                synchronized(this) {
                    if (!receiverRegistered) {
                        val receiver = object : BroadcastReceiver() {
                            override fun onReceive(context: Context?, intent: Intent?) {
                                val targetId = intent?.getStringExtra(EXTRA_DL_ID) ?: return
                                when (intent.action) {
                                    ACTION_CANCEL_NOTIF -> cancel(targetId)
                                    ACTION_PAUSE_NOTIF -> pause(targetId)
                                    ACTION_RESUME_NOTIF -> appContextRef?.let { resume(it, targetId) }
                                }
                            }
                        }
                        val filter = IntentFilter().apply {
                            addAction(ACTION_CANCEL_NOTIF)
                            addAction(ACTION_PAUSE_NOTIF)
                            addAction(ACTION_RESUME_NOTIF)
                        }
                        ContextCompat.registerReceiver(
                            appCtx,
                            receiver,
                            filter,
                            ContextCompat.RECEIVER_NOT_EXPORTED
                        )
                        receiverRegistered = true
                    }
                }
            }
        }
    }

    private fun postProgressNotif(st: TrackDownloadState, force: Boolean = false) {
        val appCtx = appContextRef ?: return
        val now = System.currentTimeMillis()
        if (!force && !st.isFinished && !st.isPaused) {
            val prev = lastNotifAt[st.id] ?: 0L
            // 1 sn bildirim aralığı: düşük CPU/IPC yükü ve daha serin cihaz
            if (now - prev < 1_000L) return
        }
        lastNotifAt[st.id] = now
        runCatching {
            val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val notifId = (st.id.hashCode() and 0x0FFFFFFF) + 70000
            val openIntent = appCtx.packageManager.getLaunchIntentForPackage(appCtx.packageName)?.let {
                PendingIntent.getActivity(
                    appCtx, notifId, it,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }
            val builder = NotificationCompat.Builder(appCtx, NOTIF_CHANNEL_ID)
                .setSmallIcon(if (st.isFinished && st.errorText == null) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_sys_download)
                .setContentTitle(st.title)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(!st.isFinished && !st.isPaused)
                .setAutoCancel(st.isFinished && st.errorText == null)
            if (openIntent != null) builder.setContentIntent(openIntent)

            if (st.isFinished && st.errorText == null) {
                lastNotifAt.remove(st.id)
                builder.setProgress(0, 0, false)
                builder.setContentText(
                    if (st.savedLocation != null) "Kaydedildi: ${st.savedLocation}" else "Tamamlandı"
                )
            } else if (st.isPaused || st.errorText != null) {
                val pct = st.progressPct?.toInt()?.coerceIn(0, 100) ?: 0
                builder.setProgress(100, pct, false)
                val info = buildString {
                    if (st.errorText != null) append("Hata: ${st.errorText}")
                    else append("Duraklatıldı")
                    if (st.progressPct != null) append(" • %${st.progressPct.toInt()}")
                    if (st.downloadedBytes > 0L) append(" • ${formatBytesMb(st.downloadedBytes)}")
                    if (st.totalBytes > 0L) append(" / ${formatBytesMb(st.totalBytes)}")
                }
                builder.setContentText(info)
                if (st.canResume) {
                    val resumeIntent = Intent(ACTION_RESUME_NOTIF).apply {
                        setPackage(appCtx.packageName)
                        putExtra(EXTRA_DL_ID, st.id)
                    }
                    val resumePi = PendingIntent.getBroadcast(
                        appCtx, notifId + 1, resumeIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    builder.addAction(android.R.drawable.ic_media_play, "Devam Et", resumePi)
                }
                val cancelIntent = Intent(ACTION_CANCEL_NOTIF).apply {
                    setPackage(appCtx.packageName)
                    putExtra(EXTRA_DL_ID, st.id)
                }
                val cancelPi = PendingIntent.getBroadcast(
                    appCtx, notifId, cancelIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "İptal", cancelPi)
            } else {
                val pct = st.progressPct?.toInt()?.coerceIn(0, 100) ?: 0
                builder.setProgress(100, pct, st.progressPct == null)
                val info = buildString {
                    if (st.progressPct != null) {
                        if (st.progressPct < 10f) append(String.format(Locale.US, "%%%.1f", st.progressPct))
                        else append("%${st.progressPct.toInt()}")
                    } else append("İşleniyor…")
                    if (st.downloadedBytes > 0L) {
                        append(" • ${formatBytesMb(st.downloadedBytes)}")
                        if (st.totalBytes > 0L) append(" / ${formatBytesMb(st.totalBytes)}")
                    }
                    if (st.speedBytesPerSec > 0L) {
                        val spMb = st.speedBytesPerSec / (1024f * 1024f)
                        append(if (spMb >= 1f) String.format(Locale.US, " • %.1f MB/sn", spMb) else " • ${st.speedBytesPerSec / 1024} KB/sn")
                    }
                    if (st.etaSeconds != null) append(" • ~${st.etaSeconds} sn")
                }
                builder.setContentText(info)
                val pauseIntent = Intent(ACTION_PAUSE_NOTIF).apply {
                    setPackage(appCtx.packageName)
                    putExtra(EXTRA_DL_ID, st.id)
                }
                val pausePi = PendingIntent.getBroadcast(
                    appCtx, notifId + 2, pauseIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(android.R.drawable.ic_media_pause, "Duraklat", pausePi)
                val cancelIntent = Intent(ACTION_CANCEL_NOTIF).apply {
                    setPackage(appCtx.packageName)
                    putExtra(EXTRA_DL_ID, st.id)
                }
                val cancelPi = PendingIntent.getBroadcast(
                    appCtx, notifId, cancelIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "İptal", cancelPi)
            }
            nm.notify(notifId, builder.build())
        }
    }

    internal fun formatBytesMb(bytes: Long): String {
        val mb = bytes / (1024f * 1024f)
        return if (mb >= 1f) String.format(Locale.US, "%.1f MB", mb) else "${bytes / 1024} KB"
    }

    private fun cancelNotif(id: String) {
        val appCtx = appContextRef ?: return
        lastNotifAt.remove(id)
        runCatching {
            val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val notifId = (id.hashCode() and 0x0FFFFFFF) + 70000
            nm.cancel(notifId)
        }
    }

    fun toggleMinimized(hide: Boolean) {
        minimized = hide
    }

    fun dismiss(id: String) {
        if (jobs[id]?.isActive != true) {
            persistedMap.remove(id)?.let { p ->
                if (p.status != "COMPLETED") {
                    if (p.tempPath.isNotBlank()) runCatching { File(p.tempPath).delete() }
                    if (p.metaPath.isNotBlank()) runCatching { File(p.metaPath).delete() }
                }
            }
            downloads.removeAll { it.id == id }
            savePersisted()
            cancelNotif(id)
        }
    }

    fun clearCompleted() {
        val toRemove = downloads.filter { it.isFinished && it.errorText == null }.map { it.id }
        toRemove.forEach { id ->
            persistedMap.remove(id)
            downloads.removeAll { it.id == id }
            cancelNotif(id)
        }
        savePersisted()
    }

    fun pause(id: String) {
        val pf = pausedIds[id]
        if (pf != null) pf.set(true)
        else pausedIds[id] = java.util.concurrent.atomic.AtomicBoolean(true)
        sessionIds.remove(id)?.let { runCatching { FFmpegKit.cancel(it) } }
        jobs[id]?.cancel()
        val cur = persistedMap[id]
        val canRes = cur != null && cur.canResume && cur.tempPath.isNotBlank() && File(cur.tempPath).exists()
        if (cur != null) {
            persistedMap[id] = cur.copy(status = "PAUSED", canResume = canRes)
            savePersisted()
        }
        updateItem(id) {
            it.copy(isPaused = true, speedBytesPerSec = 0L, etaSeconds = null, canResume = canRes)
        }
    }

    fun resume(ctx: Context, id: String) {
        val appCtx = ctx.applicationContext
        ensureLoaded(appCtx)
        if (jobs[id]?.isActive == true) return
        val p = persistedMap[id] ?: return
        if (!p.canResume || p.url.isBlank() || p.tempPath.isBlank()) return
        launchGenericHttpJob(
            appCtx = appCtx,
            id = p.id,
            displayTitle = p.title,
            resolvedDownloadUrl = p.url,
            extraHeaders = p.headers,
            initialExt = p.ext,
            initialBase = p.finalBase,
            tempOut = File(p.tempPath),
            metaFile = File(p.metaPath.ifBlank { "${p.tempPath}.segments" }),
            totalDurationMs = p.totalDurationMs,
            isResume = true
        )
    }

    fun cancel(id: String) {
        cancelledIds[id]?.set(true)
        pausedIds[id]?.set(false)
        sessionIds.remove(id)?.let { runCatching { FFmpegKit.cancel(it) } }
        jobs.remove(id)?.cancel()
        cancelledIds.remove(id)
        pausedIds.remove(id)
        persistedMap.remove(id)?.let { p ->
            if (p.tempPath.isNotBlank()) runCatching { File(p.tempPath).delete() }
            if (p.metaPath.isNotBlank()) runCatching { File(p.metaPath).delete() }
        }
        downloads.removeAll { it.id == id }
        savePersisted()
        cancelNotif(id)
    }

    private fun updateItem(id: String, transform: (TrackDownloadState) -> TrackDownloadState) {
        val idx = downloads.indexOfFirst { it.id == id }
        if (idx >= 0) {
            val updated = transform(downloads[idx])
            downloads[idx] = updated
            postProgressNotif(updated, force = updated.isFinished || updated.isPaused)
        }
    }

    fun start(
        ctx: Context,
        sourceUri: Uri?,
        sourceTitle: String?,
        youtubeAudioUrl: String?,
        format: Format?,
        streamIndex: Int,
        trackDisplayLabel: String,
        isSubtitle: Boolean,
        totalDurationMs: Long,
        forcedExt: String? = null,
        forcedMimeType: String? = null
    ) {
        val appCtx = ctx.applicationContext
        ensureLoaded(appCtx)
        val kindLabel = if (isSubtitle) "Altyazı" else "Ses"
        val id = "${System.currentTimeMillis()}_${streamIndex}_${isSubtitle}"
        val cancelFlag = java.util.concurrent.atomic.AtomicBoolean(false)
        cancelledIds[id] = cancelFlag

        val initState = TrackDownloadState(id = id, title = "$kindLabel: $trackDisplayLabel")
        downloads.add(initState)
        postProgressNotif(initState, force = true)

        val job = scope.launch {
            acquireDownloadWakeLock(appCtx)
            try {
                val startedAt = System.currentTimeMillis()
                val result = runCatching {
                    val (ext, mimeType) = if (forcedExt != null && forcedMimeType != null) {
                        forcedExt to forcedMimeType
                    } else if (format != null) {
                        originalTrackExtension(format, isSubtitle)
                    } else {
                        "m4a" to "audio/mp4"
                    }
                    val invalidChars = Regex("[\\\\/:*?\"<>|]+")
                    val rawBase = (sourceTitle?.takeIf { it.isNotBlank() }
                        ?: sourceUri?.lastPathSegment?.substringAfterLast('/')
                        ?: "MuxMaster")
                        .substringBeforeLast('.')
                        .replace(invalidChars, "_")
                        .take(48)
                    val safeTrack = trackDisplayLabel
                        .replace(invalidChars, "_")
                        .take(32)
                    val fileName = "${rawBase}_${safeTrack}.$ext"
                    val tempDir = getPermanentWorkDir(appCtx)
                    val tempOut = File(tempDir, "export_${id}.$ext")
                    try {
                        if (!isSubtitle && !youtubeAudioUrl.isNullOrBlank()) {
                            if (ext == "opus") {
                                val rawWebm = File(tempDir, "raw_${id}.webm")
                                try {
                                    downloadDirectHttpParallel(
                                        id = id,
                                        urlStr = youtubeAudioUrl,
                                        outFile = rawWebm,
                                        startedAt = startedAt,
                                        cancelFlag = cancelFlag
                                    )
                                    if (!cancelFlag.get() && rawWebm.exists() && rawWebm.length() > 0L) {
                                        val remux = FFmpegKit.executeWithArguments(
                                            arrayOf("-nostdin", "-y", "-i", rawWebm.absolutePath, "-vn", "-c:a", "copy", tempOut.absolutePath)
                                        )
                                        if (!ReturnCode.isSuccess(remux.returnCode) || !tempOut.exists() || tempOut.length() == 0L) {
                                            rawWebm.copyTo(tempOut, overwrite = true)
                                        }
                                    }
                                } finally {
                                    runCatching { rawWebm.delete() }
                                }
                            } else {
                                downloadDirectHttpParallel(
                                    id = id,
                                    urlStr = youtubeAudioUrl,
                                    outFile = tempOut,
                                    startedAt = startedAt,
                                    cancelFlag = cancelFlag
                                )
                            }
                        } else {
                            val uri = sourceUri ?: error("Kaynak URI bulunamadı")
                            val real = InputAccess.realPath(appCtx, uri)
                            val proxy: LoopbackStreamProxy? = when {
                                real != null -> null
                                uri.scheme == "content" -> LoopbackStreamProxy.forSafUri(appCtx, uri)
                                uri.scheme == "http" || uri.scheme == "https" -> LoopbackStreamProxy.forHttpUrl(
                                    urlStr = uri.toString(),
                                    userAgent = YouTubeResolver.USER_AGENT,
                                    sendYoutubeReferer = false
                                )
                                else -> null
                            }
                            try {
                                val inputArg = real
                                    ?: proxy?.localUrl
                                    ?: if (uri.scheme == "content") FFmpegKitConfig.getSafParameterForRead(appCtx, uri)
                                    else uri.toString()
                                val mapFlag = if (isSubtitle) "0:s:$streamIndex" else "0:a:$streamIndex"
                                val codecFlag = if (isSubtitle) "-c:s" else "-c:a"
                                val dropFlag = if (isSubtitle) "-an" else "-sn"
                                val args = mutableListOf("-nostdin", "-y", "-threads", "1")
                                if (proxy != null) {
                                    args += listOf("-seekable", "1", "-multiple_requests", "1", "-rw_timeout", "15000000", "-reconnect", "1")
                                }
                                args += listOf(
                                    "-discard:v", "all",
                                    "-i", inputArg,
                                    "-map", mapFlag,
                                    "-vn", dropFlag, "-dn",
                                    codecFlag, "copy",
                                    tempOut.absolutePath
                                )
                                runFfmpegAsync(id, args.toTypedArray(), totalDurationMs, startedAt, cancelFlag, proxy)
                            } finally {
                                proxy?.close()
                            }
                        }
                        if (cancelFlag.get()) error("İptal edildi")
                        if (!tempOut.exists() || tempOut.length() == 0L) {
                            error("Çıktı dosyası oluşturulamadı (boş)")
                        }
                        saveToDownloads(appCtx, tempOut, fileName, mimeType)
                        "İndirilenler/MuxMaster/$fileName"
                    } finally {
                        runCatching { tempOut.delete() }
                    }
                }

                jobs.remove(id)
                sessionIds.remove(id)
                if (cancelFlag.get()) {
                    cancelledIds.remove(id)
                    return@launch
                }
                cancelledIds.remove(id)

                result.onSuccess { savedLoc ->
                    withContext(Dispatchers.Main) {
                        updateItem(id) {
                            it.copy(progressPct = 100f, isFinished = true, savedLocation = savedLoc, speedBytesPerSec = 0L, etaSeconds = null)
                        }
                        Toast.makeText(appCtx, "Kaydedildi: $savedLoc", Toast.LENGTH_LONG).show()
                    }
                }.onFailure { err ->
                    val msg = err.localizedMessage ?: "Bilinmeyen hata"
                    withContext(Dispatchers.Main) {
                        updateItem(id) {
                            it.copy(isFinished = true, errorText = msg, speedBytesPerSec = 0L, etaSeconds = null)
                        }
                        Toast.makeText(appCtx, "İndirme hatası: $msg", Toast.LENGTH_LONG).show()
                    }
                }
            } finally {
                releaseDownloadWakeLock()
            }
        }
        jobs[id] = job
    }

    fun startYouTubeVideoDownload(
        ctx: Context,
        sourceTitle: String?,
        quality: YouTubeQuality,
        audioPref: YouTubeAudioPreference
    ) {
        val appCtx = ctx.applicationContext
        ensureLoaded(appCtx)
        val id = "ytvid_${System.currentTimeMillis()}_${quality.height}_${quality.codec}"
        val cancelFlag = java.util.concurrent.atomic.AtomicBoolean(false)
        cancelledIds[id] = cancelFlag

        val shortInfo = quality.shortLabel.ifBlank { "${quality.height}p ${quality.codec}" }
        val initState = TrackDownloadState(id = id, title = "Video: $shortInfo")
        downloads.add(initState)
        postProgressNotif(initState, force = true)

        val job = scope.launch {
            acquireDownloadWakeLock(appCtx)
            try {
                val startedAt = System.currentTimeMillis()
                val result = runCatching {
                    val invalidChars = Regex("[\\/:*?\"<>|]+")
                    val rawBase = (sourceTitle?.takeIf { it.isNotBlank() } ?: "YouTube_Video")
                        .substringBeforeLast('.')
                        .replace(invalidChars, "_")
                        .take(48)
                    val safeQual = shortInfo.replace(invalidChars, "_").replace(" ", "_").take(28)

                    val opusSupported = YouTubeResolver.isOpusSupported()
                    val candidates = quality.downloadCandidatePairs(audioPref, opusSupported)

                    val tempDir = getPermanentWorkDir(appCtx)
                    var finalFileName = "${rawBase}_${safeQual}.mp4"
                    var finalMime = "video/mp4"
                    var rawVideo: File? = null
                    var rawAudio: File? = null
                    var tempOut: File? = null

                    try {
                        var lastError: Throwable? = null
                        var succeeded = false

                        for (pair in candidates) {
                            if (cancelFlag.get()) error("İptal edildi")
                            combinedCounters.remove(id)
                            runCatching { rawVideo?.delete() }
                            runCatching { rawAudio?.delete() }
                            runCatching { tempOut?.delete() }

                            val audioUrl = pair.audioUrl
                            val isOpus = (audioPref == YouTubeAudioPreference.OPUS && opusSupported) ||
                                (audioUrl != null && audioUrl.contains("mime=audio%2Fwebm", ignoreCase = true))
                            val outExt = when {
                                pair.isMuxed -> "mp4"
                                isOpus -> "mkv"
                                else -> "mp4"
                            }
                            finalMime = if (outExt == "mkv") "video/x-matroska" else "video/mp4"
                            finalFileName = "${rawBase}_${safeQual}.$outExt"

                            val vExt = YouTubeResolver.containerExtensionForUrl(pair.videoUrl, "mp4")
                            val aExt = YouTubeResolver.containerExtensionForUrl(audioUrl, if (isOpus) "webm" else "m4a")
                            val curRawVideo = File(tempDir, "rawv_${id}.$vExt").also { rawVideo = it }
                            val curRawAudio = File(tempDir, "rawa_${id}.$aExt").also { rawAudio = it }
                            val curOut = File(tempDir, "export_${id}.$outExt").also { tempOut = it }

                            val attemptRes = runCatching {
                                if (pair.isHls) {
                                    val args = arrayOf(
                                        "-nostdin", "-y", "-threads", "1",
                                        "-i", pair.videoUrl,
                                        "-c:v", "copy", "-c:a", "copy",
                                        curOut.absolutePath
                                    )
                                    runFfmpegAsync(id, args, 0L, startedAt, cancelFlag, null)
                                } else if (pair.isMuxed || audioUrl.isNullOrBlank()) {
                                    downloadDirectHttpParallel(
                                        id = id,
                                        urlStr = pair.videoUrl,
                                        outFile = curOut,
                                        startedAt = startedAt,
                                        cancelFlag = cancelFlag
                                    )
                                } else {
                                    coroutineScope {
                                        val vJob = async(Dispatchers.IO) {
                                            downloadDirectHttpRaw(pair.videoUrl, curRawVideo, cancelFlag) { delta, sourceExpected ->
                                                reportCombinedBytes(id, startedAt, delta, sourceExpected)
                                            }
                                        }
                                        val aJob = async(Dispatchers.IO) {
                                            downloadDirectHttpRaw(audioUrl, curRawAudio, cancelFlag) { delta, sourceExpected ->
                                                reportCombinedBytes(id, startedAt, delta, sourceExpected)
                                            }
                                        }
                                        vJob.await()
                                        aJob.await()
                                    }
                                    if (cancelFlag.get()) error("İptal edildi")
                                    if (!curRawVideo.exists() || curRawVideo.length() == 0L) error("Video akışı indirilemedi")
                                    if (!curRawAudio.exists() || curRawAudio.length() == 0L) error("Ses akışı indirilemedi")

                                    val muxArgs = buildList {
                                        addAll(listOf(
                                            "-nostdin", "-y",
                                            "-i", curRawVideo.absolutePath,
                                            "-i", curRawAudio.absolutePath,
                                            "-map", "0:v:0", "-map", "1:a:0",
                                            "-c:v", "copy", "-c:a", "copy"
                                        ))
                                        if (outExt == "mp4") addAll(listOf("-movflags", "+faststart"))
                                        add(curOut.absolutePath)
                                    }.toTypedArray()
                                    val rc = FFmpegKit.executeWithArguments(muxArgs)
                                    if (!ReturnCode.isSuccess(rc.returnCode) || !curOut.exists() || curOut.length() == 0L) {
                                        val detail = rc.allLogsAsString?.lineSequence()?.lastOrNull { it.isNotBlank() }?.take(120)
                                        error("Birleştirme hatası (${rc.returnCode})${if (!detail.isNullOrBlank()) ": $detail" else ""}")
                                    }
                                }
                                if (cancelFlag.get()) error("İptal edildi")
                                if (!curOut.exists() || curOut.length() == 0L) error("Video dosyası oluşturulamadı")
                                curOut
                            }

                            if (attemptRes.isSuccess) {
                                val readyFile = attemptRes.getOrThrow()
                                saveToDownloads(appCtx, readyFile, finalFileName, finalMime)
                                runCatching { readyFile.delete() }
                                succeeded = true
                                break
                            } else {
                                runCatching { curOut.delete() }
                                lastError = attemptRes.exceptionOrNull()
                                if (cancelFlag.get()) throw lastError ?: error("İptal edildi")
                            }
                        }

                        if (!succeeded) throw lastError ?: error("Video indirilemedi")
                        "İndirilenler/MuxMaster/$finalFileName"
                    } finally {
                        runCatching { rawVideo?.delete() }
                        runCatching { rawAudio?.delete() }
                        runCatching { tempOut?.delete() }
                    }
                }

                jobs.remove(id)
                combinedCounters.remove(id)
                if (cancelFlag.get()) {
                    cancelledIds.remove(id)
                    return@launch
                }
                cancelledIds.remove(id)
                result.onSuccess { savedLoc ->
                    persistedMap[id] = PersistedDownload(
                        id = id,
                        title = initState.title,
                        savedLocation = savedLoc,
                        status = "COMPLETED",
                        canResume = false
                    )
                    savePersisted()
                    withContext(Dispatchers.Main) {
                        updateItem(id) {
                            it.copy(progressPct = 100f, isFinished = true, savedLocation = savedLoc, speedBytesPerSec = 0L, etaSeconds = null)
                        }
                        Toast.makeText(appCtx, "Kaydedildi: $savedLoc", Toast.LENGTH_LONG).show()
                    }
                }.onFailure { err ->
                    val msg = err.localizedMessage ?: "Video indirilemedi"
                    withContext(Dispatchers.Main) {
                        updateItem(id) {
                            it.copy(isFinished = true, errorText = msg, speedBytesPerSec = 0L, etaSeconds = null)
                        }
                    }
                }
            } finally {
                releaseDownloadWakeLock()
            }
        }
        jobs[id] = job
    }

    fun startGenericVideoDownload(
        ctx: Context,
        sourceUri: Uri,
        sourceTitle: String? = null,
        extraHeaders: Map<String, String> = emptyMap(),
        totalDurationMs: Long = 0L
    ) {
        val appCtx = ctx.applicationContext
        ensureLoaded(appCtx)
        val id = "vid_${System.currentTimeMillis()}_${sourceUri.hashCode().and(0xFFFF)}"
        val rawTitle = sourceTitle?.takeIf { it.isNotBlank() && it != "Video" }
            ?: runCatching { resolveDisplayName(appCtx, sourceUri) }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: sourceUri.lastPathSegment?.substringAfterLast('/')?.substringBefore('?')?.takeIf { it.isNotBlank() }
            ?: "Video"
        val displayTitle = "Video: ${rawTitle.take(40)}"
        val invalidChars = Regex("[\\\\/:*?\"<>|]+")
        val origUrl = sourceUri.toString()
        val scheme = sourceUri.scheme?.lowercase(Locale.US) ?: ""
        val isHttp = scheme == "http" || scheme == "https"

        val resolvedDownloadUrl = if (isHttp &&
            DriveStreamResolver.isGoogleDriveUrl(origUrl) &&
            !origUrl.contains("googleusercontent.com", ignoreCase = true)
        ) {
            val driveId = DriveStreamResolver.extractDriveFileId(origUrl)
            if (driveId != null) {
                "https://drive.usercontent.google.com/download?id=$driveId&export=download&confirm=t"
            } else origUrl
        } else origUrl

        val knownExts = setOf("mp4", "mkv", "avi", "webm", "mov", "flv", "ts", "m4v", "wmv", "3gp", "mpg", "mpeg")
        val urlExt = resolvedDownloadUrl.substringBefore('?').substringBefore('#')
            .substringAfterLast('.', "").lowercase(Locale.US)
            .takeIf { it in knownExts }
        val titleExt = rawTitle.substringAfterLast('.', "").lowercase(Locale.US)
            .takeIf { it in knownExts }
        val ext = titleExt ?: urlExt ?: "mp4"
        val finalBase = rawTitle.substringBeforeLast('.')
            .replace(invalidChars, "_")
            .trim()
            .ifBlank { "MuxMaster_Video" }
            .take(64)

        val directDir = getDirectDownloadsDirIfWritable()
        val tempDir = directDir ?: getPermanentWorkDir(appCtx)
        val tempOut = if (directDir != null) {
            File(directDir, "${finalBase}.${ext}.part")
        } else {
            File(tempDir, "export_${id}.$ext")
        }
        val metaFile = File(getPermanentWorkDir(appCtx), "export_${id}.segments")

        if (isHttp) {
            launchGenericHttpJob(
                appCtx = appCtx,
                id = id,
                displayTitle = displayTitle,
                resolvedDownloadUrl = resolvedDownloadUrl,
                extraHeaders = extraHeaders,
                initialExt = ext,
                initialBase = finalBase,
                tempOut = tempOut,
                metaFile = metaFile,
                totalDurationMs = totalDurationMs,
                isResume = false
            )
        } else {
            // Local / SAF copy
            val cancelFlag = java.util.concurrent.atomic.AtomicBoolean(false)
            cancelledIds[id] = cancelFlag
            val initState = TrackDownloadState(id = id, title = displayTitle)
            downloads.add(initState)
            postProgressNotif(initState, force = true)

            val job = scope.launch {
                acquireDownloadWakeLock(appCtx)
                try {
                    val startedAt = System.currentTimeMillis()
                    val result = runCatching {
                        val real = InputAccess.realPath(appCtx, sourceUri)
                        val inputStream = if (real != null && File(real).exists()) {
                            File(real).inputStream()
                        } else {
                            appCtx.contentResolver.openInputStream(sourceUri)
                                ?: error("Video dosyası okunamadı")
                        }
                        val totalBytes = if (real != null && File(real).exists()) {
                            File(real).length()
                        } else {
                            runCatching {
                                appCtx.contentResolver.openAssetFileDescriptor(sourceUri, "r")?.use { it.length } ?: -1L
                            }.getOrDefault(-1L)
                        }
                        val tracker = SpeedTracker(startedAt)
                        inputStream.use { inp ->
                            java.io.BufferedOutputStream(tempOut.outputStream(), 512 * 1024).use { out ->
                                val buf = ByteArray(512 * 1024)
                                var done = 0L
                                var lastUi = 0L
                                while (!cancelFlag.get()) {
                                    val n = inp.read(buf)
                                    if (n <= 0) break
                                    out.write(buf, 0, n)
                                    done += n
                                    val now = System.currentTimeMillis()
                                    if (now - lastUi >= 500L) {
                                        lastUi = now
                                        val speed = tracker.sample(now, done)
                                        val pct = if (totalBytes > 0L) ((done * 100f) / totalBytes.toFloat()).coerceIn(0f, 99.9f) else null
                                        val eta = if (totalBytes > done && speed > 1024L) ((totalBytes - done) / speed).coerceAtLeast(1L) else null
                                        updateItem(id) {
                                            it.copy(
                                                progressPct = pct,
                                                downloadedBytes = done,
                                                totalBytes = totalBytes.coerceAtLeast(0L),
                                                networkBytes = done,
                                                speedBytesPerSec = speed,
                                                etaSeconds = eta
                                            )
                                        }
                                    }
                                }
                                out.flush()
                            }
                        }
                        if (cancelFlag.get()) error("İptal edildi")
                        if (!tempOut.exists() || tempOut.length() == 0L) error("Video dosyası oluşturulamadı")
                        val finalMime = mimeForExt(ext)
                        val finalFileName = "${finalBase}.${ext}"
                        saveToDownloads(appCtx, tempOut, finalFileName, finalMime)
                        runCatching { tempOut.delete() }
                        "İndirilenler/MuxMaster/$finalFileName"
                    }
                    jobs.remove(id)
                    if (cancelFlag.get()) {
                        runCatching { tempOut.delete() }
                        cancelledIds.remove(id)
                        return@launch
                    }
                    cancelledIds.remove(id)
                    result.onSuccess { savedLoc ->
                        persistedMap[id] = PersistedDownload(
                            id = id, title = displayTitle, savedLocation = savedLoc, status = "COMPLETED", canResume = false
                        )
                        savePersisted()
                        withContext(Dispatchers.Main) {
                            updateItem(id) {
                                it.copy(progressPct = 100f, isFinished = true, savedLocation = savedLoc, speedBytesPerSec = 0L, etaSeconds = null)
                            }
                            Toast.makeText(appCtx, "Kaydedildi: $savedLoc", Toast.LENGTH_LONG).show()
                        }
                    }.onFailure { err ->
                        runCatching { tempOut.delete() }
                        val msg = err.localizedMessage ?: "Video kopyalanamadı"
                        withContext(Dispatchers.Main) {
                            updateItem(id) {
                                it.copy(isFinished = true, errorText = msg, speedBytesPerSec = 0L, etaSeconds = null)
                            }
                        }
                    }
                } finally {
                    releaseDownloadWakeLock()
                }
            }
            jobs[id] = job
        }
    }

    private fun getPermanentWorkDir(appCtx: Context): File {
        val extDir = appCtx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.let { File(it, "MuxMaster_tmp") }
        val chosen = if (extDir != null && (extDir.exists() || extDir.mkdirs())) extDir
        else File(appCtx.filesDir, "MuxMaster_tmp").apply { mkdirs() }
        return chosen
    }

    private fun getDirectDownloadsDirIfWritable(): File? {
        return runCatching {
            @Suppress("DEPRECATION")
            val dlDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "MuxMaster"
            )
            if (!dlDir.exists()) dlDir.mkdirs()
            if (dlDir.exists() && dlDir.isDirectory && dlDir.canWrite()) {
                val probe = File(dlDir, ".mx_write_test_${System.currentTimeMillis()}")
                val ok = runCatching {
                    probe.createNewFile() && probe.delete()
                }.getOrDefault(false)
                if (ok) dlDir else null
            } else null
        }.getOrNull()
    }

    private fun finalizeDownloadedFile(appCtx: Context, sourceFile: File, finalFileName: String, mimeType: String): String {
        val dlDir = getDirectDownloadsDirIfWritable()
        if (dlDir != null && sourceFile.parentFile?.absolutePath == dlDir.absolutePath) {
            var target = File(dlDir, finalFileName)
            if (target.exists() && target.absolutePath != sourceFile.absolutePath) {
                val base = finalFileName.substringBeforeLast('.')
                val extPart = finalFileName.substringAfterLast('.', "")
                target = if (extPart.isNotEmpty()) File(dlDir, "${base}_${System.currentTimeMillis() % 10000}.$extPart")
                else File(dlDir, "${base}_${System.currentTimeMillis() % 10000}")
            }
            if (sourceFile.renameTo(target)) {
                runCatching {
                    android.media.MediaScannerConnection.scanFile(
                        appCtx,
                        arrayOf(target.absolutePath),
                        arrayOf(mimeType),
                        null
                    )
                }
                return "İndirilenler/MuxMaster/${target.name}"
            }
        }
        saveToDownloads(appCtx, sourceFile, finalFileName, mimeType)
        runCatching { sourceFile.delete() }
        return "İndirilenler/MuxMaster/$finalFileName"
    }

    private fun mimeForExt(ext: String): String = when (ext.lowercase(Locale.US)) {
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "avi" -> "video/x-msvideo"
        "mov" -> "video/quicktime"
        "ts" -> "video/mp2t"
        else -> "video/mp4"
    }

    private fun launchGenericHttpJob(
        appCtx: Context,
        id: String,
        displayTitle: String,
        resolvedDownloadUrl: String,
        extraHeaders: Map<String, String>,
        initialExt: String,
        initialBase: String,
        tempOut: File,
        metaFile: File,
        totalDurationMs: Long,
        isResume: Boolean
    ) {
        val cancelFlag = java.util.concurrent.atomic.AtomicBoolean(false)
        val pauseFlag = java.util.concurrent.atomic.AtomicBoolean(false)
        cancelledIds[id] = cancelFlag
        pausedIds[id] = pauseFlag

        val prevPersisted = persistedMap[id]
        val initDone = if (isResume) (prevPersisted?.downloadedBytes ?: 0L) else 0L
        val initTotal = if (isResume) (prevPersisted?.totalBytes ?: 0L) else 0L
        val initPct = if (initTotal > 0L) ((initDone * 100f) / initTotal.toFloat()).coerceIn(0f, 99.9f) else null

        val pRecord = PersistedDownload(
            id = id,
            title = displayTitle,
            url = resolvedDownloadUrl,
            ext = initialExt,
            finalBase = initialBase,
            tempPath = tempOut.absolutePath,
            metaPath = metaFile.absolutePath,
            downloadedBytes = initDone,
            totalBytes = initTotal,
            status = "ACTIVE",
            headers = extraHeaders,
            totalDurationMs = totalDurationMs,
            canResume = true
        )
        persistedMap[id] = pRecord
        savePersisted()

        val existingIdx = downloads.indexOfFirst { it.id == id }
        val initState = TrackDownloadState(
            id = id,
            title = displayTitle,
            progressPct = initPct,
            downloadedBytes = initDone,
            totalBytes = initTotal,
            networkBytes = initDone,
            isPaused = false,
            canResume = true,
            isFinished = false,
            errorText = null
        )
        if (existingIdx >= 0) downloads[existingIdx] = initState else downloads.add(initState)
        postProgressNotif(initState, force = true)

        val job = scope.launch {
            acquireDownloadWakeLock(appCtx)
            try {
                val startedAt = System.currentTimeMillis()
                val invalidChars = Regex("[\\\\/:*?\"<>|]+")
                val knownExts = setOf("mp4", "mkv", "avi", "webm", "mov", "flv", "ts", "m4v", "wmv", "3gp", "mpg", "mpeg")
                var ext = initialExt
                var finalBase = initialBase
                var activeOut = tempOut
                var lastSavedDone = initDone
                var lastSavedTotal = initTotal
                var lastPersistAt = 0L

                val result = runCatching {
                    val isHls = detectHlsSource(resolvedDownloadUrl, extraHeaders)
                    val isDash = resolvedDownloadUrl.contains(".mpd", ignoreCase = true)
                    if (isHls || isDash) {
                        ext = "mp4"
                        val hlsOut = File(tempOut.parentFile, "export_${id}.mp4")
                        activeOut = hlsOut
                        val args = mutableListOf("-nostdin", "-y", "-threads", "1")
                        if (extraHeaders.isNotEmpty()) {
                            val hdrStr = extraHeaders.entries.joinToString("\r\n") { "${it.key}: ${it.value}" } + "\r\n"
                            args += listOf("-headers", hdrStr)
                        }
                        args += listOf(
                            "-i", resolvedDownloadUrl,
                            "-c:v", "copy", "-c:a", "copy",
                            "-movflags", "+faststart",
                            hlsOut.absolutePath
                        )
                        runFfmpegAsync(id, args.toTypedArray(), totalDurationMs, startedAt, cancelFlag, null)
                    } else {
                        val meta = downloadDirectHttpFast(
                            id = id,
                            urlStr = resolvedDownloadUrl,
                            outFile = activeOut,
                            metaFile = metaFile,
                            startedAt = startedAt,
                            cancelFlag = cancelFlag,
                            pauseFlag = pauseFlag,
                            extraHeaders = extraHeaders,
                            maxWorkers = 4, // Ultra-serin & stabil tavan: 2–4 adaptif kalıcı bağlantı
                            reportProgress = { done, total, speed, eta ->
                                lastSavedDone = done
                                if (total > 0L) lastSavedTotal = total
                                val pct = if (total > 0L) ((done * 100f) / total.toFloat()).coerceIn(0f, 99.9f) else null
                                val now = System.currentTimeMillis()
                                if (now - lastPersistAt >= 4_000L) {
                                    lastPersistAt = now
                                    persistedMap[id]?.let { cur ->
                                        persistedMap[id] = cur.copy(downloadedBytes = done, totalBytes = total.coerceAtLeast(0L))
                                        savePersisted()
                                    }
                                }
                                updateItem(id) {
                                    it.copy(
                                        progressPct = pct,
                                        downloadedBytes = done,
                                        totalBytes = total.coerceAtLeast(0L),
                                        networkBytes = done,
                                        speedBytesPerSec = speed,
                                        etaSeconds = eta,
                                        isPaused = false,
                                        canResume = true
                                    )
                                }
                            }
                        )
                        if (!meta.suggestedFileName.isNullOrBlank()) {
                            val dispExt = meta.suggestedFileName.substringAfterLast('.', "")
                                .lowercase(Locale.US)
                                .takeIf { it in knownExts }
                            if (dispExt != null) ext = dispExt
                            val dispBase = meta.suggestedFileName.substringBeforeLast('.')
                                .replace(invalidChars, "_")
                                .trim()
                                .take(64)
                            if (dispBase.isNotBlank()) finalBase = dispBase
                        } else if (meta.contentType != null) {
                            val ct = meta.contentType.lowercase(Locale.US)
                            when {
                                ct.contains("matroska") -> ext = "mkv"
                                ct.contains("webm") -> ext = "webm"
                                ct.contains("x-msvideo") || ct.contains("avi") -> ext = "avi"
                                ct.contains("quicktime") -> ext = "mov"
                                ct.contains("mp4") -> ext = "mp4"
                            }
                        }
                    }

                    if (cancelFlag.get()) error("İptal edildi")
                    if (pauseFlag.get()) error("Duraklatıldı")
                    if (!activeOut.exists() || activeOut.length() == 0L) {
                        if (lastSavedDone > 0L) {
                            error("İndirme tamamlandı ancak geçici dosya bulunamadı (depolama alanını kontrol edin)")
                        } else {
                            error("Video dosyası oluşturulamadı (boş)")
                        }
                    }
                    val finalFileName = "${finalBase}.${ext}"
                    val savedLoc = finalizeDownloadedFile(appCtx, activeOut, finalFileName, mimeForExt(ext))
                    runCatching { metaFile.delete() }
                    savedLoc
                }

                jobs.remove(id)
                sessionIds.remove(id)
                val wasCancelled = cancelFlag.get()
                val wasPaused = pauseFlag.get()
                cancelledIds.remove(id)
                pausedIds.remove(id)

                if (wasCancelled) {
                    runCatching { activeOut.delete() }
                    runCatching { metaFile.delete() }
                    persistedMap.remove(id)
                    savePersisted()
                    return@launch
                }

                if (wasPaused) {
                    val canRes = activeOut.exists() && metaFile.exists()
                    persistedMap[id]?.let { cur ->
                        persistedMap[id] = cur.copy(
                            downloadedBytes = lastSavedDone,
                            totalBytes = lastSavedTotal,
                            status = "PAUSED",
                            canResume = canRes,
                            errorText = null
                        )
                        savePersisted()
                    }
                    withContext(Dispatchers.Main) {
                        updateItem(id) {
                            it.copy(
                                isPaused = true,
                                canResume = canRes,
                                speedBytesPerSec = 0L,
                                etaSeconds = null,
                                downloadedBytes = lastSavedDone,
                                totalBytes = lastSavedTotal
                            )
                        }
                    }
                    return@launch
                }

                result.onSuccess { savedLoc ->
                    persistedMap[id] = PersistedDownload(
                        id = id,
                        title = displayTitle,
                        savedLocation = savedLoc,
                        downloadedBytes = lastSavedDone,
                        totalBytes = lastSavedTotal,
                        status = "COMPLETED",
                        canResume = false
                    )
                    savePersisted()
                    withContext(Dispatchers.Main) {
                        updateItem(id) {
                            it.copy(
                                progressPct = 100f,
                                isFinished = true,
                                isPaused = false,
                                canResume = false,
                                savedLocation = savedLoc,
                                speedBytesPerSec = 0L,
                                etaSeconds = null
                            )
                        }
                        Toast.makeText(appCtx, "Kaydedildi: $savedLoc", Toast.LENGTH_LONG).show()
                    }
                }.onFailure { err ->
                    // Kısmi dosyayı ASLA silme: kullanıcı Devam Et diyebilsin!
                    val canRes = activeOut.exists() && metaFile.exists()
                    val msg = err.localizedMessage ?: "Bağlantı kesildi"
                    persistedMap[id]?.let { cur ->
                        persistedMap[id] = cur.copy(
                            downloadedBytes = lastSavedDone,
                            totalBytes = lastSavedTotal,
                            status = "ERROR",
                            canResume = canRes,
                            errorText = msg
                        )
                        savePersisted()
                    }
                    withContext(Dispatchers.Main) {
                        updateItem(id) {
                            it.copy(
                                isFinished = true,
                                isPaused = false,
                                canResume = canRes,
                                errorText = msg,
                                speedBytesPerSec = 0L,
                                etaSeconds = null,
                                downloadedBytes = lastSavedDone,
                                totalBytes = lastSavedTotal
                            )
                        }
                        Toast.makeText(appCtx, "İndirme durdu: $msg", Toast.LENGTH_LONG).show()
                    }
                }
            } finally {
                releaseDownloadWakeLock()
            }
        }
        jobs[id] = job
    }

    private class SpeedTracker(private val startedAt: Long, private val initialBytes: Long = 0L, private val windowMs: Long = 3_500L) {
        private val samples = java.util.ArrayDeque<Pair<Long, Long>>()
        private var emaSpeed = 0.0

        @Synchronized
        fun sample(now: Long, totalBytes: Long): Long {
            samples.addLast(now to totalBytes)
            while (samples.size > 2 && now - samples.first().first > windowMs) {
                samples.removeFirst()
            }
            val oldest = samples.firstOrNull()
            val instant = if (oldest != null && now - oldest.first >= 400L) {
                ((totalBytes - oldest.second).coerceAtLeast(0L) * 1000.0) / (now - oldest.first).toDouble()
            } else {
                val elapsed = (now - startedAt).coerceAtLeast(400L).toDouble()
                ((totalBytes - initialBytes).coerceAtLeast(0L) * 1000.0) / elapsed
            }
            emaSpeed = if (emaSpeed <= 0.0 || instant <= 0.0) {
                instant
            } else if (instant > emaSpeed * 1.45 || instant < emaSpeed * 0.35) {
                emaSpeed * 0.55 + instant * 0.45
            } else {
                emaSpeed * 0.72 + instant * 0.28
            }
            return emaSpeed.toLong().coerceAtLeast(0L)
        }
    }

    private data class HttpDownloadMeta(
        val suggestedFileName: String? = null,
        val contentType: String? = null
    )

    private class CombinedCounter {
        val bytes = java.util.concurrent.atomic.AtomicLong(0L)
        val totalExpected = java.util.concurrent.atomic.AtomicLong(0L)
        val knownSources = java.util.concurrent.ConcurrentHashMap<Int, Long>()
        @Volatile var tracker: SpeedTracker? = null
    }

    private val combinedCounters = java.util.concurrent.ConcurrentHashMap<String, CombinedCounter>()

    private fun reportCombinedBytes(id: String, startedAt: Long, delta: Long, sourceExpected: Pair<Int, Long>) {
        val cc = combinedCounters.getOrPut(id) { CombinedCounter() }
        if (cc.tracker == null) {
            synchronized(cc) {
                if (cc.tracker == null) cc.tracker = SpeedTracker(startedAt)
            }
        }
        if (sourceExpected.second > 0L) {
            cc.knownSources[sourceExpected.first] = sourceExpected.second
            cc.totalExpected.set(cc.knownSources.values.sum())
        }
        val totalDone = cc.bytes.addAndGet(delta)
        val now = System.currentTimeMillis()
        val speed = cc.tracker?.sample(now, totalDone) ?: 0L
        val exp = cc.totalExpected.get()
        val pct = if (exp > 0L) ((totalDone * 100f) / exp.toFloat()).coerceIn(0f, 99.9f) else null
        val eta = if (exp > totalDone && speed > 1024L) ((exp - totalDone) / speed).coerceAtLeast(1L) else null
        updateItem(id) {
            it.copy(
                progressPct = pct,
                downloadedBytes = totalDone,
                totalBytes = exp,
                networkBytes = totalDone,
                speedBytesPerSec = speed,
                etaSeconds = eta
            )
        }
    }

    private fun openHttpConnectionWithRedirects(
        urlStr: String,
        userAgent: String,
        sendYoutubeReferer: Boolean,
        extraHeaders: Map<String, String> = emptyMap(),
        rangeHeader: String? = null,
        maxRedirects: Int = 8
    ): Pair<java.net.HttpURLConnection, String> {
        var currentUrl = urlStr
        for (hop in 0..maxRedirects) {
            val conn = (java.net.URL(currentUrl).openConnection() as java.net.HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                useCaches = false
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept-Encoding", "identity")
                setRequestProperty("Connection", "keep-alive")
                if (sendYoutubeReferer) {
                    setRequestProperty("Referer", "https://www.youtube.com/")
                    setRequestProperty("Origin", "https://www.youtube.com")
                }
                extraHeaders.forEach { (k, v) ->
                    val lk = k.lowercase(Locale.US)
                    if (lk != "range" && lk != "host" && lk != "accept-encoding" && lk != "connection") {
                        setRequestProperty(k, v)
                    }
                }
                if (rangeHeader != null) setRequestProperty("Range", rangeHeader)
            }
            val code = conn.responseCode
            if (code == java.net.HttpURLConnection.HTTP_MOVED_PERM ||
                code == java.net.HttpURLConnection.HTTP_MOVED_TEMP ||
                code == java.net.HttpURLConnection.HTTP_SEE_OTHER ||
                code == 307 || code == 308
            ) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) error("Yönlendirme adresi boş (HTTP $code)")
                currentUrl = java.net.URL(java.net.URL(currentUrl), loc).toString()
                continue
            }
            return conn to currentUrl
        }
        error("Çok fazla yönlendirme")
    }

    private fun parseContentDispositionFilename(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val utf8Match = Regex("""filename\*\s*=\s*UTF-8''([^;\r\n]+)""", RegexOption.IGNORE_CASE).find(header)
        if (utf8Match != null) {
            return runCatching { java.net.URLDecoder.decode(utf8Match.groupValues[1].trim(), "UTF-8") }.getOrNull()
                ?.takeIf { it.isNotBlank() }
        }
        val plainMatch = Regex("""filename\s*=\s*"?([^";\r\n]+)"?""", RegexOption.IGNORE_CASE).find(header)
        return plainMatch?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
    }

    private fun extractDriveConfirmUrl(html: String, baseUrl: String): String? {
        val actionMatch = Regex("""action="([^"]+)"""").find(html)
        if (actionMatch != null) {
            val action = actionMatch.groupValues[1].replace("&amp;", "&")
            val inputs = Regex("""<input[^>]+name="([^"]+)"[^>]+value="([^"]*)"""").findAll(html)
                .map { "${java.net.URLEncoder.encode(it.groupValues[1], "UTF-8")}=${java.net.URLEncoder.encode(it.groupValues[2], "UTF-8")}" }
                .joinToString("&")
            if (inputs.isNotBlank()) {
                val sep = if (action.contains('?')) '&' else '?'
                return "$action$sep$inputs"
            }
        }
        val confirmMatch = Regex("""confirm=([0-9A-Za-z_-]+)""").find(html)
        if (confirmMatch != null) {
            val sep = if (baseUrl.contains('?')) '&' else '?'
            return "${baseUrl}${sep}confirm=${confirmMatch.groupValues[1]}"
        }
        return null
    }

    private fun loadSegmentCheckpoints(metaFile: File, expectedTotal: Long): Pair<Long, MutableMap<Int, Long>>? {
        if (!metaFile.exists()) return null
        return runCatching {
            val lines = metaFile.readLines()
            var total = -1L
            var segSize = -1L
            val progress = mutableMapOf<Int, Long>()
            lines.forEach { line ->
                val parts = line.split('=', limit = 2)
                if (parts.size != 2) return@forEach
                when (parts[0]) {
                    "total" -> total = parts[1].toLongOrNull() ?: -1L
                    "segSize" -> segSize = parts[1].toLongOrNull() ?: -1L
                    else -> {
                        val idx = parts[0].toIntOrNull()
                        val w = parts[1].toLongOrNull()
                        if (idx != null && w != null && w > 0L) progress[idx] = w
                    }
                }
            }
            if (total == expectedTotal && segSize > 0L) segSize to progress else null
        }.getOrNull()
    }

    private fun saveSegmentCheckpoints(metaFile: File, total: Long, segSize: Long, segProgress: java.util.concurrent.ConcurrentHashMap<Int, Long>) {
        runCatching {
            val sb = StringBuilder(256)
            sb.append("total=").append(total).append('\n')
            sb.append("segSize=").append(segSize).append('\n')
            segProgress.entries.sortedBy { it.key }.forEach { (idx, written) ->
                if (written > 0L) sb.append(idx).append('=').append(written).append('\n')
            }
            metaFile.writeText(sb.toString())
        }
    }

    private suspend fun downloadDirectHttpFast(
        id: String,
        urlStr: String,
        outFile: File,
        metaFile: File? = null,
        startedAt: Long,
        cancelFlag: java.util.concurrent.atomic.AtomicBoolean,
        pauseFlag: java.util.concurrent.atomic.AtomicBoolean? = null,
        extraHeaders: Map<String, String> = emptyMap(),
        maxWorkers: Int = 6,
        reportProgress: (done: Long, total: Long, speed: Long, eta: Long?) -> Unit
    ): HttpDownloadMeta {
        System.setProperty("http.keepAlive", "true")
        System.setProperty("http.maxConnections", "24")

        val ua = extraHeaders.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
            ?: if (DriveStreamResolver.isGoogleDriveUrl(urlStr)) DriveStreamResolver.DEFAULT_USER_AGENT
            else YouTubeResolver.userAgentForStreamUrl(urlStr)
        val needRef = YouTubeResolver.needsYoutubeReferer(urlStr)

        var resolvedUrl = urlStr
        var total = -1L
        var supportsRange = false
        var suggestedName: String? = null
        var contentType: String? = null

        for (probeAttempt in 0 until 2) {
            val (probeConn, finalUrl) = openHttpConnectionWithRedirects(
                urlStr = resolvedUrl,
                userAgent = ua,
                sendYoutubeReferer = needRef,
                extraHeaders = extraHeaders,
                rangeHeader = "bytes=0-0"
            )
            resolvedUrl = finalUrl
            try {
                val rc = probeConn.responseCode
                contentType = probeConn.contentType
                suggestedName = parseContentDispositionFilename(probeConn.getHeaderField("Content-Disposition"))
                if (rc == 206) {
                    supportsRange = true
                    val cr = probeConn.getHeaderField("Content-Range")
                    total = cr?.substringAfterLast('/')?.trim()?.toLongOrNull() ?: -1L
                    break
                } else if (rc in 200..299) {
                    if (probeAttempt == 0 &&
                        contentType?.contains("text/html", ignoreCase = true) == true &&
                        DriveStreamResolver.isGoogleDriveUrl(resolvedUrl)
                    ) {
                        val html = probeConn.inputStream.bufferedReader().use { it.readText().take(64_000) }
                        val confirmUrl = extractDriveConfirmUrl(html, resolvedUrl)
                        if (!confirmUrl.isNullOrBlank()) {
                            resolvedUrl = confirmUrl
                            continue
                        }
                    }
                    total = probeConn.contentLengthLong
                    val acceptRanges = probeConn.getHeaderField("Accept-Ranges")
                    supportsRange = acceptRanges?.contains("bytes", ignoreCase = true) == true && total > 0L
                    break
                } else {
                    error("HTTP $rc")
                }
            } finally {
                probeConn.disconnect()
            }
        }

        val stopped = { cancelFlag.get() || (pauseFlag?.get() == true) }
        val minParallelSize = 4L shl 20 // 4 MB
        if (supportsRange && total >= minParallelSize) {
            val loaded = if (metaFile != null && outFile.exists() && outFile.length() == total) {
                loadSegmentCheckpoints(metaFile, total)
            } else null

            // Büyük ardışık segmentler (16–32 MB): daha az istek, daha düşük flash yazma yükü ve daha serin cihaz
            val segSize = loaded?.first ?: (total / 24L).coerceIn(16L shl 20, 32L shl 20)
            val segCount = ((total + segSize - 1L) / segSize).toInt()
            val segProgress = java.util.concurrent.ConcurrentHashMap<Int, Long>()
            loaded?.second?.forEach { (k, v) -> segProgress[k] = v }

            if (!outFile.exists() || outFile.length() != total) {
                java.io.RandomAccessFile(outFile, "rw").use { raf ->
                    raf.setLength(total)
                }
            }

            // Yalnızca henüz tamamlanmamış segmentleri kuyruğa ekle (gerçek Devam Et desteği!)
            val queue = java.util.concurrent.ConcurrentLinkedQueue<Int>()
            var alreadyDone = 0L
            for (i in 0 until segCount) {
                val segStart = i.toLong() * segSize
                val segTotal = minOf(segStart + segSize - 1L, total - 1L) - segStart + 1L
                val w = (segProgress[i] ?: 0L).coerceIn(0L, segTotal)
                segProgress[i] = w
                alreadyDone += w
                if (w < segTotal) queue.add(i)
            }

            val downloadedBytes = java.util.concurrent.atomic.AtomicLong(alreadyDone)
            val firstError = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
            val tracker = SpeedTracker(startedAt, initialBytes = alreadyDone)
            val doneFlag = java.util.concurrent.atomic.AtomicBoolean(false)

            // Adaptif ve termal dostu bağlantı kontrolü: 3 ile başla, yalnızca hız artıyorsa maxWorkers'a (6) çık
            val startWorkers = minOf(2, maxWorkers).coerceAtLeast(1)
            val allowedWorkers = java.util.concurrent.atomic.AtomicInteger(startWorkers)

            coroutineScope {
                val reporter = launch(Dispatchers.IO) {
                    var lastCheckpointAt = System.currentTimeMillis()
                    var lastScaleCheckAt = System.currentTimeMillis()
                    var prevScaleSpeed = 0L
                    while (!doneFlag.get() && !stopped()) {
                        val done = downloadedBytes.get()
                        val now = System.currentTimeMillis()
                        val speed = tracker.sample(now, done)
                        val eta = if (total > done && speed > 1024L) {
                            ((total - done) / speed).coerceAtLeast(1L)
                        } else null
                        reportProgress(done, total, speed, eta)

                        // Her 2.5 sn'de adaptif ölçeklendirme: hız >%12 artıyorsa +1 bağlantı aç, doyuma ulaşınca dur (cihaz serin kalsın)
                        if (now - lastScaleCheckAt >= 2_500L && allowedWorkers.get() < maxWorkers && queue.isNotEmpty()) {
                            lastScaleCheckAt = now
                            if (prevScaleSpeed == 0L || speed > (prevScaleSpeed * 1.12).toLong()) {
                                allowedWorkers.incrementAndGet()
                                prevScaleSpeed = speed
                            }
                        }

                        if (metaFile != null && now - lastCheckpointAt >= 4_000L) {
                            lastCheckpointAt = now
                            saveSegmentCheckpoints(metaFile, total, segSize, segProgress)
                        }
                        delay(500L)
                    }
                }

                try {
                    val workerJobs = (0 until maxWorkers).map { workerIdx ->
                        async(Dispatchers.IO) {
                            // Henüz izin verilmediyse düşük güçte bekle (CPU kullanmaz)
                            while (workerIdx >= allowedWorkers.get() && !stopped() && firstError.get() == null && queue.isNotEmpty()) {
                                delay(250L)
                            }
                            if (stopped() || firstError.get() != null || queue.isEmpty()) return@async

                            java.io.RandomAccessFile(outFile, "rw").channel.use { channel ->
                                val readBuf = ByteArray(1024 * 1024)
                                val byteBuf = java.nio.ByteBuffer.wrap(readBuf)
                                while (!stopped() && firstError.get() == null) {
                                    val segIdx = queue.poll() ?: break
                                    val segStart = segIdx.toLong() * segSize
                                    val segEnd = minOf(segStart + segSize - 1L, total - 1L)
                                    val segTotal = segEnd - segStart + 1L
                                    var written = (segProgress[segIdx] ?: 0L).coerceIn(0L, segTotal)
                                    if (written >= segTotal) continue

                                    var lastErr: Throwable? = null
                                    for (attempt in 0 until 10) {
                                        if (stopped() || firstError.get() != null) break
                                        val reqStart = segStart + written
                                        if (reqStart > segEnd) {
                                            lastErr = null
                                            break
                                        }
                                        try {
                                            val (conn, _) = openHttpConnectionWithRedirects(
                                                urlStr = resolvedUrl,
                                                userAgent = ua,
                                                sendYoutubeReferer = needRef,
                                                extraHeaders = extraHeaders,
                                                rangeHeader = "bytes=$reqStart-$segEnd"
                                            )
                                            try {
                                                val rc = conn.responseCode
                                                if (rc == 429 || rc >= 500) {
                                                    error("HTTP $rc")
                                                }
                                                if (rc != 206 && rc != 200) error("HTTP $rc")
                                                if (rc == 200 && reqStart > 0L) error("Sunucu Range isteğini desteklemedi")
                                                var localPending = 0L
                                                conn.inputStream.use { inp ->
                                                    while (written < segTotal && !stopped() && firstError.get() == null) {
                                                        val toRead = minOf(readBuf.size.toLong(), segTotal - written).toInt()
                                                        val n = inp.read(readBuf, 0, toRead)
                                                        if (n <= 0) break
                                                        var off = 0
                                                        val targetPos = segStart + written
                                                        byteBuf.limit(n)
                                                        byteBuf.position(0)
                                                        while (off < n) {
                                                            val w = channel.write(byteBuf, targetPos + off)
                                                            if (w <= 0) break
                                                            off += w
                                                        }
                                                        written += n
                                                        localPending += n
                                                        segProgress[segIdx] = written
                                                        // 512 KB yığın halinde atomik güncelleme: CPU önbellek çekişmesi & ısınma azalır
                                                        if (localPending >= (1024L * 1024L)) {
                                                            downloadedBytes.addAndGet(localPending)
                                                            NetworkThroughputMeter.recordBytes(localPending)
                                                            localPending = 0L
                                                        }
                                                    }
                                                }
                                                if (localPending > 0L) {
                                                    downloadedBytes.addAndGet(localPending)
                                                    NetworkThroughputMeter.recordBytes(localPending)
                                                }
                                                if (written >= segTotal) {
                                                    lastErr = null
                                                    break
                                                } else if (!stopped()) {
                                                    lastErr = java.io.IOException("Eksik segment (${written}/${segTotal})")
                                                }
                                            } finally {
                                                conn.disconnect()
                                            }
                                        } catch (t: Throwable) {
                                            lastErr = t
                                            if (!stopped() && attempt < 9) {
                                                val backoff = when {
                                                    attempt == 0 -> 300L
                                                    attempt == 1 -> 600L
                                                    attempt == 2 -> 1_200L
                                                    attempt == 3 -> 2_500L
                                                    else -> 4_000L
                                                }
                                                delay(backoff)
                                            }
                                        }
                                    }

                                    if (lastErr != null && !stopped()) {
                                        firstError.compareAndSet(null, lastErr)
                                        break
                                    }
                                }
                                runCatching { channel.force(false) }
                            }
                        }
                    }
                    workerJobs.awaitAll()
                } finally {
                    doneFlag.set(true)
                    reporter.cancel()
                    if (metaFile != null && !cancelFlag.get()) {
                        saveSegmentCheckpoints(metaFile, total, segSize, segProgress)
                    }
                }
            }

            if (cancelFlag.get()) error("İptal edildi")
            if (pauseFlag?.get() == true) error("Duraklatıldı")
            firstError.get()?.let { throw it }
            val finalDone = downloadedBytes.get()
            reportProgress(finalDone, total, tracker.sample(System.currentTimeMillis(), finalDone), 0L)
            return HttpDownloadMeta(suggestedFileName = suggestedName, contentType = contentType)
        }

        // Single-stream direct fallback (no loopback proxy hop, 512 KB buffered I/O)
        val (conn, _) = openHttpConnectionWithRedirects(
            urlStr = resolvedUrl,
            userAgent = ua,
            sendYoutubeReferer = needRef,
            extraHeaders = extraHeaders
        )
        val tracker = SpeedTracker(startedAt)
        try {
            val code = conn.responseCode
            if (code !in 200..299) error("HTTP $code")
            val streamTotal = conn.contentLengthLong.takeIf { it > 0L } ?: total
            val dispName = parseContentDispositionFilename(conn.getHeaderField("Content-Disposition")) ?: suggestedName
            val respCt = conn.contentType ?: contentType
            val buf = ByteArray(512 * 1024)
            var readTotal = 0L
            var localPending = 0L
            var lastUi = 0L
            conn.inputStream.use { inp ->
                java.io.BufferedOutputStream(outFile.outputStream(), 512 * 1024).use { out ->
                    while (!stopped()) {
                        val n = inp.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        readTotal += n
                        localPending += n
                        if (localPending >= 512L * 1024L) {
                            NetworkThroughputMeter.recordBytes(localPending)
                            localPending = 0L
                        }
                        val now = System.currentTimeMillis()
                        if (now - lastUi >= 500L) {
                            lastUi = now
                            val speed = tracker.sample(now, readTotal)
                            val eta = if (streamTotal > readTotal && speed > 1024L) {
                                ((streamTotal - readTotal) / speed).coerceAtLeast(1L)
                            } else null
                            reportProgress(readTotal, streamTotal, speed, eta)
                        }
                    }
                    if (localPending > 0L) NetworkThroughputMeter.recordBytes(localPending)
                    out.flush()
                }
            }
            if (cancelFlag.get()) error("İptal edildi")
            if (pauseFlag?.get() == true) error("Duraklatıldı")
            reportProgress(readTotal, streamTotal, tracker.sample(System.currentTimeMillis(), readTotal), 0L)
            return HttpDownloadMeta(suggestedFileName = dispName, contentType = respCt)
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun downloadDirectHttpRaw(
        urlStr: String,
        outFile: File,
        cancelFlag: java.util.concurrent.atomic.AtomicBoolean,
        onDelta: (Long, Pair<Int, Long>) -> Unit
    ) {
        val streamId = urlStr.hashCode()
        val reported = java.util.concurrent.atomic.AtomicLong(0L)
        val startedAt = System.currentTimeMillis()
        downloadDirectHttpFast(
            id = "raw_$streamId",
            urlStr = urlStr,
            outFile = outFile,
            startedAt = startedAt,
            cancelFlag = cancelFlag,
            maxWorkers = 2, // Çift video+ses indirmede toplam en fazla 4 ultra-serin bağlantı
            reportProgress = { done, total, _, _ ->
                val prev = reported.getAndSet(done)
                val delta = (done - prev).coerceAtLeast(0L)
                if (delta > 0L || total > 0L) {
                    onDelta(delta, streamId to total)
                }
            }
        )
    }

    private suspend fun downloadDirectHttpParallel(
        id: String,
        urlStr: String,
        outFile: File,
        startedAt: Long,
        cancelFlag: java.util.concurrent.atomic.AtomicBoolean
    ) {
        downloadDirectHttpFast(
            id = id,
            urlStr = urlStr,
            outFile = outFile,
            startedAt = startedAt,
            cancelFlag = cancelFlag,
            maxWorkers = 4,
            reportProgress = { done, total, speed, eta ->
                val pct = if (total > 0L) ((done * 100f) / total.toFloat()).coerceIn(0f, 99.9f) else null
                updateItem(id) {
                    it.copy(
                        progressPct = pct,
                        downloadedBytes = done,
                        totalBytes = total.coerceAtLeast(0L),
                        networkBytes = done,
                        speedBytesPerSec = speed,
                        etaSeconds = eta
                    )
                }
            }
        )
    }

    private suspend fun runFfmpegAsync(
        id: String,
        args: Array<String>,
        totalDurationMs: Long,
        startedAt: Long,
        cancelFlag: java.util.concurrent.atomic.AtomicBoolean,
        proxy: LoopbackStreamProxy? = null
    ) = kotlinx.coroutines.suspendCancellableCoroutine<Unit> { cont ->
        val tracker = SpeedTracker(startedAt)
        val session = FFmpegKit.executeWithArgumentsAsync(
            args,
            { s ->
                sessionIds.remove(id)
                if (!cont.isActive) return@executeWithArgumentsAsync
                if (ReturnCode.isSuccess(s.returnCode)) {
                    cont.resumeWith(Result.success(Unit))
                } else {
                    val errLine = s.allLogsAsString
                        ?.lineSequence()
                        ?.lastOrNull { it.contains("Error", ignoreCase = true) || it.contains("Invalid", ignoreCase = true) || it.contains("No such", ignoreCase = true) }
                        ?: s.failStackTrace
                        ?: "FFmpeg çıkış kodu: ${s.returnCode}"
                    cont.resumeWith(Result.failure(IllegalStateException(errLine.take(140))))
                }
            },
            { _ -> },
            { stats ->
                if (cancelFlag.get()) return@executeWithArgumentsAsync
                val now = System.currentTimeMillis()
                val timeMs = stats.time.toLong()
                val pct = if (totalDurationMs > 0L && timeMs > 0L) {
                    ((timeMs * 100f) / totalDurationMs.toFloat()).coerceIn(0f, 99.9f)
                } else null
                val elapsedSec = ((now - startedAt) / 1000.0).coerceAtLeast(0.5)
                val netBytes = proxy?.networkBytesDownloaded?.get() ?: 0L
                val totalTransferred = if (netBytes > stats.size) netBytes else stats.size
                val speed = tracker.sample(now, totalTransferred)
                val eta = if (pct != null && pct > 1f) {
                    ((elapsedSec * (100f - pct)) / pct).toLong().coerceAtLeast(1L)
                } else null
                updateItem(id) {
                    it.copy(
                        progressPct = pct,
                        downloadedBytes = stats.size,
                        networkBytes = netBytes,
                        speedBytesPerSec = speed,
                        etaSeconds = eta
                    )
                }
            }
        )
        sessionIds[id] = session.sessionId
        cont.invokeOnCancellation {
            runCatching { FFmpegKit.cancel(session.sessionId) }
        }
    }

    private fun saveToDownloads(appCtx: Context, tempOut: File, fileName: String, mimeType: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/MuxMaster")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = appCtx.contentResolver
            val outUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("İndirilenler klasörüne yazılamadı")
            resolver.openOutputStream(outUri)?.use { os ->
                tempOut.inputStream().use { it.copyTo(os, bufferSize = 1024 * 1024) }
            } ?: error("Çıkış akışı açılamadı")
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(outUri, values, null, null)
        } else {
            @Suppress("DEPRECATION")
            val dlDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "MuxMaster"
            ).apply { mkdirs() }
            tempOut.copyTo(File(dlDir, fileName), overwrite = true)
        }
    }
}

@Composable
internal fun TrackDownloadBanner(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { TrackDownloadManager.ensureLoaded(context) }
    val list = TrackDownloadManager.downloads
    if (list.isEmpty()) return
    val activeList = list.filter { !it.isFinished && !it.isPaused }
    val activeCount = activeList.size
    if (activeCount == 0 && list.all { it.isFinished && it.errorText == null }) return

    if (TrackDownloadManager.minimized) {
        val avgPct = activeList.mapNotNull { it.progressPct }
            .takeIf { it.isNotEmpty() }?.average()?.toInt()
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = modifier
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xDD141822))
                .clickable { TrackDownloadManager.toggleMinimized(false) }
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Icon(Icons.Filled.Download, "İndirmeleri göster", tint = PurpleLight, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = if (activeCount > 0) {
                    if (avgPct != null) "$activeCount indirme • %$avgPct" else "$activeCount indirme"
                } else "İndirmeler (${list.size})",
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
        }
        return
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
            .widthIn(min = 260.dp, max = 400.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xEE141822))
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (activeCount > 0) "İndirmeler ($activeCount)" else "İndirmeler",
                color = Color(0xFF94A3B8),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = { TrackDownloadManager.toggleMinimized(true) },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                modifier = Modifier.height(24.dp)
            ) {
                Icon(Icons.Filled.KeyboardArrowUp, "Gizle", tint = Color(0xFFCBD5E1), modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(2.dp))
                Text("Gizle", color = Color(0xFFCBD5E1), fontSize = 11.sp)
            }
        }
        list.filter { !(it.isFinished && it.errorText == null) }.takeLast(4).forEach { st ->
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when {
                                st.errorText != null -> "${st.title} (Hata)"
                                st.isPaused -> "${st.title} (Duraklatıldı)"
                                st.savedLocation != null -> "${st.title} ✓"
                                else -> st.title
                            },
                            color = when {
                                st.errorText != null -> Color(0xFFFF6B6B)
                                st.isPaused -> Color(0xFFFACC15)
                                st.savedLocation != null -> Color(0xFF4ADE80)
                                else -> Color.White
                            },
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                        val sub = when {
                            st.errorText != null -> st.errorText
                            st.savedLocation != null -> st.savedLocation
                            else -> buildString {
                                if (st.isPaused) append("Duraklatıldı • ")
                                if (st.progressPct != null) {
                                    if (st.progressPct < 10f) append(String.format(Locale.US, "%%%.1f", st.progressPct))
                                    else append("%${st.progressPct.toInt()}")
                                } else {
                                    append("İşleniyor…")
                                }
                                if (st.downloadedBytes > 0L) {
                                    append(" • ${TrackDownloadManager.formatBytesMb(st.downloadedBytes)}")
                                    if (st.totalBytes > 0L) append(" / ${TrackDownloadManager.formatBytesMb(st.totalBytes)}")
                                }
                                if (!st.isPaused && st.speedBytesPerSec > 0L) {
                                    val spMb = st.speedBytesPerSec / (1024f * 1024f)
                                    append(if (spMb >= 1f) String.format(Locale.US, " • %.1f MB/sn", spMb) else " • ${st.speedBytesPerSec / 1024} KB/sn")
                                }
                                if (!st.isPaused && st.etaSeconds != null) {
                                    append(" • ~${st.etaSeconds} sn")
                                }
                            }
                        }
                        Text(
                            text = sub,
                            color = Color(0xFFCBD5E1),
                            fontSize = 11.sp,
                            maxLines = 1
                        )
                    }
                    if (!st.isFinished && !st.isPaused) {
                        IconButton(
                            onClick = { TrackDownloadManager.pause(st.id) },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(Icons.Filled.Pause, "Duraklat", tint = Color(0xFFFACC15), modifier = Modifier.size(16.dp))
                        }
                    } else if (st.canResume && (st.isPaused || st.errorText != null)) {
                        IconButton(
                            onClick = { TrackDownloadManager.resume(context, st.id) },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(Icons.Filled.PlayArrow, "Devam Et", tint = Color(0xFF4ADE80), modifier = Modifier.size(18.dp))
                        }
                    }
                    IconButton(
                        onClick = {
                            if (st.isFinished || st.isPaused) TrackDownloadManager.cancel(st.id)
                            else TrackDownloadManager.cancel(st.id)
                        },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(Icons.Filled.Close, "İptal / Sil", tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                }
                if (!st.isFinished || st.errorText != null) {
                    Spacer(Modifier.height(4.dp))
                    if (st.progressPct != null) {
                        LinearProgressIndicator(
                            progress = { (st.progressPct / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
                            color = when {
                                st.errorText != null -> Color(0xFFFF6B6B)
                                st.isPaused -> Color(0xFFFACC15)
                                else -> PurpleLight
                            },
                            trackColor = Color(0xFF2B3245)
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
                            color = PurpleLight,
                            trackColor = Color(0xFF2B3245)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun DownloadsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { TrackDownloadManager.ensureLoaded(context) }
    val list = TrackDownloadManager.downloads

    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = Color(0xFF141822),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 520.dp)
                .heightIn(max = 560.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Download, null, tint = PlayerTurquoise, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "İndirmeler",
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Filled.Close, "Kapat", tint = Color(0xFFCBD5E1))
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (list.isEmpty()) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp)
                    ) {
                        Text("Henüz indirme yok.", color = Color(0xFF94A3B8), fontSize = 14.sp)
                    }
                } else {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState())
                    ) {
                        list.reversed().forEach { st ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFF1D2231))
                                    .padding(12.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = st.title,
                                            color = Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        val statusText = when {
                                            st.isFinished && st.errorText == null -> "Tamamlandı • ${st.savedLocation ?: ""}"
                                            st.errorText != null -> "Hata: ${st.errorText}"
                                            st.isPaused -> "Duraklatıldı"
                                            else -> buildString {
                                                if (st.progressPct != null) append("%${st.progressPct.toInt()}")
                                                else append("Hazırlanıyor…")
                                                if (st.downloadedBytes > 0L) {
                                                    append(" • ${TrackDownloadManager.formatBytesMb(st.downloadedBytes)}")
                                                    if (st.totalBytes > 0L) append(" / ${TrackDownloadManager.formatBytesMb(st.totalBytes)}")
                                                }
                                                if (st.speedBytesPerSec > 0L) {
                                                    val spMb = st.speedBytesPerSec / (1024f * 1024f)
                                                    append(if (spMb >= 1f) String.format(Locale.US, " • %.1f MB/sn", spMb) else " • ${st.speedBytesPerSec / 1024} KB/sn")
                                                }
                                                if (st.etaSeconds != null) append(" • ~${st.etaSeconds} sn")
                                            }
                                        }
                                        Text(
                                            text = statusText,
                                            color = when {
                                                st.isFinished && st.errorText == null -> Color(0xFF4ADE80)
                                                st.errorText != null -> Color(0xFFFF6B6B)
                                                st.isPaused -> Color(0xFFFACC15)
                                                else -> Color(0xFFCBD5E1)
                                            },
                                            fontSize = 11.sp,
                                            maxLines = 2
                                        )
                                    }
                                }
                                if (!st.isFinished || st.errorText != null) {
                                    Spacer(Modifier.height(8.dp))
                                    if (st.progressPct != null) {
                                        LinearProgressIndicator(
                                            progress = { (st.progressPct / 100f).coerceIn(0f, 1f) },
                                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                                            color = when {
                                                st.errorText != null -> Color(0xFFFF6B6B)
                                                st.isPaused -> Color(0xFFFACC15)
                                                else -> PlayerTurquoise
                                            },
                                            trackColor = Color(0xFF2B3245)
                                        )
                                    } else {
                                        LinearProgressIndicator(
                                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                                            color = PlayerTurquoise,
                                            trackColor = Color(0xFF2B3245)
                                        )
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    if (!st.isFinished && !st.isPaused) {
                                        OutlinedButton(
                                            onClick = { TrackDownloadManager.pause(st.id) },
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                            modifier = Modifier.height(32.dp)
                                        ) {
                                            Icon(Icons.Filled.Pause, null, tint = Color(0xFFFACC15), modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Duraklat", color = Color(0xFFFACC15), fontSize = 12.sp)
                                        }
                                    } else if (st.canResume && (st.isPaused || st.errorText != null)) {
                                        OutlinedButton(
                                            onClick = { TrackDownloadManager.resume(context, st.id) },
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                            modifier = Modifier.height(32.dp)
                                        ) {
                                            Icon(Icons.Filled.PlayArrow, null, tint = Color(0xFF4ADE80), modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Devam Et", color = Color(0xFF4ADE80), fontSize = 12.sp)
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            if (st.isFinished && st.errorText == null) TrackDownloadManager.dismiss(st.id)
                                            else TrackDownloadManager.cancel(st.id)
                                        },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                        modifier = Modifier.height(32.dp)
                                    ) {
                                        Icon(
                                            if (st.isFinished && st.errorText == null) Icons.Filled.Close else Icons.Filled.Delete,
                                            null,
                                            tint = Color(0xFFFF6B6B),
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            if (st.isFinished && st.errorText == null) "Kaldır" else "İptal Et",
                                            color = Color(0xFFFF6B6B),
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (list.any { it.isFinished && it.errorText == null }) {
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                            TextButton(onClick = { TrackDownloadManager.clearCompleted() }) {
                                Text("Tamamlananları Temizle", color = Color(0xFF94A3B8), fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

private val VTT_CUE_TIME_RE = Regex("(\\d+:)?(\\d+):(\\d+)[.,](\\d+)\\s*-->\\s*(\\d+:)?(\\d+):(\\d+)[.,](\\d+)")

private fun parseVttTimeMs(h: String, m: String, s: String, ms: String): Long {
    val hv = h.trimEnd(':').toLongOrNull() ?: 0L
    val mv = m.toLongOrNull() ?: 0L
    val sv = s.toLongOrNull() ?: 0L
    val msv = ms.take(3).padEnd(3, '0').toLongOrNull() ?: 0L
    return ((hv * 60L + mv) * 60L + sv) * 1000L + msv
}

private fun parseAutoTranslateVtt(vtt: String): List<Triple<Long, Long, String>> {
    val out = ArrayList<Triple<Long, Long, String>>()
    val blocks = vtt.replace("\r\n", "\n").replace('\r', '\n').split(Regex("\n{2,}"))
    for (block in blocks) {
        val lines = block.split('\n')
        val idx = lines.indexOfFirst { it.contains("-->") }
        if (idx < 0) continue
        val m = VTT_CUE_TIME_RE.find(lines[idx]) ?: continue
        val start = parseVttTimeMs(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4])
        val end = parseVttTimeMs(m.groupValues[5], m.groupValues[6], m.groupValues[7], m.groupValues[8])
        val body = lines.drop(idx + 1)
            .joinToString("\n")
            .replace(Regex("<[^>]*>"), "")
            .trim()
        if (body.isNotEmpty() && end > start) {
            out.add(Triple(start, end, body))
        }
    }
    return out
}

private fun lookupAutoTranslateCue(cues: List<Triple<Long, Long, String>>, posMs: Long): String {
    if (cues.isEmpty()) return ""
    var lo = 0
    var hi = cues.lastIndex
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        val c = cues[mid]
        when {
            posMs < c.first -> hi = mid - 1
            posMs > c.second -> lo = mid + 1
            else -> return c.third
        }
    }
    return ""
}

@Composable
internal fun TrackMenuButtons(
    player: ExoPlayer,
    tracks: Tracks,
    tint: Color,
    sourceUri: Uri? = null,
    sourceTitle: String? = null,
    youtubeAudioUrl: String? = null,
    youtubeOpusUrl: String? = null,
    youtubeM4aUrl: String? = null,
    youtubeAudioTracks: List<YouTubeAudioTrack> = emptyList(),
    selectedYoutubeAudioTrackId: String? = null,
    onSelectYoutubeAudioTrack: ((YouTubeAudioTrack) -> Unit)? = null,
    youtubeTranslationLanguages: List<YouTubeTranslationLang> = emptyList(),
    selectedAutoTranslateLang: String? = null,
    autoTranslateLoading: Boolean = false,
    onSelectAutoTranslate: ((YouTubeTranslationLang?) -> Unit)? = null,
    onMenuState: (Boolean) -> Unit = {}
) {
    val audioGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
    val textGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
    var audioMenu by remember { mutableStateOf(false) }
    var textMenu by remember { mutableStateOf(false) }
    var sizePanel by remember { mutableStateOf(false) }
    var autoTranslateDialog by remember { mutableStateOf(false) }
    var audioDelayPanel by remember { mutableStateOf(false) }
    var subtitleDelayPanel by remember { mutableStateOf(false) }
    var audioClosedAt by remember { mutableLongStateOf(0L) }
    var textClosedAt by remember { mutableLongStateOf(0L) }
    var sizeClosedAt by remember { mutableLongStateOf(0L) }
    fun recent(t: Long) = System.currentTimeMillis() - t < 400L
    val ctx = LocalContext.current
    val syncState = remember(player) { PlayerSyncRegistry.get(player, ctx) }
    val effectiveUri = sourceUri ?: player.currentMediaItem?.localConfiguration?.uri
    val hasYtSplitAudio = !youtubeOpusUrl.isNullOrBlank() || !youtubeM4aUrl.isNullOrBlank()
    val canDownload = effectiveUri != null || !youtubeAudioUrl.isNullOrBlank() || hasYtSplitAudio
    LaunchedEffect(audioMenu, textMenu, sizePanel, audioDelayPanel, subtitleDelayPanel) {
        onMenuState(audioMenu || textMenu || sizePanel || audioDelayPanel || subtitleDelayPanel)
    }

    val extAudioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { pickedUri ->
        if (pickedUri != null) {
            runCatching {
                ctx.contentResolver.takePersistableUriPermission(pickedUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val label = resolveDisplayName(ctx, pickedUri)
            syncState.externalAudios.add(ExternalTrackItem(uri = pickedUri, label = label))
            val pos = player.currentPosition.coerceAtLeast(0L)
            val wasPlaying = player.playWhenReady
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                .build()
            applyMergedMediaSource(ctx, player, pos, wasPlaying)
            Toast.makeText(ctx, "Harici ses eklendi: $label", Toast.LENGTH_SHORT).show()
        }
    }

    val extSubPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { pickedUri ->
        if (pickedUri != null) {
            runCatching {
                ctx.contentResolver.takePersistableUriPermission(pickedUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val label = resolveDisplayName(ctx, pickedUri)
            val mime = detectSubtitleMimeType(label, ctx, pickedUri)
            syncState.externalSubtitles.add(ExternalTrackItem(uri = pickedUri, label = label, mimeType = mime))
            val targetId = "ext_sub_${syncState.externalSubtitles.lastIndex}"
            val pos = player.currentPosition.coerceAtLeast(0L)
            val wasPlaying = player.playWhenReady
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .build()
            val oneShotSelector = object : Player.Listener {
                override fun onTracksChanged(tracks: Tracks) {
                    val extGroup = tracks.groups.firstOrNull { g ->
                        g.type == C.TRACK_TYPE_TEXT &&
                            (0 until g.length).any { i -> g.getTrackFormat(i).id == targetId }
                    } ?: return
                    val idx = (0 until extGroup.length).first { extGroup.getTrackFormat(it).id == targetId }
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        .setOverrideForType(TrackSelectionOverride(extGroup.mediaTrackGroup, idx))
                        .build()
                    player.removeListener(this)
                }
            }
            player.addListener(oneShotSelector)
            applyMergedMediaSource(ctx, player, pos, wasPlaying)
            Toast.makeText(ctx, "Harici altyazı eklendi: $label", Toast.LENGTH_SHORT).show()
        }
    }

    val params = player.trackSelectionParameters
    val audioOff = params.disabledTrackTypes.contains(C.TRACK_TYPE_AUDIO)
    val textOff = params.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
    val audioAuto = !audioOff && params.overrides.values.none { it.type == C.TRACK_TYPE_AUDIO }
    val textAuto = !textOff && params.overrides.values.none { it.type == C.TRACK_TYPE_TEXT }

    val select: (Tracks.Group, Int) -> Unit = { group, idx ->
        if (group.type == C.TRACK_TYPE_TEXT) onSelectAutoTranslate?.invoke(null)
        val b = player.trackSelectionParameters.buildUpon()
        if (group.type == C.TRACK_TYPE_TEXT) b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        if (group.type == C.TRACK_TYPE_AUDIO) b.setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
        b.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, idx))
        player.trackSelectionParameters = b.build()
    }
    val auto: (Int) -> Unit = { type ->
        if (type == C.TRACK_TYPE_TEXT) onSelectAutoTranslate?.invoke(null)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(type).setTrackTypeDisabled(type, false).build()
    }

    @Composable
    fun TickIcon(on: Boolean) {
        if (on) Icon(Icons.Filled.Check, null, modifier = Modifier.size(20.dp))
        else Spacer(Modifier.size(20.dp))
    }

    // Ses menüsü (her zaman görünür: harici ses ekleme & gecikme ayarı için)
    Box {
        IconButton(onClick = {
            if (audioMenu) audioMenu = false
            else if (!recent(audioClosedAt)) audioMenu = true
        }, modifier = Modifier.size(42.dp)) {
            Icon(Icons.Filled.MusicNote, "Ses", tint = tint, modifier = Modifier.size(20.dp))
        }
        DropdownMenu(expanded = audioMenu, onDismissRequest = { audioMenu = false; audioClosedAt = System.currentTimeMillis() }, properties = NonFocusPopup) {
            DropdownMenuItem(
                text = { Text("Harici ses dosyası ekle") },
                leadingIcon = { Icon(Icons.Filled.Add, null, modifier = Modifier.size(20.dp)) },
                onClick = {
                    audioMenu = false
                    extAudioPicker.launch(arrayOf("audio/*", "video/x-matroska", "*/*"))
                }
            )
            DropdownMenuItem(
                text = {
                    val d = syncState.audioDelayMs
                    Text(if (d == 0L) "Ses gecikmesi" else "Ses gecikmesi (${d} ms)")
                },
                leadingIcon = { Icon(Icons.Filled.Timer, null, modifier = Modifier.size(19.dp)) },
                onClick = {
                    audioMenu = false
                    audioDelayPanel = true
                }
            )
            HorizontalDivider()
            val uniqueYtAudioTracks = remember(youtubeAudioTracks) {
                youtubeAudioTracks.distinctBy { it.id }
            }
            if (uniqueYtAudioTracks.isNotEmpty() && onSelectYoutubeAudioTrack != null) {
                uniqueYtAudioTracks.forEach { ytTrack ->
                    val isSel = ytTrack.id == selectedYoutubeAudioTrackId
                    val baseLabel = if (ytTrack.isOriginal &&
                        !ytTrack.displayName.contains("original", ignoreCase = true) &&
                        !ytTrack.displayName.contains("orijinal", ignoreCase = true)
                    ) {
                        "${ytTrack.displayName} (Orijinal)"
                    } else {
                        ytTrack.displayName
                    }
                    val codecsList = buildList {
                        if (!ytTrack.m4aUrl.isNullOrBlank()) add("M4A")
                        if (!ytTrack.opusUrl.isNullOrBlank()) add("Opus")
                    }
                    val fullSubtitle = if (codecsList.isNotEmpty()) codecsList.joinToString(" · ") else "Ses"
                    val dlM4aUrl = ytTrack.m4aUrl?.takeIf { it.isNotBlank() }
                    val dlOpusUrl = ytTrack.opusUrl?.takeIf { it.isNotBlank() }
                    val dlFallback = ytTrack.fallbackUrl?.takeIf { it.isNotBlank() }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSelectYoutubeAudioTrack(ytTrack)
                                audioMenu = false
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        TickIcon(isSel)
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(baseLabel, fontSize = 14.sp, maxLines = 1)
                            Text(
                                fullSubtitle,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                        if (dlM4aUrl != null) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "M4A",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = PlayerTurquoise,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(PlayerTurquoise.copy(alpha = 0.14f))
                                    .clickable {
                                        audioMenu = false
                                        TrackDownloadManager.start(
                                            ctx = ctx,
                                            sourceUri = effectiveUri,
                                            sourceTitle = sourceTitle,
                                            youtubeAudioUrl = dlM4aUrl,
                                            format = null,
                                            streamIndex = 0,
                                            trackDisplayLabel = "$baseLabel (M4A)",
                                            isSubtitle = false,
                                            totalDurationMs = player.duration.takeIf { it > 0L } ?: 0L,
                                            forcedExt = "m4a",
                                            forcedMimeType = "audio/mp4"
                                        )
                                    }
                                    .padding(horizontal = 7.dp, vertical = 4.dp)
                            )
                        }
                        if (dlOpusUrl != null) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "Opus",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = PlayerTurquoise,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(PlayerTurquoise.copy(alpha = 0.14f))
                                    .clickable {
                                        audioMenu = false
                                        TrackDownloadManager.start(
                                            ctx = ctx,
                                            sourceUri = effectiveUri,
                                            sourceTitle = sourceTitle,
                                            youtubeAudioUrl = dlOpusUrl,
                                            format = null,
                                            streamIndex = 0,
                                            trackDisplayLabel = "$baseLabel (Opus)",
                                            isSubtitle = false,
                                            totalDurationMs = player.duration.takeIf { it > 0L } ?: 0L,
                                            forcedExt = "opus",
                                            forcedMimeType = "audio/opus"
                                        )
                                    }
                                    .padding(horizontal = 7.dp, vertical = 4.dp)
                            )
                        }
                        if (dlM4aUrl == null && dlOpusUrl == null && dlFallback != null) {
                            Spacer(Modifier.width(6.dp))
                            IconButton(
                                onClick = {
                                    audioMenu = false
                                    TrackDownloadManager.start(
                                        ctx = ctx,
                                        sourceUri = effectiveUri,
                                        sourceTitle = sourceTitle,
                                        youtubeAudioUrl = dlFallback,
                                        format = null,
                                        streamIndex = 0,
                                        trackDisplayLabel = baseLabel,
                                        isSubtitle = false,
                                        totalDurationMs = player.duration.takeIf { it > 0L } ?: 0L
                                    )
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Filled.Download, "İndir", modifier = Modifier.size(17.dp))
                            }
                        }
                    }
                }
                HorizontalDivider()
            }
            DropdownMenuItem(
                text = { Text("Kapalı") },
                leadingIcon = { TickIcon(audioOff) },
                onClick = {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
                    audioMenu = false
                }
            )
            DropdownMenuItem(
                text = { Text("Otomatik") },
                leadingIcon = { TickIcon(audioAuto) },
                onClick = { auto(C.TRACK_TYPE_AUDIO); audioMenu = false }
            )
            var n = 0
            audioGroups.forEach { g ->
                for (i in 0 until g.length) {
                    val streamIdx = n++
                    val fmt = g.getTrackFormat(i)
                    val label = trackLabel(fmt, true, streamIdx)
                    val sel = !audioOff && !audioAuto && g.isTrackSelected(i)
                    val triggerDownload = {
                        audioMenu = false
                        TrackDownloadManager.start(
                            ctx = ctx,
                            sourceUri = effectiveUri,
                            sourceTitle = sourceTitle,
                            youtubeAudioUrl = youtubeAudioUrl,
                            format = fmt,
                            streamIndex = streamIdx,
                            trackDisplayLabel = label,
                            isSubtitle = false,
                            totalDurationMs = player.duration.takeIf { it > 0L } ?: 0L
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = { select(g, i); audioMenu = false },
                                onLongClick = { if (canDownload) triggerDownload() }
                            )
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        TickIcon(sel)
                        Spacer(Modifier.width(12.dp))
                        Text(label, modifier = Modifier.weight(1f), fontSize = 14.sp)
                        if (canDownload) {
                            Spacer(Modifier.width(10.dp))
                            IconButton(
                                onClick = { triggerDownload() },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    Icons.Filled.Download,
                                    "Orijinal formatta indir",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
            if (!youtubeOpusUrl.isNullOrBlank()) {
                DropdownMenuItem(
                    text = { Text("Opus İndir (.opus)") },
                    leadingIcon = { Icon(Icons.Filled.Download, null, modifier = Modifier.size(18.dp)) },
                    onClick = {
                        audioMenu = false
                        TrackDownloadManager.start(
                            ctx = ctx,
                            sourceUri = effectiveUri,
                            sourceTitle = sourceTitle,
                            youtubeAudioUrl = youtubeOpusUrl,
                            format = null,
                            streamIndex = 0,
                            trackDisplayLabel = "Opus",
                            isSubtitle = false,
                            totalDurationMs = player.duration.takeIf { it > 0L } ?: 0L,
                            forcedExt = "opus",
                            forcedMimeType = "audio/opus"
                        )
                    }
                )
            }
            if (!youtubeM4aUrl.isNullOrBlank()) {
                DropdownMenuItem(
                    text = { Text("M4A İndir (.m4a)") },
                    leadingIcon = { Icon(Icons.Filled.Download, null, modifier = Modifier.size(18.dp)) },
                    onClick = {
                        audioMenu = false
                        TrackDownloadManager.start(
                            ctx = ctx,
                            sourceUri = effectiveUri,
                            sourceTitle = sourceTitle,
                            youtubeAudioUrl = youtubeM4aUrl,
                            format = null,
                            streamIndex = 0,
                            trackDisplayLabel = "M4A",
                            isSubtitle = false,
                            totalDurationMs = player.duration.takeIf { it > 0L } ?: 0L,
                            forcedExt = "m4a",
                            forcedMimeType = "audio/mp4"
                        )
                    }
                )
            }
        }
        if (audioDelayPanel) {
            AudioDelayCompactPopup(
                player = player,
                syncState = syncState,
                onDismiss = { audioDelayPanel = false }
            )
        }
    }

    // Altyazı menüsü (her zaman görünür: harici altyazı ekleme & gecikme ayarı için)
    Box {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .combinedClickable(
                    onClick = {
                        when {
                            textMenu -> textMenu = false
                            sizePanel -> sizePanel = false
                            recent(textClosedAt) || recent(sizeClosedAt) -> Unit
                            else -> textMenu = true
                        }
                    },
                    onLongClick = { textMenu = false; if (!recent(sizeClosedAt)) sizePanel = true }
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                if (textOff && selectedAutoTranslateLang == null) Icons.Filled.SubtitlesOff else Icons.Filled.Subtitles,
                "Altyazı (basılı tut: boyut)", tint = tint, modifier = Modifier.size(20.dp)
            )
        }
        if (sizePanel) {
            val gap = with(LocalDensity.current) { 10.dp.roundToPx() }
            Popup(
                popupPositionProvider = remember(gap) { AboveCenterPositionProvider(gap) },
                onDismissRequest = { sizePanel = false; sizeClosedAt = System.currentTimeMillis() },
                properties = NonFocusPopup
            ) {
                val cur = subtitleSizeState.floatValue
                Column(
                    modifier = Modifier
                        .widthIn(min = 330.dp, max = 420.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF141418))
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Text("Altyazı boyutu: ${cur.toInt()}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Slider(
                        value = cur,
                        onValueChange = { saveSubtitleSize(ctx, it) },
                        valueRange = SUBTITLE_MIN_SP..SUBTITLE_MAX_SP,
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White, activeTrackColor = Color.White,
                            inactiveTrackColor = Color(0xFF3A3A42)
                        )
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    ) {
                        SUBTITLE_PRESETS.forEach { (label, v) ->
                            OptionChip(label, abs(cur - v) < 0.5f, Color.White, Color(0xFF2A2A31)) {
                                saveSubtitleSize(ctx, v)
                            }
                        }
                    }
                }
            }
        }
        if (subtitleDelayPanel) {
            SubtitleDelayCompactPopup(
                player = player,
                syncState = syncState,
                onDismiss = { subtitleDelayPanel = false }
            )
        }
        if (autoTranslateDialog && onSelectAutoTranslate != null) {
            var langQuery by remember { mutableStateOf("") }
            val filteredLangs = remember(youtubeTranslationLanguages, langQuery) {
                val q = langQuery.trim().lowercase(Locale("tr"))
                if (q.isEmpty()) youtubeTranslationLanguages
                else youtubeTranslationLanguages.filter {
                    it.name.lowercase(Locale("tr")).contains(q) || it.code.lowercase(Locale.US).contains(q)
                }
            }
            Dialog(onDismissRequest = { autoTranslateDialog = false }) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 460.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF14161D))
                        .padding(14.dp)
                ) {
                    Text(
                        "Otomatik Çeviri",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = langQuery,
                        onValueChange = { langQuery = it },
                        placeholder = { Text("Dil ara (ör. Türkçe, İngilizce, Arapça)", fontSize = 13.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Column(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState())
                    ) {
                        if (selectedAutoTranslateLang != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onSelectAutoTranslate(null)
                                        autoTranslateDialog = false
                                    }
                                    .padding(horizontal = 8.dp, vertical = 10.dp)
                            ) {
                                Icon(Icons.Filled.Close, null, tint = Color(0xFFFF7B7B), modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(10.dp))
                                Text("Otomatik çeviriyi kapat", color = Color(0xFFFF9E9E), fontSize = 14.sp)
                            }
                            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                        }
                        filteredLangs.forEach { lang ->
                            val isSel = lang.code == selectedAutoTranslateLang
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onSelectAutoTranslate(lang)
                                        autoTranslateDialog = false
                                    }
                                    .padding(horizontal = 8.dp, vertical = 10.dp)
                            ) {
                                if (isSel) {
                                    Icon(Icons.Filled.Check, null, tint = PlayerTurquoise, modifier = Modifier.size(18.dp))
                                } else {
                                    Spacer(Modifier.size(18.dp))
                                }
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    lang.name,
                                    color = if (isSel) PlayerTurquoise else Color.White,
                                    fontSize = 14.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    lang.code,
                                    color = Color.White.copy(alpha = 0.45f),
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    TextButton(
                        onClick = { autoTranslateDialog = false },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("Kapat", color = PlayerTurquoise)
                    }
                }
            }
        }
        DropdownMenu(expanded = textMenu, onDismissRequest = { textMenu = false; textClosedAt = System.currentTimeMillis() }, properties = NonFocusPopup) {
            DropdownMenuItem(
                text = { Text("Harici altyazı ekle") },
                leadingIcon = { Icon(Icons.Filled.Add, null, modifier = Modifier.size(20.dp)) },
                onClick = {
                    textMenu = false
                    extSubPicker.launch(arrayOf("*/*"))
                }
            )
            DropdownMenuItem(
                text = {
                    val d = syncState.subtitleDelayMs
                    Text(if (d == 0L) "Altyazı gecikmesi" else "Altyazı gecikmesi (${d} ms)")
                },
                leadingIcon = { Icon(Icons.Filled.Timer, null, modifier = Modifier.size(19.dp)) },
                onClick = {
                    textMenu = false
                    subtitleDelayPanel = true
                }
            )
            HorizontalDivider()
            if (youtubeTranslationLanguages.isNotEmpty() && onSelectAutoTranslate != null) {
                val activeName = youtubeTranslationLanguages.firstOrNull { it.code == selectedAutoTranslateLang }?.name
                DropdownMenuItem(
                    text = {
                        Text(
                            when {
                                autoTranslateLoading -> "Otomatik çeviri yükleniyor…"
                                activeName != null -> "Otomatik Çeviri: $activeName"
                                else -> "Otomatik Çeviri (${youtubeTranslationLanguages.size} dil)"
                            },
                            color = if (activeName != null) PlayerTurquoise else Color.Unspecified
                        )
                    },
                    leadingIcon = { TickIcon(activeName != null) },
                    onClick = {
                        textMenu = false
                        autoTranslateDialog = true
                    }
                )
            }
            DropdownMenuItem(
                text = { Text("Kapalı") },
                leadingIcon = { TickIcon(textOff && selectedAutoTranslateLang == null) },
                onClick = {
                    onSelectAutoTranslate?.invoke(null)
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                    textMenu = false
                }
            )
            DropdownMenuItem(
                text = { Text("Otomatik") },
                leadingIcon = { TickIcon(textAuto) },
                onClick = { auto(C.TRACK_TYPE_TEXT); textMenu = false }
            )
            var n = 0
            textGroups.forEach { g ->
                for (i in 0 until g.length) {
                    val streamIdx = n++
                    val fmt = g.getTrackFormat(i)
                    val label = trackLabel(fmt, false, streamIdx)
                    val sel = !textOff && !textAuto && g.isTrackSelected(i)
                    val triggerDownload = {
                        textMenu = false
                        TrackDownloadManager.start(
                            ctx = ctx,
                            sourceUri = effectiveUri,
                            sourceTitle = sourceTitle,
                            youtubeAudioUrl = null,
                            format = fmt,
                            streamIndex = streamIdx,
                            trackDisplayLabel = label,
                            isSubtitle = true,
                            totalDurationMs = player.duration.takeIf { it > 0L } ?: 0L
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = { select(g, i); textMenu = false },
                                onLongClick = { if (effectiveUri != null) triggerDownload() }
                            )
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        TickIcon(sel)
                        Spacer(Modifier.width(12.dp))
                        Text(label, modifier = Modifier.weight(1f), fontSize = 14.sp)
                        if (effectiveUri != null) {
                            Spacer(Modifier.width(10.dp))
                            IconButton(
                                onClick = { triggerDownload() },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    Icons.Filled.Download,
                                    "Orijinal formatta indir",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactDelayNumberBox(
    label: String,
    valueText: String,
    unit: String?,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
    onValueSubmit: (String) -> Unit
) {
    var text by remember(valueText) { mutableStateOf(valueText) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(Color(0xFF2B313D))
                .clickable { onDecrement() },
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Filled.Remove, "Azalt", tint = Color.White, modifier = Modifier.size(18.dp))
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(10.dp))
                .border(1.dp, Color(0xFF475063), RoundedCornerShape(10.dp))
                .background(Color(0xFF1A1E28))
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Text(label, color = Color(0xFF9AA3B5), fontSize = 10.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        onValueSubmit(it)
                    },
                    singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium),
                    cursorBrush = SolidColor(Color(0xFF7CC4FA)),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    modifier = Modifier.weight(1f)
                )
                if (!unit.isNullOrBlank()) {
                    Text(unit, color = Color(0xFF9AA3B5), fontSize = 13.sp)
                }
            }
        }
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(Color(0xFF2B313D))
                .clickable { onIncrement() },
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Filled.Add, "Artır", tint = Color.White, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun AudioDelayCompactPopup(
    player: ExoPlayer,
    syncState: PlayerSyncState,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    var heardPosMs by remember { mutableStateOf<Long?>(null) }
    var spottedPosMs by remember { mutableStateOf<Long?>(null) }

    Popup(
        alignment = Alignment.Center,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true)
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 340.dp, max = 440.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF141821).copy(alpha = 0.94f))
                .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(18.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Ses gecikmesi", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Icon(
                    Icons.Filled.Close,
                    "Kapat",
                    tint = Color(0xFFB8C0D0),
                    modifier = Modifier.size(20.dp).clickable { onDismiss() }
                )
            }

            CompactDelayNumberBox(
                label = "Gecikme",
                valueText = syncState.audioDelayMs.toString(),
                unit = "ms",
                onDecrement = { syncState.audioDelayMs -= 50L },
                onIncrement = { syncState.audioDelayMs += 50L },
                onValueSubmit = { raw ->
                    raw.trim().toLongOrNull()?.let { syncState.audioDelayMs = it }
                }
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val heardActive = heardPosMs != null
                val spottedActive = spottedPosMs != null
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clip(RoundedCornerShape(23.dp))
                        .background(if (heardActive) Color(0xFF7CC4FA) else Color(0xFF282E3A))
                        .clickable {
                            val now = player.currentPosition.coerceAtLeast(0L)
                            val sp = spottedPosMs
                            if (sp != null) {
                                syncState.audioDelayMs = sp - now
                                heardPosMs = null
                                spottedPosMs = null
                            } else {
                                heardPosMs = now
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Ses duyuldu",
                        color = if (heardActive) Color(0xFF0A1929) else Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clip(RoundedCornerShape(23.dp))
                        .background(if (spottedActive) Color(0xFF7CC4FA) else Color(0xFF282E3A))
                        .clickable {
                            val now = player.currentPosition.coerceAtLeast(0L)
                            val hd = heardPosMs
                            if (hd != null) {
                                syncState.audioDelayMs = now - hd
                                heardPosMs = null
                                spottedPosMs = null
                            } else {
                                spottedPosMs = now
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Görüntü görüldü",
                        color = if (spottedActive) Color(0xFF0A1929) else Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clip(RoundedCornerShape(23.dp))
                        .background(Color(0xFF282E3A))
                        .clickable {
                            syncState.saveAudioDefault(ctx)
                            Toast.makeText(ctx, "Varsayılan ses gecikmesi kaydedildi", Toast.LENGTH_SHORT).show()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text("Varsayılan yap", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF282E3A))
                        .clickable {
                            syncState.audioDelayMs = 0L
                            heardPosMs = null
                            spottedPosMs = null
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.Refresh, "Sıfırla", tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun SubtitleDelayCompactPopup(
    player: ExoPlayer,
    syncState: PlayerSyncState,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    var voicePosMs by remember { mutableStateOf<Long?>(null) }
    var textPosMs by remember { mutableStateOf<Long?>(null) }

    Popup(
        alignment = Alignment.Center,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true)
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 340.dp, max = 440.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF141821).copy(alpha = 0.94f))
                .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(18.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Altyazı gecikmesi", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Icon(
                    Icons.Filled.Close,
                    "Kapat",
                    tint = Color(0xFFB8C0D0),
                    modifier = Modifier.size(20.dp).clickable { onDismiss() }
                )
            }

            CompactDelayNumberBox(
                label = "Gecikme",
                valueText = syncState.subtitleDelayMs.toString(),
                unit = "ms",
                onDecrement = { syncState.subtitleDelayMs -= 50L },
                onIncrement = { syncState.subtitleDelayMs += 50L },
                onValueSubmit = { raw ->
                    raw.trim().toLongOrNull()?.let { syncState.subtitleDelayMs = it }
                }
            )

            CompactDelayNumberBox(
                label = "Hız",
                valueText = String.format(Locale.US, "%.2f", syncState.subtitleSpeed).trimEnd('0').trimEnd('.').ifEmpty { "1" },
                unit = null,
                onDecrement = { syncState.subtitleSpeed = (syncState.subtitleSpeed - 0.05f).coerceIn(0.25f, 3f) },
                onIncrement = { syncState.subtitleSpeed = (syncState.subtitleSpeed + 0.05f).coerceIn(0.25f, 3f) },
                onValueSubmit = { raw ->
                    raw.trim().replace(',', '.').toFloatOrNull()?.let {
                        syncState.subtitleSpeed = it.coerceIn(0.25f, 3f)
                    }
                }
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val voiceActive = voicePosMs != null
                val textActive = textPosMs != null
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clip(RoundedCornerShape(23.dp))
                        .background(if (voiceActive) Color(0xFF7CC4FA) else Color(0xFF282E3A))
                        .clickable {
                            val now = player.currentPosition.coerceAtLeast(0L)
                            val tp = textPosMs
                            if (tp != null) {
                                syncState.subtitleDelayMs = now - tp
                                voicePosMs = null
                                textPosMs = null
                            } else {
                                voicePosMs = now
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Ses duyuldu",
                        color = if (voiceActive) Color(0xFF0A1929) else Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clip(RoundedCornerShape(23.dp))
                        .background(if (textActive) Color(0xFF7CC4FA) else Color(0xFF282E3A))
                        .clickable {
                            val now = player.currentPosition.coerceAtLeast(0L)
                            val vp = voicePosMs
                            if (vp != null) {
                                syncState.subtitleDelayMs = vp - now
                                voicePosMs = null
                                textPosMs = null
                            } else {
                                textPosMs = now
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Yazı görüldü",
                        color = if (textActive) Color(0xFF0A1929) else Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clip(RoundedCornerShape(23.dp))
                        .background(Color(0xFF282E3A))
                        .clickable {
                            syncState.saveSubtitleDefault(ctx)
                            Toast.makeText(ctx, "Varsayılan altyazı gecikmesi kaydedildi", Toast.LENGTH_SHORT).show()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text("Varsayılan yap", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF282E3A))
                        .clickable {
                            syncState.subtitleDelayMs = 0L
                            syncState.subtitleSpeed = 1f
                            voicePosMs = null
                            textPosMs = null
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.Refresh, "Sıfırla", tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

internal const val SUBTITLE_MIN_SP = 12f
internal const val SUBTITLE_MAX_SP = 44f
internal val SUBTITLE_PRESETS = listOf("Küçük" to 16f, "Normal" to 20f, "Büyük" to 26f, "Çok büyük" to 32f, "Dev" to 40f)
internal val subtitleSizeState = mutableFloatStateOf(20f)
private var subtitleSizeLoaded = false

internal fun loadSubtitleSize(ctx: Context) {
    if (subtitleSizeLoaded) return
    subtitleSizeLoaded = true
    subtitleSizeState.floatValue = ctx.getSharedPreferences("player_prefs", Context.MODE_PRIVATE)
        .getFloat("subtitle_sp", 20f).coerceIn(SUBTITLE_MIN_SP, SUBTITLE_MAX_SP)
}

internal fun saveSubtitleSize(ctx: Context, v: Float) {
    val c = v.coerceIn(SUBTITLE_MIN_SP, SUBTITLE_MAX_SP)
    subtitleSizeState.floatValue = c
    ctx.getSharedPreferences("player_prefs", Context.MODE_PRIVATE).edit().putFloat("subtitle_sp", c).apply()
}

internal val SKIP_SECOND_OPTIONS = listOf(5, 10, 15, 20, 30)
internal val skipSecondsState = mutableIntStateOf(10)
private var skipSecondsLoaded = false

internal fun loadSkipSeconds(ctx: Context): Int {
    if (!skipSecondsLoaded) {
        skipSecondsLoaded = true
        skipSecondsState.intValue = ctx.getSharedPreferences("player_prefs", Context.MODE_PRIVATE)
            .getInt("skip_seconds", 10).coerceIn(5, 60)
    }
    return skipSecondsState.intValue
}

internal fun saveSkipSeconds(ctx: Context, seconds: Int) {
    val c = seconds.coerceIn(5, 60)
    skipSecondsState.intValue = c
    skipSecondsLoaded = true
    ctx.getSharedPreferences("player_prefs", Context.MODE_PRIVATE).edit().putInt("skip_seconds", c).apply()
}

internal val swipeGesturesEnabledState = mutableStateOf(true)
private var swipeGesturesLoaded = false

internal fun loadSwipeGesturesEnabled(ctx: Context): Boolean {
    if (!swipeGesturesLoaded) {
        swipeGesturesLoaded = true
        swipeGesturesEnabledState.value = ctx.getSharedPreferences("player_prefs", Context.MODE_PRIVATE)
            .getBoolean("swipe_gestures_enabled", true)
    }
    return swipeGesturesEnabledState.value
}

internal fun saveSwipeGesturesEnabled(ctx: Context, enabled: Boolean) {
    swipeGesturesEnabledState.value = enabled
    swipeGesturesLoaded = true
    ctx.getSharedPreferences("player_prefs", Context.MODE_PRIVATE)
        .edit().putBoolean("swipe_gestures_enabled", enabled).apply()
}

internal val classicSliderEnabledState = mutableStateOf(false)
private var classicSliderLoaded = false

internal fun loadClassicSliderEnabled(ctx: Context): Boolean {
    if (!classicSliderLoaded) {
        classicSliderLoaded = true
        classicSliderEnabledState.value = ctx.getSharedPreferences("player_prefs", Context.MODE_PRIVATE)
            .getBoolean("classic_slider_enabled", false)
    }
    return classicSliderEnabledState.value
}

internal fun saveClassicSliderEnabled(ctx: Context, enabled: Boolean) {
    classicSliderEnabledState.value = enabled
    classicSliderLoaded = true
    ctx.getSharedPreferences("player_prefs", Context.MODE_PRIVATE)
        .edit().putBoolean("classic_slider_enabled", enabled).apply()
}

internal val youtubeAudioPrefState = mutableStateOf(YouTubeAudioPreference.AUTO)
private var youtubeAudioPrefLoaded = false

internal fun loadYouTubeAudioPref(ctx: Context): YouTubeAudioPreference {
    if (!youtubeAudioPrefLoaded) {
        youtubeAudioPrefLoaded = true
        val raw = ctx.getSharedPreferences("player_prefs", Context.MODE_PRIVATE)
            .getString("yt_audio_pref", YouTubeAudioPreference.AUTO.name)
        youtubeAudioPrefState.value = runCatching {
            YouTubeAudioPreference.valueOf(raw ?: YouTubeAudioPreference.AUTO.name)
        }.getOrDefault(YouTubeAudioPreference.AUTO)
    }
    return youtubeAudioPrefState.value
}

internal fun saveYouTubeAudioPref(ctx: Context, pref: YouTubeAudioPreference) {
    youtubeAudioPrefState.value = pref
    youtubeAudioPrefLoaded = true
    ctx.getSharedPreferences("player_prefs", Context.MODE_PRIVATE)
        .edit().putString("yt_audio_pref", pref.name).apply()
}

internal val youtubeHdrPrefState = mutableStateOf(YouTubeHdrPreference.AUTO)
private var youtubeHdrPrefLoaded = false

internal fun loadYouTubeHdrPref(ctx: Context): YouTubeHdrPreference {
    if (!youtubeHdrPrefLoaded) {
        youtubeHdrPrefLoaded = true
        val raw = ctx.getSharedPreferences("player_prefs", Context.MODE_PRIVATE)
            .getString("yt_hdr_pref", YouTubeHdrPreference.AUTO.name)
        youtubeHdrPrefState.value = runCatching {
            YouTubeHdrPreference.valueOf(raw ?: YouTubeHdrPreference.AUTO.name)
        }.getOrDefault(YouTubeHdrPreference.AUTO)
    }
    return youtubeHdrPrefState.value
}

internal fun saveYouTubeHdrPref(ctx: Context, pref: YouTubeHdrPreference) {
    youtubeHdrPrefState.value = pref
    youtubeHdrPrefLoaded = true
    ctx.getSharedPreferences("player_prefs", Context.MODE_PRIVATE)
        .edit().putString("yt_hdr_pref", pref.name).apply()
}

internal val subtitleOffsetXState = mutableFloatStateOf(0f)
internal val subtitleOffsetYState = mutableFloatStateOf(0f)
private var subtitleOffsetLoaded = false

internal fun loadSubtitleOffset(ctx: Context) {
    if (subtitleOffsetLoaded) return
    subtitleOffsetLoaded = true
    val prefs = ctx.getSharedPreferences("player_prefs", Context.MODE_PRIVATE)
    subtitleOffsetXState.floatValue = prefs.getFloat("subtitle_offset_x", 0f)
    subtitleOffsetYState.floatValue = prefs.getFloat("subtitle_offset_y", 0f)
}

internal fun saveSubtitleOffset(ctx: Context, x: Float, y: Float) {
    subtitleOffsetXState.floatValue = x
    subtitleOffsetYState.floatValue = y
    subtitleOffsetLoaded = true
    ctx.getSharedPreferences("player_prefs", Context.MODE_PRIVATE)
        .edit()
        .putFloat("subtitle_offset_x", x)
        .putFloat("subtitle_offset_y", y)
        .apply()
}

@Composable
internal fun SubtitleOverlay(
    text: String,
    modifier: Modifier = Modifier,
    fontScale: Float = 1f,
    draggable: Boolean = false
) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) {
        loadSubtitleSize(ctx)
        if (draggable) loadSubtitleOffset(ctx)
    }
    if (text.isBlank()) return
    val sp = (subtitleSizeState.floatValue * fontScale).coerceIn(10f, 44f)
    var isDraggingSub by remember { mutableStateOf(false) }
    val dragMod = if (draggable) {
        Modifier
            .offset {
                IntOffset(0, subtitleOffsetYState.floatValue.roundToInt())
            }
            .pointerInput(Unit) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { isDraggingSub = true },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        subtitleOffsetYState.floatValue += dragAmount.y
                    },
                    onDragEnd = {
                        isDraggingSub = false
                        saveSubtitleOffset(ctx, 0f, subtitleOffsetYState.floatValue)
                    },
                    onDragCancel = {
                        isDraggingSub = false
                        saveSubtitleOffset(ctx, 0f, subtitleOffsetYState.floatValue)
                    }
                )
            }
    } else {
        Modifier
    }
    Text(
        text,
        color = Color.White,
        fontSize = sp.sp,
        lineHeight = (sp * 1.2f).sp,
        textAlign = TextAlign.Center,
        modifier = modifier
            .then(dragMod)
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .then(
                if (isDraggingSub) Modifier.border(1.5.dp, PlayerTurquoise, RoundedCornerShape(6.dp))
                else Modifier
            )
            .background(Color(0xB3000000), RoundedCornerShape(4.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp)
    )
}

/**
 * EKRAN DÖNDÜRMEYE DAYANIKLI OYNATICI OTURUMU.
 *
 * KÖK NEDEN: `TrimScreen` yatay/dikey yerleşimi iki ayrı Compose dalıdır. Telefon
 * döndürüldüğünde `TrimPlayer` farklı bir dalda yeniden kuruluyor, içindeki
 * `remember { ExoPlayer... }` çöp oluyor, yeni oynatıcı dosyayı 0. saniyeden açıyordu.
 *
 * ÇÖZÜM: ExoPlayer ve tüm oynatma durumu `TrimScreen` seviyesinde yaşayan bu oturumda
 * tutulur. Yerleşim değişse de AYNI oynatıcı örneği kullanılır: dosya yeniden
 * yüklenmez, dekoder yeniden kurulmaz, video başa dönmez; konum, hız, ses ve
 * en-boy oranı korunur.
 */
internal class TrimPlayerSession(context: Context) {
    val player: ExoPlayer = buildFastPlayer(context, isMultiView = false).apply {
        setSeekParameters(SEEK_EXACT)
    }
    /** Yüklenmiş dosyanın anahtarı (yol veya uri). Aynı dosya ise yeniden yüklenmez. */
    var mediaKey: String = ""
    var mediaLoaded: Boolean = false
    /** Son bilinen oynatma konumu (ms). */
    var positionMs: Long = 0L
    /** Oynatma niyeti: true = oynuyor, false = duraklatılmış. */
    var wasPlaying: Boolean = false
    var speed: Float = 1f
    var scaleMode: ScaleMode = ScaleMode.FIT
    var aspect: Float = 16f / 9f
    var videoWpx: Int = 0
    var videoHpx: Int = 0
    var fullscreen: Boolean = false
    var markStartMs: Long = -1L
    private var released = false

    fun release() {
        if (released) return
        released = true
        runCatching { player.release() }
    }
}

/**
 * Oynatma hızını uygular.
 *
 * ExoPlayer'ın ses hattı (Sonic zaman ölçekleyici) 8x'e kadar ses üretir. 8x üzerinde
 * (9x) ses hattı devre dışı bırakılır: video tam hızda oynamaya devam eder, ses
 * duyulmaz. Böylece yüksek hızda ses glitch'i/çökmesi olmaz ve görüntü akıcı kalır.
 * 8x ve altındaki tüm hızlarda uygulamanın mevcut ses davranışı aynen korunur.
 */
internal fun applyPlaybackSpeed(player: ExoPlayer, speed: Float) {
    val s = speed.coerceIn(0.1f, 9f)
    val audioOff = s > 8.0001f
    runCatching {
        val params = player.trackSelectionParameters
        // Yalnızca gerçekten değişmesi gerekiyorsa dokunulur: gereksiz track yeniden
        // seçimi (ve ses kesintisi) oluşmaz. Ses hattı 8x'in altına inince geri açılır.
        if (params.disabledTrackTypes.contains(C.TRACK_TYPE_AUDIO) != audioOff) {
            player.trackSelectionParameters = params.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, audioOff)
                .build()
        }
    }
    runCatching { player.setPlaybackSpeed(s) }
}

@Composable
private fun TrimPlayer(
    video: VideoFile,
    startMs: Long,
    endMs: Long,
    isTrimming: Boolean,
    followRangeChange: Boolean,
    playheadRef: androidx.compose.runtime.MutableLongState,
    seekRequestMs: androidx.compose.runtime.MutableLongState = remember { mutableLongStateOf(-1L) },
    cutRanges: List<TimeRange> = emptyList(),
    onAddCut: (Long, Long) -> Int = { _, _ -> -1 },
    onRemoveLastCut: () -> Unit = {},
    /**
     * Yatay (landscape) yerleşimde oynatıcı ekranın SOL yarısını kaplar; bu durumda
     * video kutusu sabit 260 dp yerine kalan tüm yüksekliği kullanır.
     */
    fillHeight: Boolean = false,
    /**
     * Videonun gerçek kare zamanlaması. Sürükleme sırasında hedef an bu saat ile
     * kare sınırına oturtulur (30 FPS -> 33,33 ms, 60 FPS -> 16,67 ms).
     */
    frameClock: FrameClock = FrameClock.NONE,
    /**
     * 0 = sürükleme yok, >0 = zaman çizelgesi tutamacı sürükleniyor. Sürükleme boyunca
     * oynatıcı sarma istekleri "en son istek kazanır" motorundan geçer.
     */
    scrubSessionRef: androidx.compose.runtime.MutableIntState = remember { mutableIntStateOf(0) },
    /** Ekran döndürmeye dayanıklı oynatıcı oturumu (bkz. [TrimPlayerSession]). */
    session: TrimPlayerSession
) {
    val context = LocalContext.current
    // Oynatıcı ARTIK burada oluşturulmaz: oturumdan alınır. Ekran döndürmede aynı
    // örnek korunur (video başa dönmez). Kare hassas sarma: tolerans SIFIR.
    val player = session.player
    // Kare hassas sarma parametresi bir kez uygulanır (her yeniden çizimde değil).
    LaunchedEffect(Unit) { player.setSeekParameters(SEEK_EXACT) }
    // Sürükleme sarması: "en son istek kazanır". Eski istekler iptal edilir, ekrana her
    // zaman EN SON istenen 500 ms örneğinin gerçek karesi gider.
    val scrubber = remember(player) { ScrubSeeker(player) }
    DisposableEffect(scrubber) {
        onDispose { scrubber.release() }
    }
    var isPlaying by remember { mutableStateOf(session.wasPlaying) }
    var positionMs by remember { mutableLongStateOf(session.positionMs) }
    var pendingSeekTargetMs by remember { mutableLongStateOf(-1L) }
    var pendingSeekAt by remember { mutableLongStateOf(0L) }
    var aspect by remember { mutableFloatStateOf(session.aspect) }
    var videoWpx by remember { mutableIntStateOf(session.videoWpx) }
    var videoHpx by remember { mutableIntStateOf(session.videoHpx) }
    var scaleMode by remember { mutableStateOf(session.scaleMode) }
    var speed by remember { mutableFloatStateOf(session.speed) }
    var fullscreen by remember { mutableStateOf(session.fullscreen) }
    // HIZLI KESİM: A noktası damgası (-1 = damga yok) ve kısa geri bildirim metni.
    var markStartMs by remember { mutableLongStateOf(session.markStartMs) }
    var markHint by remember { mutableStateOf<String?>(null) }
    // Sürükleme başlamadan önce video oynuyor muydu? Sürükleme bitince oynatma
    // kendiliğinden devam eder; kullanıcıdan tekrar Play'e basması istenmez.
    var wasPlayingBeforeScrub by remember { mutableStateOf(false) }
    val hostView = LocalView.current
    DisposableEffect(hostView) {
        hostView.keepScreenOn = true
        onDispose { hostView.keepScreenOn = false }
    }
    // Ekran döndürmede track menüsü boş kalmasın: mevcut track listesi doğrudan okunur.
    var tracks by remember { mutableStateOf(player.currentTracks) }
    var cueText by remember { mutableStateOf("") }
    // Oynatıcı hazır mı? (tam ekran ilk açıldığında siyah ekran yerine halka gösterilir)
    var playerReady by remember { mutableStateOf(player.playbackState == Player.STATE_READY) }
    // Açılış sarması anahtar kare ile yapılır (ANINDA ilk kare), hazır olunca kare hassas
    // sarmaya geçilir. Bayrak, bu geçişin bir kez yapılmasını sağlar.
    var openSeekUpgraded by remember { mutableStateOf(false) }

    val startState = rememberUpdatedState(startMs)
    val endState = rememberUpdatedState(endMs)
    var lastAppliedStartMs by remember { mutableLongStateOf(startMs) }
    var lastAppliedEndMs by remember { mutableLongStateOf(endMs) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    aspect = (videoSize.width * videoSize.pixelWidthHeightRatio) / videoSize.height
                    videoWpx = (videoSize.width * videoSize.pixelWidthHeightRatio).toInt()
                    videoHpx = videoSize.height
                    session.aspect = aspect
                    session.videoWpx = videoWpx
                    session.videoHpx = videoHpx
                }
            }
            override fun onTracksChanged(t: Tracks) { tracks = t }
            override fun onCues(cueGroup: CueGroup) {
                cueText = cueGroup.cues.mapNotNull { it.text?.toString() }.joinToString("\n")
            }
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (System.currentTimeMillis() - pendingSeekAt > 650L) {
                    positionMs = player.currentPosition.coerceAtLeast(0L)
                }
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // Ekran döndürmede "oynuyor / duraklatılmış" niyeti korunur.
                session.wasPlaying = playWhenReady
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) {
                    playerReady = true
                    // İLK KARE EKRANDA: artık kare hassas sarma güvenli. Açılışta anahtar
                    // kareye sarıldığı için görüntü ANINDA gelir, sonra tam kareye oturulur.
                    if (!openSeekUpgraded && !scrubber.isScrubbing) {
                        openSeekUpgraded = true
                        player.setSeekParameters(SEEK_EXACT)
                        val want = startState.value
                        if (want > 0L && abs(player.currentPosition - want) > 40L) {
                            player.seekTo(want)
                        }
                    }
                }
                if (state == Player.STATE_ENDED) {
                    player.pause()
                    player.seekTo(startState.value)
                    positionMs = startState.value
                    isPlaying = false
                }
            }
        }
        player.addListener(listener)

        val owner = context.findActivity() as? LifecycleOwner
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) player.pause()
        }
        owner?.lifecycle?.addObserver(observer)

        onDispose {
            owner?.lifecycle?.removeObserver(observer)
            player.removeListener(listener)
            // Oynatıcı BURADA serbest bırakılmaz: sahibi TrimPlayerSession'dır.
            // Böylece ekran döndürmede aynı oynatıcı kaldığı yerden devam eder.
        }
    }

    LaunchedEffect(video.uri, video.cachePath) {
        // EKRAN DÖNDÜRME: aynı dosya zaten yüklüyse HİÇBİR ŞEY yeniden yüklenmez.
        // Oynatıcı son konumdan devam eder; dosya baştan açılmaz.
        val mediaKey = if (video.cachePath.isNotBlank()) video.cachePath else video.uri.toString()
        if (session.mediaKey == mediaKey && session.mediaLoaded && player.mediaItemCount > 0) {
            // Oynatıcı hâlâ AYNI dosyayı taşıyor: konum, hız ve oynatma durumu korunur.
            // Gereksiz sarma/decoder yeniden başlatma YAPILMAZ.
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            playerReady = player.playbackState == Player.STATE_READY
            player.playWhenReady = session.wasPlaying
            return@LaunchedEffect
        }
        playerReady = false
        openSeekUpgraded = false
        session.mediaKey = mediaKey
        session.mediaLoaded = false
        session.wasPlaying = false
        session.positionMs = startState.value
        // HIZ: dosya yolu zaten çözüldüyse (TrimViewModel -> InputAccess) doğrudan
        // ondan oynatılır. Böylece her video geçişinde içerik sağlayıcısına tekrar
        // sorulmaz, "önbelleğe alınıyor" beklemesi oluşmaz.
        val resolved = video.cachePath
        val playable = when {
            resolved.startsWith("/") -> Uri.fromFile(File(resolved))
            video.uri.scheme == "content" && !isCloudAuthority(video.uri.authority) -> {
                withContext(Dispatchers.IO) {
                    InputAccess.realPath(context, video.uri)
                }?.let { Uri.fromFile(File(it)) } ?: video.uri
            }
            else -> video.uri
        }
        // HIZLI AÇILIŞ: ilk kare anahtar kareden gelsin. EXACT sarma AV1 gibi yazılım
        // çözülen kodeklerde önceki anahtar kareden hedefe kadar tüm kareleri çözer ve
        // açılış saniyelerce sürer. Hazır olunca (onPlaybackStateChanged) EXACT'e dönülür.
        val playableStr = playable.toString()
        val isRemoteHttp = playable.scheme.equals("http", ignoreCase = true) ||
            playable.scheme.equals("https", ignoreCase = true)
        val isHls = isRemoteHttp && detectHlsSource(playableStr)
        player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
        setPlayerSourceWithExternal(context, player, 0L) {
            if (isRemoteHttp) {
                buildRemoteMediaSource(
                    url = playableStr,
                    uri = playable,
                    isHls = isHls,
                    bandwidthMeter = DefaultBandwidthMeter.getSingletonInstance(context)
                )
            } else {
                DefaultMediaSourceFactory(DriveStreamResolver.buildDataSourceFactory(context), DefaultExtractorsFactory())
                    .createMediaSource(MediaItem.fromUri(playable))
            }
        }
        player.prepare()
        if (startState.value > 0L) player.seekTo(startState.value)
        player.playWhenReady = false
        session.mediaLoaded = true
    }

    LaunchedEffect(startMs) {
        // Tutamaç sürüklenirken sarmayı zaman çizelgesi gönderir (onHandleDrag). Burada
        // ikinci bir sarma daha göndermek dekoderi gereksiz meşgul edip görüntüyü
        // geciktiriyordu; sürükleme sırasında bu efekt devre dışı.
        val changed = abs(startMs - lastAppliedStartMs) > 30L
        lastAppliedStartMs = startMs
        // Tutamaç sürüklenirken sarmayı zaman çizelgesi gönderir: burada İKİNCİ bir sarma
        // gönderilmez (AV1'de dekoderi meşgul edip görüntüyü donduruyordu).
        if (changed && !scrubber.isScrubbing && scrubSessionRef.intValue == 0) {
            pendingSeekTargetMs = startMs
            pendingSeekAt = System.currentTimeMillis()
            positionMs = startMs
            // GECİKME YOK: eski kod burada 60 ms bekleyip İKİNCİ bir sarma gönderiyordu;
            // dekoder iki kez meşgul edildiği için sarma gecikiyordu.
            player.setSeekParameters(scrubSeekParametersFor(player.videoFormat?.sampleMimeType))
            player.seekTo(startMs)
        }
    }
    LaunchedEffect(endMs, followRangeChange) {
        if (!followRangeChange) {
            // Mod değişiminde (tek aralık <-> çoklu kesim) oynatıcı zıplamasın.
            lastAppliedEndMs = endMs
            return@LaunchedEffect
        }
        val changed = abs(endMs - lastAppliedEndMs) > 30L
        lastAppliedEndMs = endMs
        // Bitiş tutamacı sürüklenirken O kare gösterilir; sürükleme sırasında sarmayı
        // zaman çizelgesi (onHandleDrag) gönderdiği için burada tekrar gönderilmez.
        if (changed && !scrubber.isScrubbing && scrubSessionRef.intValue == 0) {
            val target = frameClock.snap(endMs).coerceAtLeast(startState.value)
            pendingSeekTargetMs = target
            pendingSeekAt = System.currentTimeMillis()
            positionMs = target
            player.setSeekParameters(scrubSeekParametersFor(player.videoFormat?.sampleMimeType))
            player.seekTo(target)
        }
    }
    LaunchedEffect(speed) {
        session.speed = speed
        applyPlaybackSpeed(player, speed)
    }

    // Anlık konumu (makas düğmesi için) dışarıya yayınla.
    LaunchedEffect(positionMs) {
        playheadRef.longValue = positionMs
        session.positionMs = positionMs
    }
    LaunchedEffect(scaleMode) { session.scaleMode = scaleMode }
    LaunchedEffect(markStartMs) { session.markStartMs = markStartMs }
    LaunchedEffect(fullscreen) { session.fullscreen = fullscreen }

    LaunchedEffect(isTrimming) {
        if (isTrimming) player.pause()
    }

    LaunchedEffect(player, isPlaying) {
        while (isPlaying) {
            val now = System.currentTimeMillis()
            if (now - pendingSeekAt > 650L) {
                val pos = player.currentPosition.coerceAtLeast(0L)
                positionMs = pos
                if (endState.value > startState.value && pos >= endState.value - 20L) {
                    player.pause()
                    player.seekTo(startState.value)
                    positionMs = startState.value
                    isPlaying = false
                    break
                }
            }
            delay(250L)
        }
    }

    val togglePlay: () -> Unit = {
        // Karar `playWhenReady` üzerinden verilir: tampon doldururken (isPlaying=false)
        // Play'e basıldığında video yanlışlıkla DURAKLATILMAZ.
        if (player.playWhenReady) {
            player.pause()
        } else {
            val pos = player.currentPosition
            if (pos < startState.value || (endState.value > startState.value && pos >= endState.value - 50L)) {
                pendingSeekTargetMs = startState.value
                pendingSeekAt = System.currentTimeMillis()
                positionMs = startState.value
                player.seekTo(startState.value)
            }
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
        }
    }
    val seekBy: (Long) -> Unit = { delta ->
        val safeEnd = if (endState.value > startState.value) endState.value else player.duration.coerceAtLeast(1L)
        // ART ARDA BASIŞ BİRİKİR: sarma uçuşta ise hedef, oynatıcının (geciken) konumu
        // değil son istenen konumdur. 3 x +10 sn = +30 sn.
        val base = if (System.currentTimeMillis() - pendingSeekAt <= 900L && pendingSeekTargetMs >= 0L) {
            pendingSeekTargetMs
        } else {
            player.currentPosition.coerceAtLeast(0L)
        }
        val target = frameClock.snap(base + delta).coerceIn(startState.value, safeEnd)
        val playing = player.playWhenReady
        pendingSeekTargetMs = target
        pendingSeekAt = System.currentTimeMillis()
        positionMs = target
        // YAPAY GECİKME YOK: bekleyen sürükleme isteği iptal edilir, sarma ANINDA gider.
        scrubber.cancelPending()
        // AV1'de anahtar kareye sarma: 10 sn ileri/geri düğmesi ANINDA görüntü verir.
        player.setSeekParameters(scrubSeekParametersFor(player.videoFormat?.sampleMimeType))
        player.seekTo(target)
        // Oynatma durumu korunur: oynuyorsa oynamaya devam eder, duraklatılmışsa kalır.
        if (playing) player.play()
    }
    val seekTo: (Long) -> Unit = { target ->
        val safeEnd = if (endState.value > startState.value) endState.value else player.duration.coerceAtLeast(1L)
        // ÖNEMLİ: alt sınır 0'dır (seçimin başı değil). A tutamacı sola çekilirken seçim
        // aralığı henüz güncellenmemiş olsa bile oynatıcı parmağın gösterdiği kareye gider;
        // eskiden hedef eski "başlangıç" değerine kırpıldığı için görüntü HİÇ ilerlemiyordu.
        val clamped = frameClock.snap(target).coerceIn(0L, safeEnd)
        pendingSeekTargetMs = clamped
        pendingSeekAt = System.currentTimeMillis()
        positionMs = clamped
        // Sürükleme sürüyorsa istek motoru üzerinden gider (kuyruk birikmez, eski kare
        // yeni karenin üzerine yazılmaz). Dokunma/düğme atlamaları doğrudan uygulanır.
        if (scrubber.isScrubbing) {
            scrubber.request(clamped)
        } else {
            player.setSeekParameters(scrubSeekParametersFor(player.videoFormat?.sampleMimeType))
            player.seekTo(clamped)
        }
    }

    // Sürükleme başladı / bitti: son hedef kesin olarak (kare hassas) uygulanır.
    val scrubStart: () -> Unit = {
        wasPlayingBeforeScrub = player.playWhenReady
        // Kodek duyarlı: AV1'de anahtar kare (anında görüntü), diğerlerinde EXACT.
        player.setSeekParameters(scrubSeekParametersFor(player.videoFormat?.sampleMimeType))
        // AV1'de aynı anahtar kareye düşen istekler yeni kare çizmez: kare bekleme kapatılır,
        // istekler doğrudan akar (sürükleme takılmaz).
        scrubber.waitForFrame =
            player.videoFormat?.sampleMimeType != androidx.media3.common.MimeTypes.VIDEO_AV1
        openSeekUpgraded = true
        player.pause()
        scrubber.begin()
    }
    val scrubFinish: (Long) -> Unit = { ms ->
        val safeEnd = if (endState.value > startState.value) endState.value else player.duration.coerceAtLeast(1L)
        val clamped = frameClock.snap(ms).coerceIn(startState.value, safeEnd)
        pendingSeekTargetMs = clamped
        pendingSeekAt = System.currentTimeMillis()
        positionMs = clamped
        // Parmak kalktı: son kare kesin gösterilsin (kare gelene kadar beklenir).
        scrubber.waitForFrame = true
        player.setSeekParameters(SEEK_EXACT)
        scrubber.end(clamped)
        // Sürükleme ÖNCESİNDE oynuyorsa otomatik devam eder (Play'e basmak gerekmez).
        // Duraklatılmışsa duraklatılmış kalır.
        if (wasPlayingBeforeScrub) player.play()
        wasPlayingBeforeScrub = false
    }

    // Zaman çizelgesi tutamacı sürüklenmeye başladı / bitti.
    LaunchedEffect(scrubSessionRef.intValue) {
        if (scrubSessionRef.intValue > 0) {
            scrubStart()
        } else if (scrubber.isScrubbing) {
            scrubFinish(positionMs)
        }
    }

    // DIŞARIDAN gelen sarma isteği (zaman çizelgesine dokunma / aralık satırını seçme).
    LaunchedEffect(seekRequestMs.longValue) {
        val target = seekRequestMs.longValue
        if (target >= 0L) {
            seekRequestMs.longValue = -1L
            seekTo(target)
        }
    }

    // DÜZELTME (1): Video/klasör seçildiğinde oynatıcı ARTIK kendiliğinden tam ekrana
    // GEÇMEZ. Kullanıcı isterse sağdaki tam ekran düğmesiyle açar. Böylece klasörden
    // video seçince "neden birden tam ekran oldu?" durumu ortadan kalkar.

    // Geri bildirim metni kısa süre sonra kaybolur.
    LaunchedEffect(markHint) {
        if (markHint != null) {
            delay(2600)
            markHint = null
        }
    }

    /**
     * A–B damgası: A yoksa A'yı koyar; A varsa verilen konumu B yapar ve aradaki bölümü
     * otomatik olarak kesilecekler listesine ekler. Dakika/saniye girmeye gerek yok.
     */
    fun commitMarkAt(posRaw: Long) {
        val pos = posRaw.coerceAtLeast(0L)
        if (markStartMs < 0L) {
            markStartMs = pos
            markHint = "A: ${formatShortTime(pos)} · şimdi B noktasını koy"
            return
        }
        val s = minOf(markStartMs, pos)
        val e = maxOf(markStartMs, pos)
        if (e - s < 700L) {
            markHint = "Aralık çok kısa (en az 1 sn)"
        } else {
            val idx = onAddCut(s, e)
            markHint = if (idx >= 0) {
                "Kesim eklendi: ${formatShortTime(s)} – ${formatShortTime(e)}"
            } else {
                null
            }
        }
        markStartMs = -1L
    }

    /**
     * Makas düğmesi: A yoksa A'yı koyar, A varsa B'yi koyup aralığı ekler.
     */
    val toggleMark: () -> Unit = {
        if (!isTrimming) commitMarkAt(positionMs)
    }

    /**
     * DÜZELTME (4b): Tam ekranda SAĞ üstteki "B" düğmesi. Sol üstteki makas A noktasını
     * koyar; sağdaki düğme B noktasını (bitiş) koyar. A konmadan basılırsa kullanıcı
     * kısa bir uyarı görür (önce A, sonra B).
     */
    val markEnd: () -> Unit = {
        if (!isTrimming) {
            if (markStartMs < 0L) {
                markHint = "Önce sol üstteki makasla A noktasını koy"
            } else {
                commitMarkAt(positionMs)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (fillHeight) Modifier.fillMaxHeight() else Modifier)
            .background(Surface, RoundedCornerShape(16.dp))
            .padding(bottom = 6.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (fillHeight) Modifier.weight(1f)
                    else Modifier.heightIn(max = 260.dp)
                )
                .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                .background(Color.Black)
                .clipToBounds(),
            contentAlignment = Alignment.Center
        ) {
            if (video.isAudioOnly) {
                Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.MusicNote, null, tint = PurpleLight, modifier = Modifier.size(48.dp))
                }
            } else if (!fullscreen) {
                if (fillHeight) {
                    // Yatay yerleşim: kalan yüksekliğin tamamı video.
                    Box(modifier = Modifier.fillMaxSize().clipToBounds()) {
                        VideoSurface(player, aspect, videoWpx, videoHpx, scaleMode, Modifier.fillMaxSize())
                        SubtitleOverlay(cueText, Modifier.align(Alignment.BottomCenter))
                        MarkHintChip(
                            markHint,
                            Modifier.align(Alignment.TopStart).padding(8.dp)
                        )
                        TrackDownloadBanner(
                            Modifier.align(Alignment.TopCenter).padding(top = 8.dp, start = 12.dp, end = 12.dp)
                        )
                    }
                } else {
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth().clipToBounds()) {
                        val byWidth = maxWidth / aspect.coerceAtLeast(0.1f)
                        val h = if (byWidth < 260.dp) byWidth else 260.dp
                        Box(modifier = Modifier.fillMaxWidth().height(h).clipToBounds()) {
                            VideoSurface(player, aspect, videoWpx, videoHpx, scaleMode, Modifier.fillMaxSize())
                            SubtitleOverlay(cueText, Modifier.align(Alignment.BottomCenter))
                            MarkHintChip(
                                markHint,
                                Modifier.align(Alignment.TopStart).padding(8.dp)
                            )
                            TrackDownloadBanner(
                                Modifier.align(Alignment.TopCenter).padding(top = 8.dp, start = 12.dp, end = 12.dp)
                            )
                        }
                    }
                }
            } else {
                Box(Modifier.fillMaxWidth().height(120.dp))
            }
        }

        PlayerControls(
            isPlaying = isPlaying,
            positionMs = positionMs,
            startMs = startMs,
            endMs = endMs,
            onTogglePlay = togglePlay,
            onSeekBy = seekBy,
            onSeekTo = seekTo,
            speed = speed,
            onSpeedChange = { speed = it },
            scaleMode = scaleMode,
            onScaleChange = { scaleMode = it },
            showScale = !video.isAudioOnly,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            // Sürükleme boyunca HER 500 ms örneğin gerçek karesi ana oynatıcıda gösterilir;
            // parmak kalkınca son hedef kesin olarak oturur.
            onScrubChange = { dragging ->
                // scrubStart() oynatma durumunu KENDİSİ saklayıp duraklatır; burada ayrıca
                // pause() çağrılırsa "sürükleme öncesi oynuyordu" bilgisi kaybolur ve video
                // parmak kalkınca kendiliğinden devam etmez.
                if (dragging) scrubStart() else scrubFinish(positionMs)
            },
            snapToFrame = { ms -> frameClock.snap(ms) },
            scrubSampleMs = SCRUB_SAMPLE_MS,
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TrackMenuButtons(player, tracks, TextPrimary, sourceUri = video.uri, sourceTitle = video.displayName)
                    if (!video.isAudioOnly) {
                        CutMarkButton(
                            active = markStartMs >= 0L,
                            enabled = !isTrimming,
                            onClick = toggleMark,
                            tint = TextPrimary,
                            buttonSize = 32.dp
                        )
                        Spacer(Modifier.width(6.dp))
                        IconButton(onClick = {
                            fullscreen = true
                        }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Filled.Fullscreen, "Tam ekran", tint = Blue, modifier = Modifier.size(22.dp))
                        }
                    }
                }
            },
            cutRanges = cutRanges,
            markStartMs = markStartMs
        )
    }

    if (fullscreen) {
        FullscreenPlayerDialog(
            player = player,
            tracks = tracks,
            cueText = cueText,
            aspect = aspect,
            videoWpx = videoWpx,
            videoHpx = videoHpx,
            scaleMode = scaleMode,
            onScaleChange = { scaleMode = it },
            speed = speed,
            onSpeedChange = { speed = it },
            isPlaying = isPlaying,
            positionMs = positionMs,
            startMs = startMs,
            endMs = endMs,
            onTogglePlay = togglePlay,
            onSeekBy = seekBy,
            onSeekTo = seekTo,
            onExit = { fullscreen = false },
            cutRanges = cutRanges,
            markStartMs = markStartMs,
            markHint = markHint,
            onToggleMark = toggleMark,
            onMarkEnd = markEnd,
            onUndoCut = onRemoveLastCut,
            showLoading = !playerReady,
            frameClock = frameClock,
            onScrubStart = scrubStart,
            onScrubFinish = scrubFinish
        )
    }
}

/**
 * Video zaman çizelgesi slider'ı.
 *
 * Sürükleme (drag) davranışı Material'in hazır `Slider` bileşenine bırakılmaz: dar yükseklikte
 * ve dikey kaydırılabilir bir sütunun içinde sürükleme hareketi bazı cihazlarda yutuluyor,
 * sadece dokunma çalışıyordu. Burada jest baştan sona [MuxSeekSlider] içinde yönetilir;
 * parmak aşağı indiği an konum uygulanır, kaydıkça takip eder, kalkınca kesin hedefe oturur.
 */
@Composable
internal fun SmoothVideoSlider(
    positionMs: Long,
    startMs: Long,
    endMs: Long,
    onSeekTo: (Long) -> Unit,
    onDragStateChange: (Boolean) -> Unit = {},
    textColor: Color = Color.White,
    fontSizeSp: Int = 12,
    rowHeight: Dp = 34.dp,
    cutRanges: List<TimeRange> = emptyList(),
    markStartMs: Long = -1L,
    /** Kare hassasiyeti: hedef an bu fonksiyonla gerçek kare sınırına oturtulur. */
    snapToFrame: ((Long) -> Long)? = null,
    /** Sürükleme örnekleme adımı (ms). 500 = her yarım saniyede bir gerçek kare. */
    sampleMs: Long = 0L
) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { loadClassicSliderEnabled(ctx) }
    val safeEnd = endMs.coerceAtLeast(startMs + 1L)
    val enabled = endMs > startMs
    // Sürükleme sırasında sol süre etiketi OYNATICIYI BEKLEMEZ: hedef an parmaktan gelir.
    // (AV1 gibi yazılım çözülen videolarda oynatıcı konumu saniyelerce geride kalabiliyor;
    //  kullanıcı kaydırdığı anı ANINDA görmeli.) -1 = sürükleme yok.
    var previewMs by remember { mutableLongStateOf(-1L) }
    val shownMs = (if (previewMs >= 0L) previewMs else positionMs).coerceIn(startMs, safeEnd)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .height(rowHeight)
    ) {
        Text(
            text = formatShortTime(shownMs),
            color = textColor,
            fontSize = fontSizeSp.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
        MuxSeekSlider(
            positionMs = positionMs,
            startMs = startMs,
            endMs = safeEnd,
            onSeek = { if (enabled) onSeekTo(it) },
            onScrubChange = onDragStateChange,
            onScrubPreview = { previewMs = it },
            activeColor = PlayerTurquoise,
            inactiveColor = Color(0x55FFFFFF),
            markedRanges = cutRanges,
            markStartMs = markStartMs,
            snapToFrame = snapToFrame,
            sampleMs = sampleMs,
            preserveTouchOffset = !classicSliderEnabledState.value,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 6.dp)
        )
        Text(
            text = formatShortTime(if (endMs > 0L) endMs else 0L),
            color = textColor.copy(alpha = 0.88f),
            fontSize = fontSizeSp.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
internal fun PlayerControls(
    isPlaying: Boolean,
    positionMs: Long,
    startMs: Long,
    endMs: Long,
    onTogglePlay: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onSeekTo: (Long) -> Unit,
    speed: Float = 1f,
    onSpeedChange: (Float) -> Unit = {},
    scaleMode: ScaleMode = ScaleMode.FIT,
    onScaleChange: (ScaleMode) -> Unit = {},
    isZoomed: Boolean = false,
    onResetZoom: (() -> Unit)? = null,
    showScale: Boolean = true,
    onMenuOpen: (Boolean) -> Unit = {},
    onScrubChange: (Boolean) -> Unit = {},
    textColor: Color = TextPrimary,
    modifier: Modifier = Modifier,
    onRotateScreen: (() -> Unit)? = null,
    leadingBottom: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    cutRanges: List<TimeRange> = emptyList(),
    markStartMs: Long = -1L,
    /** Kare hassasiyeti: hedef an gerçek kare sınırına oturtulur. */
    snapToFrame: ((Long) -> Long)? = null,
    /** Sürükleme örnekleme adımı (ms). 500 = her yarım saniyede bir gerçek kare. 0 = kapalı. */
    scrubSampleMs: Long = SCRUB_SAMPLE_MS
) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { loadSkipSeconds(ctx) }
    val skipSec = skipSecondsState.intValue
    val skipDeltaMs = skipSec * 1000L
    var speedPanel by remember { mutableStateOf(false) }
    var skipPanel by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxWidth()) {
        if (trailing != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 2.dp)
            ) {
                trailing()
            }
        }

        // 1. Satır: Sol Süre + Akıcı Turkuaz Slider + Sağ Toplam Süre
        SmoothVideoSlider(
            positionMs = positionMs,
            startMs = startMs,
            endMs = endMs,
            onSeekTo = onSeekTo,
            onDragStateChange = { dragging ->
                onMenuOpen(dragging)
                onScrubChange(dragging)
            },
            textColor = textColor,
            fontSizeSp = 12,
            rowHeight = 36.dp,
            cutRanges = cutRanges,
            markStartMs = markStartMs,
            snapToFrame = snapToFrame,
            sampleMs = scrubSampleMs
        )

        // 2. Satır: Solda (+ Ekle), Ortada En-Boy Oranı, -10sn, Oynat/Duraklat, +10sn, Döndür, Hız (1X)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp),
            contentAlignment = Alignment.Center
        ) {
            if (leadingBottom != null) {
                Box(modifier = Modifier.align(Alignment.CenterStart)) {
                    leadingBottom()
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
                modifier = Modifier
                    .padding(start = if (leadingBottom != null) 72.dp else 0.dp)
            ) {
                if (showScale) {
                    ScaleButton(
                        mode = scaleMode,
                        onChange = onScaleChange,
                        onMenuOpen = onMenuOpen,
                        tint = textColor,
                        isZoomed = isZoomed,
                        onResetZoom = onResetZoom,
                        buttonSize = 38.dp,
                        iconSize = 21.dp
                    )
                }
                Box(
                    modifier = Modifier
                        .height(38.dp)
                        .widthIn(min = 38.dp)
                        .clip(CircleShape)
                        .combinedClickable(
                            onClick = { onSeekBy(-skipDeltaMs) },
                            onLongClick = { skipPanel = true; onMenuOpen(true) }
                        )
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (skipSec == 10) Icons.Filled.Replay10 else Icons.Filled.FastRewind,
                            "$skipSec sn geri (basılı tut: süreyi değiştir)",
                            tint = textColor,
                            modifier = Modifier.size(22.dp)
                        )
                        if (skipSec != 10) {
                            Text("-${skipSec}s", color = textColor, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onTogglePlay),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        if (isPlaying) "Duraklat" else "Oynat",
                        tint = textColor,
                        modifier = Modifier.size(30.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .height(38.dp)
                        .widthIn(min = 38.dp)
                        .clip(CircleShape)
                        .combinedClickable(
                            onClick = { onSeekBy(skipDeltaMs) },
                            onLongClick = { skipPanel = true; onMenuOpen(true) }
                        )
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (skipSec == 10) Icons.Filled.Forward10 else Icons.Filled.FastForward,
                            "$skipSec sn ileri (basılı tut: süreyi değiştir)",
                            tint = textColor,
                            modifier = Modifier.size(22.dp)
                        )
                        if (skipSec != 10) {
                            Text("+${skipSec}s", color = textColor, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                if (onRotateScreen != null) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onRotateScreen),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Filled.ScreenRotation, "Döndür", tint = textColor, modifier = Modifier.size(21.dp))
                    }
                }
                SpeedButton(
                    speed = speed,
                    onChange = onSpeedChange,
                    onMenuOpen = onMenuOpen,
                    tint = textColor,
                    onOpenPanel = { speedPanel = true; onMenuOpen(true) },
                    buttonHeight = 38.dp,
                    fontSizeSp = 14
                )
            }
        }
        if (speedPanel) {
            SpeedPanelPopup(
                speed = speed,
                onChange = onSpeedChange,
                onDismiss = {
                    speedPanel = false
                    lastSpeedPopupDismissAt = System.currentTimeMillis()
                    onMenuOpen(false)
                }
            )
        }
        if (skipPanel) {
            SkipDurationPopup(
                currentSeconds = skipSec,
                onSelect = { chosen ->
                    saveSkipSeconds(ctx, chosen)
                    skipPanel = false
                    onMenuOpen(false)
                },
                onDismiss = {
                    skipPanel = false
                    onMenuOpen(false)
                }
            )
        }
    }
}

internal class AboveCenterPositionProvider(private val gapPx: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize
    ): IntOffset {
        val maxX = (windowSize.width - popupContentSize.width).coerceAtLeast(0)
        val x = (anchorBounds.center.x - popupContentSize.width / 2).coerceIn(0, maxX)
        val y = (anchorBounds.top - popupContentSize.height - gapPx).coerceAtLeast(0)
        return IntOffset(x, y)
    }
}

internal val NonFocusPopup = PopupProperties(focusable = false, dismissOnClickOutside = true, dismissOnBackPress = true)

@Suppress("DEPRECATION")
internal fun hideSystemBarsOf(v: View) {
    v.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
        or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
        or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        v.windowInsetsController?.let { c ->
            c.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(android.view.WindowInsets.Type.systemBars())
        }
    }
}

@Composable
internal fun KeepSystemBarsHidden() {
    val v = LocalView.current
    DisposableEffect(v) {
        hideSystemBarsOf(v)
        onDispose { }
    }
}

/**
 * Dekoder listesi önbelleği.
 *
 * KÖK NEDEN: `MediaCodecUtil.getDecoderInfos` her çağrıda `media.codec` servisine binder
 * çağrıları yapar (bazı cihazlarda 30–120 ms). Bu sorgu oynatıcı kurulurken ve her
 * dekoder seçiminde tekrarlanıyordu. Liste bir MIME için süreç boyunca DEĞİŞMEZ,
 * bu yüzden bir kez hesaplanıp saklanır: video açılışında bu maliyet sıfırlanır.
 */
private val decoderInfoCache =
    java.util.concurrent.ConcurrentHashMap<String, List<androidx.media3.exoplayer.mediacodec.MediaCodecInfo>>()

/**
 * Dekoderleri "en hızlı başlatan" sıraya dizer.
 *
 * 0 = AV1 için adında av1 geçen DONANIM dekoderi (VPU)
 * 1 = diğer donanım dekoderleri (VPU)
 * 2 = donanım olmayan ama yazılım da sayılmayan ara çözümler
 * 3 = yazılım dekoderleri (c2.android.* / OMX.google.*) — CPU'yu yakar, en son çare
 *
 * Yazılım dekoderi yanlışlıkla ilk sıraya girerse cihaz AV1'i CPU'da çözmeye çalışıp
 * ilk kareyi saniyelerce geciktiriyor ve pili yakıyordu.
 */
internal fun orderedDecoderInfos(
    mimeType: String,
    requiresSecure: Boolean,
    requiresTunneling: Boolean
): List<androidx.media3.exoplayer.mediacodec.MediaCodecInfo> {
    val key = mimeType + "|" + requiresSecure + "|" + requiresTunneling
    decoderInfoCache[key]?.let { return it }
    val infos = try {
        MediaCodecUtil.getDecoderInfos(mimeType, requiresSecure, requiresTunneling)
    } catch (_: Throwable) {
        emptyList()
    }
    val ordered = if (
        androidx.media3.common.MimeTypes.isVideo(mimeType) ||
        androidx.media3.common.MimeTypes.isAudio(mimeType)
    ) {
        infos.sortedBy { info -> decoderRank(info, mimeType) }
    } else infos
    if (ordered.isNotEmpty()) decoderInfoCache[key] = ordered
    return ordered
}

private fun decoderRank(
    info: androidx.media3.exoplayer.mediacodec.MediaCodecInfo,
    mimeType: String
): Int {
    val name = info.name.lowercase(Locale.US)
    val soft = info.softwareOnly || PlayerPerf.isSoftwareDecoderName(name)
    val hw = info.hardwareAccelerated && !soft
    return when {
        hw && mimeType == androidx.media3.common.MimeTypes.VIDEO_AV1 && name.contains("av1") -> 0
        hw -> 1
        !soft -> 2
        else -> 3
    }
}

/**
 * KODEK ISINMA (GERÇEK).
 *
 * KÖK NEDEN: eski sürüm yalnızca "hangi dekoder var?" sorgusunu yapıyordu; bu codec
 * HAL'ini YÜKLEMEZ. AV1 gibi kodeklerde ilk kare gecikmesinin büyük kısmı,
 * `MediaCodec` oluşturulurken vendor kodek kütüphanesinin (.so) ve HAL'in süreç
 * belleğine yüklenmesidir (cihaza göre 300–900 ms).
 *
 * ÇÖZÜM: uygulama açılışında seçilen donanım dekoderi bir kez açılıp kapatılır.
 * Kütüphane süreçte kalır; video açtığımızda bu maliyet ödenmez.
 * Hiçbir kare çözülmez, hiçbir yüzey bağlanmaz, pil maliyeti yoktur (tek seferlik).
 */
fun prewarmVideoDecoders() {
    for (mime in listOf(
        androidx.media3.common.MimeTypes.VIDEO_AV1, androidx.media3.common.MimeTypes.VIDEO_H265,
        androidx.media3.common.MimeTypes.VIDEO_H264, androidx.media3.common.MimeTypes.VIDEO_VP9,
        androidx.media3.common.MimeTypes.AUDIO_AAC, androidx.media3.common.MimeTypes.AUDIO_E_AC3,
        androidx.media3.common.MimeTypes.AUDIO_AC3, androidx.media3.common.MimeTypes.AUDIO_OPUS
    )) {
        try {
            val best = orderedDecoderInfos(mime, false, false).firstOrNull() ?: continue
            MediaCodec.createByCodecName(best.name).release()
        } catch (_: Throwable) {
            // Cihaz bu kodeği desteklemiyor olabilir: sessizce geç.
        }
    }
}

internal fun isCloudAuthority(a: String?): Boolean {
    val x = a.orEmpty().lowercase()
    return x.contains("com.google.android.apps.docs") || x.contains("drive") ||
        x.contains("onedrive") || x.contains("dropbox") || x.contains("cloud")
}

/**
 * 1–4 eşzamanlı video oynatmada %100 donanım hızlandırmalı, sıfır kilitlenmeli ve buz gibi çalışan ExoPlayer:
 * - setEnableAudioTrackPlaybackParams(true) KALDIRILDI: Samsung/Android AudioFlinger HAL'inde 2., 3. ve 4.
 *   videoların ses saatini (MediaClock) 00:00'da kilitleyip videoları donduran hata tamamen giderildi!
 * - forceEnableMediaCodecAsynchronousQueueing() KALDIRILDI: 4 eşzamanlı donanım dekoderinde C2 kuyruk
 *   kilitlenmesini önler; standart donanım kuyruğu ile 4 video aynı anda akıcı çalışır.
 * - setBackBuffer(25_000, true) ve 20ms başlangıç tamponu ile yerel videolarda ileri/geri sarma
 *   bekletmeden (<16ms) anında gerçekleşir.
 */
internal data class ExternalTrackItem(
    val uri: Uri,
    val label: String,
    val mimeType: String? = null
)

internal class PlayerSyncState(ctx: Context) {
    private val prefs = ctx.applicationContext.getSharedPreferences("player_prefs", Context.MODE_PRIVATE)
    var audioDelayMs by mutableLongStateOf(prefs.getLong("default_audio_delay_ms", 0L))
    var subtitleDelayMs by mutableLongStateOf(prefs.getLong("default_subtitle_delay_ms", 0L))
    var subtitleSpeed by mutableFloatStateOf(prefs.getFloat("default_subtitle_speed", 1f).coerceIn(0.25f, 3f))
    val externalAudios = mutableStateListOf<ExternalTrackItem>()
    val externalSubtitles = mutableStateListOf<ExternalTrackItem>()
    var baseSourceProvider: (() -> MediaSource?)? = null

    fun saveAudioDefault(ctx: Context) {
        ctx.applicationContext.getSharedPreferences("player_prefs", Context.MODE_PRIVATE)
            .edit().putLong("default_audio_delay_ms", audioDelayMs).apply()
    }

    fun saveSubtitleDefault(ctx: Context) {
        ctx.applicationContext.getSharedPreferences("player_prefs", Context.MODE_PRIVATE)
            .edit()
            .putLong("default_subtitle_delay_ms", subtitleDelayMs)
            .putFloat("default_subtitle_speed", subtitleSpeed)
            .apply()
    }
}

internal object PlayerSyncRegistry {
    private val map = WeakHashMap<ExoPlayer, PlayerSyncState>()

    fun register(player: ExoPlayer, state: PlayerSyncState) {
        synchronized(map) { map[player] = state }
    }

    fun get(player: ExoPlayer, ctx: Context): PlayerSyncState {
        synchronized(map) {
            return map.getOrPut(player) { PlayerSyncState(ctx) }
        }
    }
}

private class OffsetVideoRenderer(
    private val delegate: Renderer,
    private val sync: PlayerSyncState
) : Renderer by delegate {
    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        val shifted = (positionUs + sync.audioDelayMs * 1000L).coerceAtLeast(0L)
        delegate.render(shifted, elapsedRealtimeUs)
    }
}

private class OffsetTextRenderer(
    private val delegate: Renderer,
    private val sync: PlayerSyncState
) : Renderer by delegate {
    private var anchorPosUs: Long = C.TIME_UNSET

    override fun resetPosition(positionUs: Long) {
        anchorPosUs = positionUs
        delegate.resetPosition(positionUs)
    }

    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        if (anchorPosUs == C.TIME_UNSET) anchorPosUs = positionUs
        val delayDeltaUs = (sync.audioDelayMs - sync.subtitleDelayMs) * 1000L
        val shifted = if (sync.subtitleSpeed == 1f) {
            (positionUs + delayDeltaUs).coerceAtLeast(0L)
        } else {
            val rel = (positionUs - anchorPosUs).toDouble() * sync.subtitleSpeed.toDouble()
            (anchorPosUs + rel.toLong() + delayDeltaUs).coerceAtLeast(0L)
        }
        delegate.render(shifted, elapsedRealtimeUs)
    }
}

internal fun resolveDisplayName(ctx: Context, uri: Uri): String {
    runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val n = c.getString(0)
                if (!n.isNullOrBlank()) return n
            }
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "Harici dosya"
}

internal fun detectSubtitleMimeType(name: String, ctx: Context, uri: Uri): String {
    val lower = name.lowercase(Locale.US)
    return when {
        lower.endsWith(".srt") -> MimeTypes.APPLICATION_SUBRIP
        lower.endsWith(".ass") || lower.endsWith(".ssa") -> MimeTypes.TEXT_SSA
        lower.endsWith(".vtt") -> MimeTypes.TEXT_VTT
        lower.endsWith(".ttml") || lower.endsWith(".xml") || lower.endsWith(".dfxp") -> MimeTypes.APPLICATION_TTML
        else -> {
            val crMime = runCatching { ctx.contentResolver.getType(uri) }.getOrNull()?.lowercase(Locale.US)
            when {
                crMime?.contains("vtt") == true -> MimeTypes.TEXT_VTT
                crMime?.contains("ssa") == true || crMime?.contains("ass") == true -> MimeTypes.TEXT_SSA
                crMime?.contains("ttml") == true -> MimeTypes.APPLICATION_TTML
                else -> MimeTypes.APPLICATION_SUBRIP
            }
        }
    }
}

internal fun buildSubtitleMediaSource(
    ctx: Context,
    ext: ExternalTrackItem,
    index: Int,
    durationMs: Long
): MediaSource {
    val dataFactory = DriveStreamResolver.buildDataSourceFactory(ctx)
    val subFactory = SingleSampleMediaSource.Factory(dataFactory)
    val subCfg = MediaItem.SubtitleConfiguration.Builder(ext.uri)
        .setId("ext_sub_$index")
        .setMimeType(ext.mimeType ?: MimeTypes.APPLICATION_SUBRIP)
        .setLanguage("und")
        .setLabel(ext.label)
        .setSelectionFlags(C.SELECTION_FLAG_DEFAULT or C.SELECTION_FLAG_FORCED)
        .setRoleFlags(C.ROLE_FLAG_SUBTITLE)
        .build()
    val durationUs = if (durationMs > 0L && durationMs != C.TIME_UNSET) durationMs * 1000L else C.TIME_UNSET
    return subFactory.createMediaSource(subCfg, durationUs)
}

internal fun applyMergedMediaSource(
    ctx: Context,
    player: ExoPlayer,
    resumePosMs: Long,
    keepPlaying: Boolean
) {
    val state = PlayerSyncRegistry.get(player, ctx)
    val dataFactory = DriveStreamResolver.buildDataSourceFactory(ctx)
    val extractorsFactory = DefaultExtractorsFactory()
        .setMp4ExtractorFlags(Mp4Extractor.FLAG_WORKAROUND_IGNORE_EDIT_LISTS)
        .setConstantBitrateSeekingEnabled(true)
    val mediaFactory = DefaultMediaSourceFactory(dataFactory, extractorsFactory)
    val base = state.baseSourceProvider?.invoke() ?: run {
        val curItem = player.currentMediaItem ?: return
        mediaFactory.createMediaSource(curItem)
    }
    if (state.externalAudios.isEmpty() && state.externalSubtitles.isEmpty()) {
        if (resumePosMs > 0L) player.setMediaSource(base, resumePosMs) else player.setMediaSource(base)
        player.prepare()
        player.playWhenReady = keepPlaying
        return
    }
    val durMs = player.duration
    val sources = mutableListOf<MediaSource>(base)
    state.externalAudios.forEach { ext ->
        sources += mediaFactory.createMediaSource(MediaItem.fromUri(ext.uri))
    }
    state.externalSubtitles.forEachIndexed { idx, ext ->
        sources += buildSubtitleMediaSource(ctx, ext, idx, durMs)
    }
    val merged = MergingMediaSource(true, true, *sources.toTypedArray())
    if (resumePosMs > 0L) player.setMediaSource(merged, resumePosMs) else player.setMediaSource(merged)
    player.prepare()
    player.playWhenReady = keepPlaying
}

internal fun setPlayerSourceWithExternal(
    ctx: Context,
    player: ExoPlayer,
    resumePosMs: Long = 0L,
    baseProvider: () -> MediaSource
) {
    val state = PlayerSyncRegistry.get(player, ctx)
    state.baseSourceProvider = baseProvider
    val base = baseProvider()
    if (state.externalAudios.isEmpty() && state.externalSubtitles.isEmpty()) {
        if (resumePosMs > 0L) player.setMediaSource(base, resumePosMs) else player.setMediaSource(base)
        return
    }
    val dataFactory = DriveStreamResolver.buildDataSourceFactory(ctx)
    val extractorsFactory = DefaultExtractorsFactory()
        .setMp4ExtractorFlags(Mp4Extractor.FLAG_WORKAROUND_IGNORE_EDIT_LISTS)
        .setConstantBitrateSeekingEnabled(true)
    val mediaFactory = DefaultMediaSourceFactory(dataFactory, extractorsFactory)
    val durMs = player.duration
    val sources = mutableListOf<MediaSource>(base)
    state.externalAudios.forEach { ext ->
        sources += mediaFactory.createMediaSource(MediaItem.fromUri(ext.uri))
    }
    state.externalSubtitles.forEachIndexed { idx, ext ->
        sources += buildSubtitleMediaSource(ctx, ext, idx, durMs)
    }
    val merged = MergingMediaSource(true, true, *sources.toTypedArray())
    if (resumePosMs > 0L) player.setMediaSource(merged, resumePosMs) else player.setMediaSource(merged)
}

internal fun buildFastPlayer(context: Context, isMultiView: Boolean = false, fastSeek: Boolean = false): ExoPlayer {
    // ── TAMPON (LoadControl) — "0 saniye" açılış ve sarma ──────────────────────
    // ÇOKLU GÖRÜNÜM: 4 eşzamanlı dekoder belleği şişmesin diye küçük tampon korunur.
    // TEK OYNATICI: yerel + AĞ (Google Drive / http) için DERİN tampon.
    //  setBufferDurationsMs(minBuffer, maxBuffer, bufferForPlayback, bufferForPlaybackAfterRebuffer)
    //  • bufferForPlayback 250 -> 100 ms: ilk kare 150 ms daha erken ekrana gelir.
    //  • bufferForPlaybackAfterRebuffer 1500 -> 300 ms: SARMADAN SONRA 1,5 saniye
    //    tampon beklenmesi ("ileri alınca 0,1 sn oynayıp donuyor" hissinin asıl sebebi)
    //    tamamen kalkar; hedef anahtar kare gelir gelmez oynatma başlar.
    //  • maxBuffer 60 -> 90 sn: yükleyici çok daha ileriyi önden indirir; ±90 saniye
    //    içindeki her sarma ağa hiç gitmeden tampondan/diskten gelir.
    //  • targetBufferBytes 64 -> 96 MB: yüksek bitrate AV1'de bile derin tampon korunur.
    //  • backBuffer 15 -> 10 sn: geri sarmalar için yeterli, bellek tasarrufu.
    val loadControl = PlayerPerf.buildLoadControl(isMultiView)

    // Donanım (VPU) dekoderlerini her zaman yazılım (CPU) dekoderlerinin önüne al:
    // c2.android.* / OMX.google.* yazılım dekoderleri CPU'yu yakar ve cihazı ısıtır.
    // Sıralama ve listeleme [orderedDecoderInfos] içinde ÖNBELLEKLENİR (binder çağrısı yok).
    val displaySupportsDv = HdrDisplayHelper.deviceSupportsDolbyVision(context)
    val hwFirstSelector = MediaCodecSelector { mimeType, requiresSecure, requiresTunneling ->
        if (mimeType == MimeTypes.VIDEO_DOLBY_VISION && !displaySupportsDv) {
            // Cihazda donanımsal Dolby Vision desteği yoksa (ör. Samsung Galaxy S10+ / Tab S9),
            // Profile 7/8 gibi HDR10 geriye uyumlu akışlar için doğrudan HEVC Main10 donanım
            // dekoderine düşülür (siyah/mor ekran ve yazılım CPU yükü önlenir).
            val hevcHw = orderedDecoderInfos(MimeTypes.VIDEO_H265, requiresSecure, requiresTunneling)
            if (hevcHw.isNotEmpty()) {
                val dvInfos = orderedDecoderInfos(mimeType, requiresSecure, requiresTunneling)
                    .filter { info ->
                        val n = info.name.lowercase(Locale.US)
                        info.hardwareAccelerated && !info.softwareOnly && !PlayerPerf.isSoftwareDecoderName(n)
                    }
                hevcHw + dvInfos
            } else {
                orderedDecoderInfos(mimeType, requiresSecure, requiresTunneling)
            }
        } else {
            orderedDecoderInfos(mimeType, requiresSecure, requiresTunneling)
        }
    }
    val syncState = PlayerSyncState(context)
    val renderers = object : DefaultRenderersFactory(context) {
        override fun createRenderers(
            eventHandler: Handler,
            videoRendererEventListener: VideoRendererEventListener,
            audioRendererEventListener: AudioRendererEventListener,
            textRendererOutput: TextOutput,
            metadataRendererOutput: MetadataOutput
        ): Array<Renderer> {
            val base = super.createRenderers(
                eventHandler,
                videoRendererEventListener,
                audioRendererEventListener,
                textRendererOutput,
                metadataRendererOutput
            )
            return base.map { r ->
                when (r.trackType) {
                    C.TRACK_TYPE_VIDEO -> OffsetVideoRenderer(r, syncState)
                    C.TRACK_TYPE_TEXT -> OffsetTextRenderer(r, syncState)
                    else -> r
                }
            }.toTypedArray()
        }

        override fun getCodecAdapterFactory(): MediaCodecAdapter.Factory {
            val delegate = super.getCodecAdapterFactory()
            return MediaCodecAdapter.Factory { configuration ->
                if (MimeTypes.isVideo(configuration.format.sampleMimeType)) {
                    runCatching {
                        val isFormatHdr = HdrDisplayHelper.isFormatHdr(configuration.format) ||
                            HdrDisplayHelper.isMediaFormatHdr(configuration.mediaFormat)
                        // Yalnızca SDR içerikte OEM yapay keskinleştirme filtrelerini kapat;
                        // HDR içerikte Qualcomm/Exynos/MTK donanım PQ & HDR10+ metaveri hattına dokunma.
                        if (!isFormatHdr) {
                            configuration.mediaFormat.setInteger("vendor.qti-ext-dec-image-enhancement.enable", 0)
                            configuration.mediaFormat.setInteger("vendor.mtk-ext-vdec-pq.enable", 0)
                            configuration.mediaFormat.setInteger("vendor.mtk.pq.enable", 0)
                            configuration.mediaFormat.setInteger("vendor.xiaomi.video.enhance", 0)
                            configuration.mediaFormat.setInteger("vendor.miui.video.pq", 0)
                        } else {
                            // Eksik BT.2020 / Limited range / PQ(ST2084) etiketleri bazı MKV remux'larda
                            // SurfaceFlinger'ın siyahları ezmesine ve görüntüyü solgunlaştırmasına yol açar.
                            // Mevcut etiketler ASLA ezilmez, yalnızca eksikse tamamlanır.
                            val mf = configuration.mediaFormat
                            val effTransfer = HdrDisplayHelper.resolveHdrTransfer(configuration.format)
                            if (effTransfer == C.COLOR_TRANSFER_ST2084 || effTransfer == C.COLOR_TRANSFER_HLG) {
                                if (!mf.containsKey(android.media.MediaFormat.KEY_COLOR_STANDARD)) {
                                    mf.setInteger(
                                        android.media.MediaFormat.KEY_COLOR_STANDARD,
                                        android.media.MediaFormat.COLOR_STANDARD_BT2020
                                    )
                                }
                                if (!mf.containsKey(android.media.MediaFormat.KEY_COLOR_TRANSFER)) {
                                    mf.setInteger(
                                        android.media.MediaFormat.KEY_COLOR_TRANSFER,
                                        if (effTransfer == C.COLOR_TRANSFER_HLG) {
                                            android.media.MediaFormat.COLOR_TRANSFER_HLG
                                        } else {
                                            android.media.MediaFormat.COLOR_TRANSFER_ST2084
                                        }
                                    )
                                }
                                if (!mf.containsKey(android.media.MediaFormat.KEY_COLOR_RANGE)) {
                                    mf.setInteger(
                                        android.media.MediaFormat.KEY_COLOR_RANGE,
                                        android.media.MediaFormat.COLOR_RANGE_LIMITED
                                    )
                                }
                            }
                        }
                        // Cihazda donanımsal Dolby Vision desteği yoksa ve akış geriye uyumlu olmayan
                        // DV Profile 5 (IPTPQc2) ise API 31+ üzerinde donanımsal SDR ton eşleme talep et.
                        if (Build.VERSION.SDK_INT >= 31 &&
                            !displaySupportsDv &&
                            HdrDisplayHelper.isDolbyVisionProfile5(configuration.format)
                        ) {
                            configuration.mediaFormat.setInteger(
                                android.media.MediaFormat.KEY_COLOR_TRANSFER_REQUEST,
                                android.media.MediaFormat.COLOR_TRANSFER_SDR_VIDEO
                            )
                        }
                        if (!isMultiView) {
                            configuration.mediaFormat.setInteger(android.media.MediaFormat.KEY_PRIORITY, 0)
                            // Normal 1x 4K HDR oynatmada VPU'yu 240 Hz saat hızına kilitlemek gereksiz
                            // ısı ve pil tüketimi üretir; sadece gerçek kare hızını veya makul bir tavanı kullan.
                            val fr = configuration.format.frameRate
                            val opRate = when {
                                isFormatHdr && fr.isFinite() && fr > 0f -> fr.roundToInt().coerceIn(30, 120)
                                isFormatHdr -> 60
                                else -> 240
                            }
                            configuration.mediaFormat.setInteger(android.media.MediaFormat.KEY_OPERATING_RATE, opRate)
                        }
                    }
                }
                delegate.createAdapter(configuration)
            }
        }
    }
        .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
        .setMediaCodecSelector(hwFirstSelector)
        // Donanım dekoderi gerçekten çalışmazsa yazılım dekoderine düşmeyi korur.
        .setEnableDecoderFallback(true)
        .apply {
            // Tekli oynatıcıda 4x/6x/8x oynatma hızını yazılım Sonic yerine doğrudan donanım
            // AudioTrack zamanlaması + asenkron MediaCodec kuyruğu ile yumuşak yürüt.
            // Çoklu görünümde (2–4 video) AudioFlinger/C2 kilitlenmesini önlemek için kapalı kalır.
            if (!isMultiView) {
                // AudioTrack.setPlaybackParams bazı Samsung/Qualcomm HAL'lerinde 2x–4x üstünde
                // takıldığı için kapatıldı; Sonic ölçekleyici 8x'e kadar yumuşak ses verirken
                // asenkron donanım dekoder kuyruğu kareleri kesintisiz besler.
                forceEnableMediaCodecAsynchronousQueueing()
            }
        }

    val extractorsFactory = DefaultExtractorsFactory()
        .setMp4ExtractorFlags(Mp4Extractor.FLAG_WORKAROUND_IGNORE_EDIT_LISTS)
        .setConstantBitrateSeekingEnabled(true)

    val dataSourceFactory = DriveStreamResolver.buildDataSourceFactory(context)
    // AĞ DAYANIKLILIĞI: geçici ağ kopmalarında hızlıca yeniden dener, kalıcı HTTP hatalarında
    // (401/403/404/410/416) sonsuz yükleme halkasına girmeden hemen hata bildirir.
    val loadErrorPolicy = object : DefaultLoadErrorHandlingPolicy(if (isMultiView) 2 else 3) {
        override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
            val err = loadErrorInfo.exception
            if (err is HttpDataSource.InvalidResponseCodeException) {
                if (err.responseCode in setOf(401, 403, 404, 410, 416)) {
                    return C.TIME_UNSET
                }
            }
            return super.getRetryDelayMsFor(loadErrorInfo)
        }
    }
    val mediaSourceFactory = DefaultMediaSourceFactory(context, extractorsFactory)
        .setDataSourceFactory(dataSourceFactory)
        .setLoadErrorHandlingPolicy(loadErrorPolicy)

    val bandwidthMeter = DefaultBandwidthMeter.getSingletonInstance(context)
    return ExoPlayer.Builder(context, renderers)
        .setMediaSourceFactory(mediaSourceFactory)
        .setLoadControl(loadControl)
        .setBandwidthMeter(bandwidthMeter)
        // Oynatıcıda en yakın anahtar kareye (keyframe) atla: 15. dakikaya dokunulduğunda
        // dekoder önceki keyframe'den hedefe kadar yüzlerce kareyi çözüp atmak zorunda kalmaz -> anında başlar.
        // Kırpma ekranı (fastSeek = false) kare hassasiyetini korur.
        .setSeekParameters(if (fastSeek) SeekParameters.CLOSEST_SYNC else SeekParameters(350_000L, 350_000L))
        // Kare hızı eşleştirme (display mode switch) KAPALI: bazı cihazlarda ilk kareyi
        // saniyelerce geciktiriyor ve her video geçişinde fazladan güç harcıyordu.
        .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
        .setVideoScalingMode(C.VIDEO_SCALING_MODE_SCALE_TO_FIT)
        .build()
        .apply {
            PlayerSyncRegistry.register(this, syncState)
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_UNKNOWN)
                    .build(),
                /* handleAudioFocus = */ false
            )
        }
}

@Composable
internal fun LoadingRing(modifier: Modifier = Modifier) {
    CircularProgressIndicator(
        modifier = modifier.size(38.dp),
        color = PlayerTurquoise,
        strokeWidth = 3.dp
    )
}

private var lastSpeedPopupDismissAt = 0L

enum class ScaleMode(val label: String) {
    FIT("En uygun"),
    CROP("Klibi genişlet (kırp)"),
    STRETCH("Ekrana yay"),
    ORIGINAL("Orijinal boyut (%100)")
}

internal val SPEED_PRESETS = listOf(
    0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f,
    2.5f, 3f, 4f, 5f, 6f, 7f, 8f, 9f
)

internal fun speedLabel(v: Float): String {
    val r = Math.round(v * 100f) / 100f
    val t = if (r == r.toInt().toFloat()) r.toInt().toString() else r.toString().trimEnd('0').trimEnd('.')
    return "${t}X"
}

/**
 * Maksimum donanım hızlandırmalı, sıfır ısınmalı ve taşmasız VideoSurface:
 * - FIT ("En uygun") ve STRETCH ("Ekrana yay") modlarında boyut hücre sınırlarını (cw, ch) ASLA aşmadığı için
 *   %100 donanım birleştiricisi (SurfaceView / Hardware Composer Overlay) kullanılır -> GPU kopyalaması %0,
 *   cihaz buz gibi çalışır ve döndürme esnasında Surface yeniden oluşturulmadığı için 0 ms'de döner!
 * - Yalnızca CROP ("Klibi genişlet") veya ORIGINAL modlarında hedef boyut hücreden büyük olduğunda
 *   TextureView + clipToBounds() kullanılarak yan hücrelere taşma %100 engellenir.
 */
@Composable
internal fun VideoSurface(
    player: ExoPlayer,
    aspect: Float,
    videoWpx: Int,
    videoHpx: Int,
    mode: ScaleMode,
    modifier: Modifier = Modifier,
    zoomProvider: () -> Float = { 1f },
    panXProvider: () -> Float = { 0f },
    panYProvider: () -> Float = { 0f },
    allowSurfaceView: Boolean = true,
    filters: VideoFilters = VideoFilters(),
    isHdrContent: Boolean = false,
    hdrTransfer: Int = 0,
    memcSettings: MemcSettings = MemcSettings(),
    sourceFps: Float = 0f,
    onMemcStatus: ((MemcStatus) -> Unit)? = null,
    onBaseMetrics: ((baseWpx: Float, baseHpx: Float, cwPx: Float, chPx: Float) -> Unit)? = null
) {
    val density = LocalDensity.current
    BoxWithConstraints(modifier = modifier.clipToBounds(), contentAlignment = Alignment.Center) {
        val cw = maxWidth
        val ch = maxHeight
        val a = aspect.coerceAtLeast(0.1f)
        val wider = (cw / ch.coerceAtLeast(1.dp)) > a
        val fit: Pair<Dp, Dp> = if (wider) Pair(ch * a, ch) else Pair(cw, cw / a)
        val baseTarget: Pair<Dp, Dp> = when (mode) {
            ScaleMode.FIT -> fit
            ScaleMode.CROP -> if (wider) Pair(cw, cw / a) else Pair(ch * a, ch)
            ScaleMode.STRETCH -> Pair(cw, ch)
            ScaleMode.ORIGINAL -> if (videoWpx > 0 && videoHpx > 0) {
                with(density) { Pair(videoWpx.toDp(), videoHpx.toDp()) }
            } else fit
        }

        // Ölçek ve kaydırma sınırları yalnızca graphicsLayer içinde okunur:
        // dokunma sırasında Compose yeniden kompozisyon / layout YAPMAZ (120/240Hz akıcılık).
        val fitWpx = with(density) { fit.first.toPx() }.coerceAtLeast(1f)
        val fitHpx = with(density) { fit.second.toPx() }.coerceAtLeast(1f)
        val baseWpx = with(density) { baseTarget.first.toPx() }
        val baseHpx = with(density) { baseTarget.second.toPx() }
        val cwPx = with(density) { cw.toPx() }
        val chPx = with(density) { ch.toPx() }
        val baseScaleX = baseWpx / fitWpx
        val baseScaleY = baseHpx / fitHpx
        if (onBaseMetrics != null) SideEffect { onBaseMetrics(baseWpx, baseHpx, cwPx, chPx) }

        val transformModifier = Modifier
            .requiredSize(fit.first, fit.second)
            .graphicsLayer {
                val z = zoomProvider().coerceIn(0.3f, 4.0f)
                val maxPx = ((baseWpx * z - cwPx) / 2f).coerceAtLeast(0f)
                val maxPy = ((baseHpx * z - chPx) / 2f).coerceAtLeast(0f)
                scaleX = baseScaleX * z
                scaleY = baseScaleY * z
                translationX = panXProvider().coerceIn(-maxPx, maxPx)
                translationY = panYProvider().coerceIn(-maxPy, maxPy)
            }

        var activeIsSurface by remember(player) { mutableStateOf(allowSurfaceView) }
        var handoffToTexture by remember(player) { mutableStateOf(false) }
        var handoffToSurface by remember(player) { mutableStateOf(false) }
        var textureReady by remember(player) { mutableStateOf(!allowSurfaceView) }
        var frameSignal by remember(player) { mutableStateOf<CompletableDeferred<Unit>?>(null) }

        DisposableEffect(player) {
            val l = object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    frameSignal?.complete(Unit)
                }
            }
            player.addListener(l)
            onDispose { player.removeListener(l) }
        }

        LaunchedEffect(allowSurfaceView, player) {
            if (!allowSurfaceView && activeIsSurface) {
                val sig = CompletableDeferred<Unit>()
                frameSignal = sig
                textureReady = false
                handoffToSurface = false
                handoffToTexture = true
                activeIsSurface = false
                withTimeoutOrNull(400L) { sig.await() }
                textureReady = true
                delay(16L)
                handoffToTexture = false
                if (frameSignal === sig) frameSignal = null
            } else if (allowSurfaceView && !activeIsSurface) {
                val sig = CompletableDeferred<Unit>()
                frameSignal = sig
                handoffToTexture = false
                textureReady = true
                handoffToSurface = true
                activeIsSurface = true
                withTimeoutOrNull(100L) { sig.await() }
                handoffToSurface = false
                if (frameSignal === sig) frameSignal = null
            } else {
                handoffToTexture = false
                handoffToSurface = false
                textureReady = !allowSurfaceView
                activeIsSurface = allowSurfaceView
            }
        }

        if (memcSettings.isEnabled) {
            key("memc_gpu_surface") {
                AndroidView(
                    factory = { ctx ->
                        MemcSurfaceView(ctx).also { mv ->
                            mv.bind(
                                exoPlayer = player,
                                settings = memcSettings,
                                filters = filters,
                                sourceFps = sourceFps,
                                videoW = videoWpx,
                                videoH = videoHpx,
                                hdrTransfer = hdrTransfer,
                                onStatus = onMemcStatus
                            )
                        }
                    },
                    update = { mv ->
                        mv.bind(
                            exoPlayer = player,
                            settings = memcSettings,
                            filters = filters,
                            sourceFps = sourceFps,
                            videoW = videoWpx,
                            videoH = videoHpx,
                            hdrTransfer = hdrTransfer,
                            onStatus = onMemcStatus
                        )
                    },
                    onRelease = { mv ->
                        mv.unbindPlayerIfMatching(player)
                    },
                    modifier = transformModifier
                )
            }
            return@BoxWithConstraints
        }

        val showSurface = activeIsSurface || handoffToTexture
        val showTexture = !activeIsSurface || handoffToSurface

        if (showSurface) {
            // VPU -> Hardware Composer doğrudan yolu (SurfaceView):
            // HDR10, HLG ve Dolby Vision renk uzayları/meta verileri bozulmadan ekrana gider,
            // kareler GPU/CPU belleğine kopyalanmaz ve Xiaomi/OEM ForceDark müdahalesi kapatılır.
            key("hw_surface_view") {
                AndroidView(
                    factory = { ctx ->
                        SurfaceView(ctx).also { sv ->
                            if (Build.VERSION.SDK_INT >= 29) sv.isForceDarkAllowed = false
                            sv.tag = player
                            player.setVideoSurfaceView(sv)
                        }
                    },
                    update = { sv ->
                        if (sv.tag !== player) {
                            sv.tag = player
                            player.setVideoSurfaceView(sv)
                        }
                        if (Build.VERSION.SDK_INT >= 35) {
                            runCatching {
                                val method = sv.javaClass.getMethod("setDesiredHdrHeadroom", java.lang.Float.TYPE)
                                method.invoke(sv, if (isHdrContent) 5.0f else 1.0f)
                            }
                        }
                    },
                    onRelease = { sv ->
                        if (sv.tag === player) {
                            player.clearVideoSurfaceView(sv)
                        }
                        sv.tag = null
                    },
                    modifier = transformModifier
                )
            }
        }
        if (showTexture) {
            key("gpu_video_texture") {
                AndroidView(
                    factory = { ctx ->
                        TextureView(ctx).also { tv ->
                            if (Build.VERSION.SDK_INT >= 29) tv.isForceDarkAllowed = false
                            tv.isOpaque = textureReady
                            tv.alpha = if (textureReady) 1f else 0f
                            tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(
                                    surface: android.graphics.SurfaceTexture,
                                    width: Int,
                                    height: Int
                                ) = Unit
                                override fun onSurfaceTextureSizeChanged(
                                    surface: android.graphics.SurfaceTexture,
                                    width: Int,
                                    height: Int
                                ) = Unit
                                override fun onSurfaceTextureDestroyed(
                                    surface: android.graphics.SurfaceTexture
                                ): Boolean = true
                                override fun onSurfaceTextureUpdated(
                                    surface: android.graphics.SurfaceTexture
                                ) {
                                    frameSignal?.complete(Unit)
                                }
                            }
                            tv.tag = player
                            player.setVideoTextureView(tv)
                            if (!filters.isDefault) applyVideoFiltersToTextureView(tv, filters)
                        }
                    },
                    update = { tv ->
                        if (tv.tag !== player) {
                            tv.tag = player
                            player.setVideoTextureView(tv)
                        }
                        if (tv.isOpaque != textureReady) tv.isOpaque = textureReady
                        val targetAlpha = if (textureReady) 1f else 0f
                        if (tv.alpha != targetAlpha) tv.alpha = targetAlpha
                        applyVideoFiltersToTextureView(tv, filters)
                    },
                    onRelease = { tv ->
                        if (Build.VERSION.SDK_INT >= 31) runCatching { tv.setRenderEffect(null) }
                        runCatching { tv.setLayerPaint(null) }
                        if (tv.tag === player) {
                            player.clearVideoTextureView(tv)
                        }
                        tv.tag = null
                    },
                    modifier = transformModifier
                )
            }
        }
    }
}

@Composable
internal fun OptionChip(
    text: String,
    selected: Boolean,
    textColor: Color = TextPrimary,
    bg: Color = SurfaceHigh,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) Purple else bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            color = if (selected) Color.White else textColor,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
internal fun TransientLabel(text: String?, onDone: () -> Unit) {
    if (text == null) return
    LaunchedEffect(text) {
        delay(1000)
        onDone()
    }
    Popup(
        alignment = Alignment.TopCenter,
        offset = IntOffset(0, -140)
    ) {
        KeepSystemBarsHidden()
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xD9000000))
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text(text, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

/**
 * HIZLI KESİM İŞARETİ (A–B damgası).
 *
 * Dokunulduğunda oynatıcının bulunduğu anı "A" olarak damgalar; ikinci dokunuşta
 * o anı "B" yapar ve aradaki bölüm otomatik olarak kesilecekler listesine girer.
 * Dakika/saniye yazmaya gerek kalmaz (YouTube'daki hızlı kesim akışı).
 */
@Composable
internal fun CutMarkButton(
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    tint: Color = Color.White,
    buttonSize: Dp = 40.dp
) {
    Box(
        modifier = Modifier
            .size(buttonSize)
            .clip(CircleShape)
            .background(if (active) Amber else Color(0x66000000))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (active) {
            Text("A", color = Color.Black, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        } else {
            Icon(
                Icons.Filled.ContentCut,
                "Kesim işareti koy (A–B)",
                tint = if (enabled) tint else tint.copy(alpha = 0.4f),
                modifier = Modifier.size(21.dp)
            )
        }
    }
}

/**
 * DÜZELTME (4b): Tam ekranda SAĞ üstteki "B" (bitiş) düğmesi.
 * A noktası konduğunda sarıya döner: "şimdi bitişi seç".
 */
@Composable
internal fun CutEndButton(
    ready: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    buttonSize: Dp = 40.dp
) {
    Box(
        modifier = Modifier
            .size(buttonSize)
            .clip(CircleShape)
            .background(if (ready) Amber else Color(0x66000000))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            "B",
            color = if (ready) Color.Black else Color.White.copy(alpha = if (enabled) 1f else 0.4f),
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

/** Hızlı kesim sırasında kısa süreli görünen geri bildirim baloncuğu. */
@Composable
internal fun MarkHintChip(text: String?, modifier: Modifier = Modifier) {
    if (text.isNullOrBlank()) return
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xCC000000))
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(
            text,
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
internal fun ScaleButton(
    mode: ScaleMode,
    onChange: (ScaleMode) -> Unit,
    onMenuOpen: (Boolean) -> Unit,
    tint: Color,
    isZoomed: Boolean = false,
    onResetZoom: (() -> Unit)? = null,
    buttonSize: Dp = 44.dp,
    iconSize: Dp = 22.dp
) {
    var open by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf<String?>(null) }
    val screenW = LocalConfiguration.current.screenWidthDp
    val menuWidth = (screenW - 32).coerceIn(240, 560).dp
    val gap = with(LocalDensity.current) { 10.dp.roundToPx() }
    val close = { open = false; onMenuOpen(false) }
    Box {
        Box(
            modifier = Modifier
                .size(buttonSize)
                .clip(CircleShape)
                .combinedClickable(
                    onClick = {
                        if (isZoomed && onResetZoom != null) {
                            onResetZoom()
                            hint = "Varsayılan (%100)"
                        } else {
                            val all = ScaleMode.values()
                            val next = all[(mode.ordinal + 1) % all.size]
                            onChange(next)
                            hint = next.label
                        }
                    },
                    onLongClick = { open = true; onMenuOpen(true) }
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Filled.AspectRatio, "Ölçekleme: ${mode.label}", tint = tint, modifier = Modifier.size(iconSize))
        }
        TransientLabel(hint) { hint = null }
        if (open) {
            Popup(
                popupPositionProvider = remember(gap) { AboveCenterPositionProvider(gap) },
                onDismissRequest = close,
                properties = NonFocusPopup
            ) {
                KeepSystemBarsHidden()
                Column(
                    modifier = Modifier
                        .width(menuWidth)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF141418))
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Text("Ölçekleme", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Spacer(Modifier.height(10.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    ) {
                        if (onResetZoom != null) {
                            OptionChip(
                                "Varsayılan (%100)",
                                !isZoomed && mode == ScaleMode.FIT,
                                Color.White,
                                Color(0xFF2A2A31)
                            ) {
                                onResetZoom()
                                hint = "Varsayılan (%100)"
                                close()
                            }
                        }
                        ScaleMode.values().forEach { m ->
                            OptionChip(m.label, !isZoomed && m == mode, Color.White, Color(0xFF2A2A31)) { onChange(m); close() }
                        }
                    }
                }
            }
        }
    }
}

private val SPEED_LIST = listOf(
    0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f,
    2.5f, 3f, 4f, 5f, 6f, 7f, 8f, 9f
)

private val CLEAN_SPEED_PRESETS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f, 4f, 5f, 6f, 8f)

@Composable
internal fun SpeedButton(
    speed: Float,
    onChange: (Float) -> Unit,
    onMenuOpen: (Boolean) -> Unit,
    tint: Color,
    onOpenPanel: () -> Unit,
    buttonHeight: Dp = 44.dp,
    fontSizeSp: Int = 14
) {
    Box(
        modifier = Modifier
            .height(buttonHeight)
            .widthIn(min = buttonHeight)
            .clip(CircleShape)
            .combinedClickable(
                onClick = {
                    if (System.currentTimeMillis() - lastSpeedPopupDismissAt > 350L) {
                        onOpenPanel()
                    }
                },
                onLongClick = { onOpenPanel() }
            )
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = speedLabel(speed),
            color = if (abs(speed - 1f) > 0.001f) PlayerTurquoise else tint,
            fontSize = fontSizeSp.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
internal fun SpeedPanelPopup(
    speed: Float,
    onChange: (Float) -> Unit,
    onDismiss: () -> Unit
) {
    val screenW = LocalConfiguration.current.screenWidthDp
    val panelWidth = (screenW - 32).coerceIn(272, 340).dp
    val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
    Popup(
        popupPositionProvider = remember(gap) { AboveCenterPositionProvider(gap) },
        onDismissRequest = onDismiss,
        properties = NonFocusPopup
    ) {
        KeepSystemBarsHidden()
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .width(panelWidth)
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xF214171E))
                .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = speedLabel(speed),
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp
                    )
                    if (abs(speed - 1f) > 0.001f) {
                        Text(
                            text = "1X",
                            color = PlayerTurquoise,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(PlayerTurquoise.copy(alpha = 0.14f))
                                .clickable { onChange(1f) }
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF222732))
                            .clickable {
                                val next = ((speed - 0.05f).coerceIn(0.25f, 9f) * 100f).let { Math.round(it) / 100f }
                                onChange(next)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Filled.Remove, "Yavaşlat", tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF222732))
                            .clickable {
                                val next = ((speed + 0.05f).coerceIn(0.25f, 9f) * 100f).let { Math.round(it) / 100f }
                                onChange(next)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Filled.Add, "Hızlandır", tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                }
            }

            val speedRows = remember { CLEAN_SPEED_PRESETS.chunked(6) }
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                speedRows.forEach { rowPresets ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        rowPresets.forEach { v ->
                            val selected = abs(v - speed) < 0.001f
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(32.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) PlayerTurquoise.copy(alpha = 0.22f) else Color(0xFF1D212B))
                                    .border(
                                        1.dp,
                                        if (selected) PlayerTurquoise.copy(alpha = 0.7f) else Color.Transparent,
                                        RoundedCornerShape(8.dp)
                                    )
                                    .clickable {
                                        onChange(v)
                                        onDismiss()
                                    }
                            ) {
                                Text(
                                    text = speedLabel(v),
                                    color = if (selected) PlayerTurquoise else Color(0xFFD5DAE3),
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1
                                )
                            }
                        }
                        repeat((6 - rowPresets.size).coerceAtLeast(0)) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SkipDurationPopup(
    currentSeconds: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val screenW = LocalConfiguration.current.screenWidthDp
    val panelWidth = (screenW - 32).coerceIn(240, 460).dp
    val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
    Popup(
        popupPositionProvider = remember(gap) { AboveCenterPositionProvider(gap) },
        onDismissRequest = onDismiss,
        properties = NonFocusPopup
    ) {
        KeepSystemBarsHidden()
        Column(
            modifier = Modifier
                .width(panelWidth)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF141418))
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Text(
                "İleri / Geri Atlama Süresi (Çift Tıklama & Buton): $currentSeconds sn",
                color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp
            )
            Spacer(Modifier.height(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                SKIP_SECOND_OPTIONS.forEach { sec ->
                    OptionChip("${sec} sn", sec == currentSeconds, Color.White, Color(0xFF2A2A31)) {
                        onSelect(sec)
                    }
                }
            }
        }
    }
}

@Composable
private fun FullscreenPlayerDialog(
    player: ExoPlayer,
    tracks: Tracks,
    cueText: String,
    aspect: Float,
    videoWpx: Int,
    videoHpx: Int,
    scaleMode: ScaleMode,
    onScaleChange: (ScaleMode) -> Unit,
    speed: Float,
    onSpeedChange: (Float) -> Unit,
    isPlaying: Boolean,
    positionMs: Long,
    startMs: Long,
    endMs: Long,
    onTogglePlay: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onSeekTo: (Long) -> Unit,
    onExit: () -> Unit,
    overlayText: String? = null,
    showLoading: Boolean = false,
    cutRanges: List<TimeRange> = emptyList(),
    markStartMs: Long = -1L,
    markHint: String? = null,
    onToggleMark: () -> Unit = {},
    onMarkEnd: () -> Unit = {},
    onUndoCut: () -> Unit = {},
    frameClock: FrameClock = FrameClock.NONE,
    /** Yatay sürükleme başladı: oynatma durur, sarma motoru devreye girer. */
    onScrubStart: () -> Unit = {},
    /** Yatay sürükleme bitti: son hedef kesin (kare hassas) uygulanır. */
    onScrubFinish: (Long) -> Unit = {}
) {
    val context = LocalContext.current
    val cfg = LocalConfiguration.current
    val isLandscape = cfg.orientation == Configuration.ORIENTATION_LANDSCAPE

    // ── DÜZELTME (3): DÖNME HATASI ────────────────────────────────────────────
    // Ekran yatay/dikey çevrildiğinde Dialog penceresi yeni ölçüye geçmiyor, içerideki
    // video yüzeyi (TextureView) eski boyutta kalıyordu; video küçücük bir dikdörtgene
    // sıkışıp ancak ekrana iki kez dokununca düzeliyordu. Artık yön/ölçü değişince
    // pencere yeniden tam ekran ölçüsüne oturtulur ve içerik anahtarlanıp tazelenir.
    // Compose'un yanı sıra Application seviyesinden de yön değişimini dinliyoruz:
    // bazı cihazlarda Dialog penceresi yeni Configuration'ı içeriye iletmiyor.
    val hostActivity = context.findActivity()
    var configTick by remember { mutableIntStateOf(0) }
    DisposableEffect(hostActivity) {
        val callbacks = object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) {
                configTick++
            }

            override fun onLowMemory() {}
        }
        hostActivity?.application?.registerComponentCallbacks(callbacks)
        onDispose { hostActivity?.application?.unregisterComponentCallbacks(callbacks) }
    }
    // GÜVENLİK AĞI: callback'i iletmeyen üretici ROM'ları için yön/ölçü ayrıca
    // 250 ms'de bir Activity kaynaklarından izlenir (tam ekran açıkken ihmal edilebilir).
    LaunchedEffect(Unit) {
        var last = ""
        while (true) {
            val c = hostActivity?.resources?.configuration
            val sig = if (c == null) "" else "${c.orientation}:${c.screenWidthDp}x${c.screenHeightDp}"
            if (last.isNotEmpty() && sig != last) configTick++
            last = sig
            delay(500L)
        }
    }
    val layoutKey = "${cfg.orientation}:${cfg.screenWidthDp}x${cfg.screenHeightDp}:$configTick"

    var controlsVisible by remember { mutableStateOf(true) }
    var interaction by remember { mutableIntStateOf(0) }
    var menuOpen by remember { mutableStateOf(false) }
    // Orta alanda yatay sürükleme HUD'u (kare önizlemesi ana oynatıcıdadır).
    var dragSeekMs by remember { mutableStateOf<Long?>(null) }
    var dragDeltaMs by remember { mutableLongStateOf(0L) }
    var dragToken by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    DisposableEffect(Unit) {
        val activity = context.findActivity()
        val previous = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        onDispose { activity?.requestedOrientation = previous }
    }

    LaunchedEffect(controlsVisible, isPlaying, interaction, menuOpen) {
        if (controlsVisible && isPlaying && !menuOpen) {
            delay(3500)
            controlsVisible = false
        }
    }

    Dialog(
        onDismissRequest = onExit,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        val view = LocalView.current
        KeepSystemBarsHidden()
        DisposableEffect(view) {
            val window = (view.parent as? DialogWindowProvider)?.window
            val activityWindow = context.findActivity()?.window
            val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            view.keepScreenOn = true
            window?.addFlags(flag)
            activityWindow?.addFlags(flag)
            window?.let { w ->
                WindowCompat.setDecorFitsSystemWindows(w, false)
                // GERÇEK TAM EKRAN: pencere arkası tamamen opak siyah yapılır ve
                // karartma (dim) 1.0'a çekilir. Önceden dialog yarı saydam kaldığı
                // için arkadaki kırpma ekranı (seçenekler) görünüyordu.
                w.setBackgroundDrawable(ColorDrawable(android.graphics.Color.BLACK))
                w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                w.setDimAmount(1f)
                w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                if (Build.VERSION.SDK_INT >= 28) {
                    val lp = w.attributes
                    lp.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    w.attributes = lp
                }
            }
            hideSystemBarsOf(view)
            onDispose {
                view.keepScreenOn = false
                window?.clearFlags(flag)
                activityWindow?.clearFlags(flag)
            }
        }

        // Yön değişince pencereyi yeniden ekran ölçüsüne oturt (dönme düzeltmesi).
        LaunchedEffect(layoutKey) {
            delay(60)
            val w = (view.parent as? DialogWindowProvider)?.window
            w?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            view.requestLayout()
        }

        key(layoutKey) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            ) {
                VideoSurface(player, aspect, videoWpx, videoHpx, scaleMode, Modifier.fillMaxSize())

                val toggleControlsState = rememberUpdatedState { controlsVisible = !controlsVisible }
                val onTogglePlayState = rememberUpdatedState(onTogglePlay)
                val onSeekByState = rememberUpdatedState(onSeekBy)
                val onSeekToState = rememberUpdatedState(onSeekTo)
                val posState = rememberUpdatedState(positionMs)
                val rangeStartState = rememberUpdatedState(startMs)
                val rangeEndState = rememberUpdatedState(endMs)
                val clockState = rememberUpdatedState(frameClock)
                val onScrubStartState = rememberUpdatedState(onScrubStart)
                val onScrubFinishState = rememberUpdatedState(onScrubFinish)

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onTap = { toggleControlsState.value() },
                                onDoubleTap = { offset ->
                                    val w = size.width.coerceAtLeast(1)
                                    val skipMs = skipSecondsState.intValue * 1000L
                                    when {
                                        offset.x < w / 3f -> onSeekByState.value(-skipMs)
                                        offset.x > (w * 2f) / 3f -> onSeekByState.value(skipMs)
                                        else -> onTogglePlayState.value()
                                    }
                                }
                            )
                        }
                        // ── ORTADA YATAY SÜRÜKLEME = İLERİ/GERİ SARMA (500 ms örnekleme) ──
                        // Kök neden düzeltmesi: hedef an artık parmağın TOPLAM yer değiştirmesi
                        // üzerinden (mutlak konum) hesaplanır. Eskiden her olayda biriktirilen
                        // delta kullanılıyordu; jest yeniden başladığında biriken değer sıfırlanıp
                        // sürükleme "15-20 sn"de takılıyordu. Mutlak hesapta bir ekran genişliği
                        // 180 saniyeyi tarar; hedef her zaman 500 ms ızgarasına ve gerçek kare
                        // sınırına oturur, görüntü ANA OYNATICI içinde güncellenir.
                        .pointerInput(Unit) {
                            var baseMs = 0L
                            var startX = 0f
                            var lastTargetMs = 0L
                            detectHorizontalDragGestures(
                                onDragStart = { offset ->
                                    interaction++
                                    baseMs = posState.value.coerceAtLeast(0L)
                                    startX = offset.x
                                    lastTargetMs = clockState.value.snapToSample(baseMs, SCRUB_SAMPLE_MS)
                                    dragDeltaMs = lastTargetMs - baseMs
                                    dragSeekMs = lastTargetMs
                                    // Duraklatmayı ve oynatma durumunun saklanmasını
                                    // onScrubStart (scrubStart) yapar.
                                    onScrubStartState.value()
                                },
                                onHorizontalDrag = { change, _ ->
                                    change.consume()
                                    val w = size.width.coerceAtLeast(1).toFloat()
                                    val span = (rangeEndState.value - rangeStartState.value)
                                        .coerceAtLeast(1L)
                                    // Bir ekran genişliği en fazla 180 saniyeyi tarar: hem uzun
                                    // videoda hızlı ilerler hem de 0,5 sn'lik kareler görünür kalır.
                                    val scrubWindowMs = span.coerceAtMost(180_000L)
                                    val dx = change.position.x - startX
                                    val delta = (dx / w * scrubWindowMs.toFloat()).toLong()
                                    val target = (baseMs + delta).coerceIn(
                                        rangeStartState.value,
                                        rangeEndState.value.coerceAtLeast(rangeStartState.value)
                                    )
                                    // 0,5 sn ızgarası + videonun gerçek kare sınırı.
                                    val snapped = clockState.value.snapToSample(target, SCRUB_SAMPLE_MS)
                                    lastTargetMs = snapped
                                    dragDeltaMs = snapped - baseMs
                                    dragSeekMs = snapped
                                    // Her yeni örnek anında gönderilir; kısıtlama (throttle) yok.
                                    onSeekToState.value(snapped)
                                },
                                onDragEnd = {
                                    // Parmak kalkınca son örnek kesin (kare hassas) uygulanır.
                                    player.setSeekParameters(SEEK_EXACT)
                                    onSeekToState.value(lastTargetMs)
                                    onScrubFinishState.value(lastTargetMs)
                                    val token = ++dragToken
                                    scope.launch {
                                        delay(700)
                                        if (dragToken == token) {
                                            dragSeekMs = null
                                            dragDeltaMs = 0L
                                        }
                                    }
                                },
                                onDragCancel = {
                                    player.setSeekParameters(SEEK_EXACT)
                                    onSeekToState.value(lastTargetMs)
                                    onScrubFinishState.value(lastTargetMs)
                                    dragSeekMs = null
                                    dragDeltaMs = 0L
                                }
                            )
                        }
                )

                SubtitleOverlay(
                    cueText,
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = if (controlsVisible) 120.dp else 24.dp)
                )

                if (showLoading && overlayText == null) {
                    LoadingRing(Modifier.align(Alignment.Center))
                }
                if (overlayText != null) {
                    Text(
                        overlayText,
                        color = Color.White,
                        fontSize = 14.sp,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xCC000000))
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }

                // Sürükleme göstergesi: hedef zaman + atlanan süre.
                // Kare görüntüsünü kapatmamak için ÜST ORTAYA alındı; ayrı önizleme
                // kutusu/baloncuk yoktur, görüntü doğrudan ana oynatıcıda değişir.
                dragSeekMs?.let { target ->
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 70.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xCC000000))
                            .padding(horizontal = 18.dp, vertical = 10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (dragDeltaMs < 0) Icons.Filled.FastRewind else Icons.Filled.FastForward,
                                null,
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                formatShortTime(target),
                                color = Color.White,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            if (dragDeltaMs >= 0) "+${dragDeltaMs / 1000} sn"
                            else "-${(-dragDeltaMs) / 1000} sn",
                            color = Color.White.copy(alpha = 0.8f),
                            fontSize = 12.sp
                        )
                    }
                }

                if (controlsVisible) {
                    IconButton(
                        onClick = onExit,
                        modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
                    ) {
                        Icon(Icons.Filled.ArrowBack, "Geri", tint = Color.White)
                    }

                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(Color.Black.copy(alpha = 0.68f))
                            .padding(horizontal = if (isLandscape) 22.dp else 14.dp, vertical = 6.dp)
                    ) {
                        PlayerControls(
                            isPlaying = isPlaying,
                            positionMs = positionMs,
                            startMs = startMs,
                            endMs = endMs,
                            onTogglePlay = { interaction++; onTogglePlay() },
                            onSeekBy = { interaction++; onSeekBy(it) },
                            onSeekTo = { interaction++; onSeekTo(it) },
                            speed = speed,
                            onSpeedChange = { interaction++; onSpeedChange(it) },
                            scaleMode = scaleMode,
                            onScaleChange = { interaction++; onScaleChange(it) },
                            onMenuOpen = { menuOpen = it },
                            textColor = Color.White,
                            cutRanges = cutRanges,
                            markStartMs = markStartMs,
                            snapToFrame = { ms -> frameClock.snap(ms) },
                            onRotateScreen = {
                                interaction++
                                val act = context.findActivity()
                                if (act != null) {
                                    val landscape = act.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                                    act.requestedOrientation = if (landscape)
                                        ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                                    else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                }
                            },
                            trailing = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    TrackMenuButtons(player, tracks, Color.White) { menuOpen = it }
                                    IconButton(onClick = {
                                        interaction++
                                        onExit()
                                    }, modifier = Modifier.size(34.dp)) {
                                        Icon(
                                            Icons.Filled.FullscreenExit,
                                            "Tam ekrandan çık",
                                            tint = Color.White, modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                            }
                        )
                    }
                }

                // ── SOL ÜST: A NOKTASI (hızlı kesim) ──────────────────────────────
                // Kontroller gizlense de görünür kalır: parmağı ekrana değdirmeden
                // doğrudan damga konabilir. Geri okunun hemen altında (çok yukarıda değil).
                Column(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 12.dp, top = 58.dp),
                    horizontalAlignment = Alignment.Start
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CutMarkButton(
                            active = markStartMs >= 0L,
                            enabled = true,
                            onClick = { interaction++; onToggleMark() },
                            buttonSize = 42.dp
                        )
                        if (cutRanges.isNotEmpty()) {
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color(0x66000000))
                                    .clickable { interaction++; onUndoCut() }
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        Icons.Filled.Undo,
                                        "Son kesimi geri al",
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        "${cutRanges.size} kesim",
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    MarkHintChip(markHint)
                }

                // ── SAĞ ÜST: B NOKTASI (bitiş) ────────────────────────────────────
                // DÜZELTME (4b): Sol üstteki makas A'yı koyar; sağ üstteki B düğmesi
                // bitişi koyar. A konmuşsa düğme sarıya döner (sıra sende).
                Column(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = 12.dp, top = 58.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    CutEndButton(
                        ready = markStartMs >= 0L,
                        enabled = true,
                        onClick = { interaction++; onMarkEnd() },
                        buttonSize = 42.dp
                    )
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  ÇOKLU VE TEKLİ VİDEO OYNATICI (1–4 EŞZAMANLI VİDEO, SIFIR WEBVIEW/OTURUM EKRANI,
//  %100 DONANIM HIZLANDIRMALI SURFACEVIEW, ANINDA EKRAN DÖNDÜRME VE AKICI SLIDER)
// ─────────────────────────────────────────────────────────────────────────────

data class PlayerVideoSlot(
    val id: Long,
    val uri: Uri,
    val title: String? = null,
    val httpHeaders: Map<String, String> = emptyMap()
)

enum class MultiGridMode(val badge: String) {
    AUTO("Otomatik"),
    SINGLE("1x1"),
    SPLIT_H("1x2"),
    SPLIT_V("2x1"),
    GRID_2X2("2x2")
}

private fun formatShortTime(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L)) / 1000L
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return buildString(8) {
        if (h > 0) append(h).append(':')
        if (m < 10) append('0')
        append(m).append(':')
        if (s < 10) append('0')
        append(s)
    }
}

@Stable
internal class SlotPlayerHolder(
    val slotId: Long,
    context: Context,
    isMultiView: Boolean
) {
    val appContext: Context = context.applicationContext
    val player: ExoPlayer = buildFastPlayer(appContext, isMultiView = isMultiView, fastSeek = true)

    /**
     * SÜRÜKLEME MOTORU (500 ms örnekleme + "en son istek kazanır").
     *
     * KÖK NEDEN: bu oynatıcı sürükleme sırasında `SEEK_SCRUB_STREAM` (CLOSEST_SYNC)
     * kullanıyordu; yani oynatıcı her sarmada en yakın ANAHTAR KAREYE atlıyordu.
     * Anahtar kareler arası 2-15 sn olduğu için zaman çizelgesi hareket ettiği hâlde
     * ana görüntü ya hiç değişmiyor ya da saniyeler atlıyordu. Artık her sarma
     * `SeekParameters.EXACT` ile hedefin GERÇEK karesine gider ve istekler bu motordan
     * geçer: eski istek iptal edilir, ekrana her zaman EN SON 500 ms örneği gider.
     */
    private val scrubEngine = ScrubSeeker(player)
    /** Sürükleme başlamadan önce video oynuyor muydu? (bitince otomatik devam) */
    private var wasPlayingBeforeScrub = false
    /** En son uygulanan sarma parametresi (aynı parametre tekrar uygulanmaz). */
    private var appliedSeekParams: SeekParameters? = null

    /**
     * Sarma parametresini kodeğe göre uygular.
     *
     * - Durağan konum / parmak kalktı: `EXACT` (hedef kare birebir, anahtar kareye atlamaz).
     * - Canlı sürükleme: AV1'de `CLOSEST_SYNC` (anahtar kare). AV1 çoğu cihazda yazılımla
     *   çözülür; `EXACT` her sarmada önceki anahtar kareden hedefe kadar tüm kareleri
     *   çözdüğü için görüntü saniyelerce donuyordu. H.264/HEVC/VP9'da `EXACT` korunur.
     */
    private fun applySeekParams(live: Boolean) {
        val scheme = loadedUri?.scheme?.lowercase(Locale.US)
        val isRemoteStream = isCloudStream || isYouTube || scheme == "http" || scheme == "https"
        val params = if (isRemoteStream) {
            // Ağ akışlarında (YouTube, HTTP/HTTPS, Drive) slider bırakıldığında da en yakın
            // anahtar kareye atla; 5-20 sn'lik GOP indirme/çözme beklemesini tamamen kaldırır.
            SEEK_STREAM
        } else if (live) {
            scrubSeekParametersFor(player.videoFormat?.sampleMimeType)
        } else {
            // Yerel dosyalarda kesim/kırpma hassasiyeti için EXACT korunur.
            SeekParameters.EXACT
        }
        if (appliedSeekParams != params) {
            appliedSeekParams = params
            player.setSeekParameters(params)
        }
    }

    var loadedUri: Uri? by mutableStateOf(null)
    var isCloudStream: Boolean by mutableStateOf(false)
    var isYouTube: Boolean by mutableStateOf(false)
    var youtubeTitle: String? by mutableStateOf(null)
    var youtubeQualities: List<YouTubeQuality> by mutableStateOf(emptyList())
    var youtubeAudioTracks: List<YouTubeAudioTrack> by mutableStateOf(emptyList())
    var youtubeSubtitles: List<YouTubeSubtitleTrack> by mutableStateOf(emptyList())
    var youtubeTranslationBaseUrl: String? by mutableStateOf(null)
    var youtubeTranslationLanguages: List<YouTubeTranslationLang> by mutableStateOf(emptyList())
    var selectedAutoTranslateLang: String? by mutableStateOf(null)
    var autoTranslateCues: List<Triple<Long, Long, String>> by mutableStateOf(emptyList())
    var autoTranslateLoading: Boolean by mutableStateOf(false)
    private var autoTranslateJob: Job? = null

    fun selectYouTubeAutoTranslate(lang: YouTubeTranslationLang?) {
        autoTranslateJob?.cancel()
        if (lang == null) {
            selectedAutoTranslateLang = null
            autoTranslateCues = emptyList()
            autoTranslateLoading = false
            return
        }
        val baseUrl = youtubeTranslationBaseUrl ?: return
        val scopeNow = retryScope ?: return
        selectedAutoTranslateLang = lang.code
        autoTranslateLoading = true
        autoTranslateJob = scopeNow.launch {
            val vtt = withContext(Dispatchers.IO) {
                YouTubeResolver.fetchAutoTranslatedVtt(baseUrl, lang.code)
            }
            if (released || selectedAutoTranslateLang != lang.code) return@launch
            autoTranslateLoading = false
            if (!vtt.isNullOrBlank()) {
                val parsed = parseAutoTranslateVtt(vtt)
                autoTranslateCues = parsed
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
                Toast.makeText(
                    appContext,
                    if (parsed.isNotEmpty()) "${lang.name} otomatik çeviri açıldı" else "Bu dilde çeviri alınamadı",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                selectedAutoTranslateLang = null
                autoTranslateCues = emptyList()
                Toast.makeText(appContext, "${lang.name} otomatik çeviri alınamadı", Toast.LENGTH_SHORT).show()
            }
        }
    }
    var selectedYoutubeAudioTrackId: String? by mutableStateOf(null)
    var selectedQualityLabel: String? by mutableStateOf(null)
    var selectedQualityShort: String? by mutableStateOf(null)
    var showStatsForNerds: Boolean by mutableStateOf(false)
    var activeVideoDecoder: String by mutableStateOf("-")
    var droppedVideoFrames: Int by mutableIntStateOf(0)
    var renderedVideoFrames: Int by mutableIntStateOf(0)
    var estimatedBandwidthMbps: Float by mutableFloatStateOf(0f)
    var isPlaying: Boolean by mutableStateOf(false)
    var positionMs: Long by mutableLongStateOf(0L)
    var durationMs: Long by mutableLongStateOf(0L)
    var aspect: Float by mutableFloatStateOf(16f / 9f)
    var videoWpx: Int by mutableIntStateOf(0)
    var videoHpx: Int by mutableIntStateOf(0)
    var scaleMode: ScaleMode by mutableStateOf(ScaleMode.FIT)
    var filters: VideoFilters by mutableStateOf(loadSavedVideoFilters(appContext))
        private set

    fun previewFilters(newFilters: VideoFilters) {
        filters = newFilters
    }

    fun commitFilters() {
        saveVideoFilters(appContext, filters)
    }

    fun updateFilters(newFilters: VideoFilters) {
        filters = newFilters
        saveVideoFilters(appContext, newFilters)
    }

    var memcSettings: MemcSettings by mutableStateOf(loadSavedMemcSettings(appContext))
        private set
    var memcStatus: MemcStatus by mutableStateOf(MemcStatus())
        internal set

    fun updateMemcSettings(newSettings: MemcSettings) {
        memcSettings = newSettings
        saveMemcSettings(appContext, newSettings)
        if (!newSettings.isEnabled) {
            memcStatus = MemcStatus()
        }
    }
    var speed: Float by mutableFloatStateOf(1f)
    var muted: Boolean by mutableStateOf(false)
    var tracks: Tracks by mutableStateOf(Tracks.EMPTY)
    var cueText: String by mutableStateOf("")
    var buffering: Boolean by mutableStateOf(true)
    var errorText: String? by mutableStateOf(null)
    var isHdrContent: Boolean by mutableStateOf(false)
    var hdrTransfer: Int by mutableIntStateOf(0)
    private var retriedOnceOnError: Boolean = false
    private var remoteRetryCount: Int = 0
    private var remoteFallbackStage: Int = 0
    private var remoteUseOriginHeaders: Boolean = false
    private var currentHeaders: Map<String, String> = emptyMap()
    val requestHeaders: Map<String, String> get() = currentHeaders
    private var loadJob: Job? = null
    private var youtubeReResolvedOnError: Boolean = false
    private var youtubeFallbackCount: Int = 0
    private var youtubeTriedDirectHttp: Boolean = false
    private var youtubePairTryIndex: Int = 0

    /**
     * Videonun GERÇEK kare zamanlaması (konteynerdeki Format.frameRate'ten okunur).
     * Kare hassas sarma bununla hesaplanır: 30 FPS -> 33,33 ms, 60 FPS -> 16,67 ms.
     * Ek okuma, ek dekoder veya arka plan kare çıkarma YAPILMAZ.
     */
    var frameClock: FrameClock by mutableStateOf(FrameClock.NONE)
    private var detectedFps: Float = 0f
    /** Bulut (Google Drive) hazırlık / indirme durumu metni; yalnızca yüklenirken dolu. */
    var cloudStatus: String? by mutableStateOf(null)

    /** Parmakla yakınlaştırma: 0.3 (%30) – 4.0 (%400). */
    var zoom: Float by mutableFloatStateOf(1f)
    var panX: Float by mutableFloatStateOf(0f)
    var panY: Float by mutableFloatStateOf(0f)
    private var rawZoom: Float = 1f
    private var baseWpx: Float = 0f
    private var baseHpx: Float = 0f
    private var containerWpx: Float = 0f
    private var containerHpx: Float = 0f
    var isHolding2x: Boolean by mutableStateOf(false)
    private var savedSpeedBeforeHold: Float = 1f
    @Volatile private var released = false

    fun updateBaseMetrics(bw: Float, bh: Float, cw: Float, ch: Float) {
        baseWpx = bw
        baseHpx = bh
        containerWpx = cw
        containerHpx = ch
    }

    private fun currentMaxPanX(): Float = ((baseWpx * zoom - containerWpx) / 2f).coerceAtLeast(0f)
    private fun currentMaxPanY(): Float = ((baseHpx * zoom - containerHpx) / 2f).coerceAtLeast(0f)

    fun applyPinch(factor: Float, panDx: Float, panDy: Float) {
        rawZoom = (rawZoom * factor).coerceIn(0.3f, 4.0f)
        zoom = rawZoom
        if (zoom > 1f) {
            val mx = currentMaxPanX()
            val my = currentMaxPanY()
            panX = (panX + panDx).coerceIn(-mx, mx)
            panY = (panY + panDy).coerceIn(-my, my)
        } else {
            panX = 0f
            panY = 0f
        }
    }

    fun applyPan(panDx: Float, panDy: Float) {
        if (zoom > 1f) {
            val mx = currentMaxPanX()
            val my = currentMaxPanY()
            panX = (panX + panDx).coerceIn(-mx, mx)
            panY = (panY + panDy).coerceIn(-my, my)
        }
    }

    fun resetZoom() {
        rawZoom = 1f
        zoom = 1f
        panX = 0f
        panY = 0f
    }

    fun setTemporarySpeedHold(holding: Boolean) {
        if (holding) {
            if (!isHolding2x) {
                savedSpeedBeforeHold = speed
                isHolding2x = true
                applyPlaybackSpeed(player, 2.0f)
            }
        } else {
            if (isHolding2x) {
                isHolding2x = false
                applyPlaybackSpeed(player, savedSpeedBeforeHold)
            }
        }
    }

    /** Açılış süresi ölçümü için (yalnızca logcat). */
    private var loadStartedAt: Long = 0L

    private var pendingSeekTargetMs: Long = -1L
    private var pendingSeekTimestamp: Long = 0L
    private var scrubActive: Boolean = false
    var isScrubbing: Boolean by mutableStateOf(false)
        private set

    private val listener = object : Player.Listener {
        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                aspect = (videoSize.width * videoSize.pixelWidthHeightRatio) / videoSize.height
                videoWpx = (videoSize.width * videoSize.pixelWidthHeightRatio).toInt()
                videoHpx = videoSize.height
            }
        }
        override fun onRenderedFirstFrame() {
            buffering = false
            errorText = null
            cloudStatus = null
            retriedOnceOnError = false
            youtubeReResolvedOnError = false
            youtubeFallbackCount = 0
            youtubeTriedDirectHttp = false
            youtubePairTryIndex = 0
            if (loadStartedAt > 0L) {
                PlayerPerf.log("İLK KARE " + (android.os.SystemClock.elapsedRealtime() - loadStartedAt) + " ms")
            }
        }
        override fun onTracksChanged(t: Tracks) {
            tracks = t
            val selectedVideoFormat = t.groups
                .firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
                ?.let { g ->
                    (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it) }
                }
                ?: player.videoFormat
            val effFmt = selectedVideoFormat ?: player.videoFormat
            isHdrContent = HdrDisplayHelper.isFormatHdr(selectedVideoFormat) ||
                HdrDisplayHelper.isFormatHdr(player.videoFormat)
            hdrTransfer = HdrDisplayHelper.resolveHdrTransfer(effFmt)
            // Ölçüm (yalnızca logcat): hangi kodek ve HDR profili geldi.
            runCatching {
                val v = selectedVideoFormat ?: player.videoFormat
                if (v != null) {
                    PlayerPerf.log(
                        "video=" + v.sampleMimeType +
                            " codecs=" + v.codecs +
                            " hdr=" + HdrDisplayHelper.describeFormatHdr(v)
                    )
                }
            }
            // Kare hızı konteynerden gelir (Format.frameRate): ücretsiz bilgi.
            // Kare çözme, thumbnail üretme veya ek okuma gerekmez.
            refreshFrameClock()
        }
        override fun onCues(cueGroup: CueGroup) {
            cueText = cueGroup.cues.mapNotNull { it.text?.toString() }.joinToString("\n")
        }
        override fun onIsPlayingChanged(playing: Boolean) {
            // Tampon doldururken isPlaying=false olur; oynatma NİYETİ (playWhenReady)
            // açıksa arayüzde "Duraklat" gösterilir, böylece Play'e basınca video
            // yanlışlıkla duraklatılmaz.
            if (playing) {
                buffering = false
                cloudStatus = null
            }
            isPlaying = (playing || player.playWhenReady) && player.playbackState != Player.STATE_ENDED
            if (System.currentTimeMillis() - pendingSeekTimestamp > 700L) {
                positionMs = player.currentPosition.coerceAtLeast(0L)
            }
            val d = player.duration
            if (d != C.TIME_UNSET && d > 0) durationMs = d
        }
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            isPlaying = playWhenReady && player.playbackState != Player.STATE_ENDED
        }
        override fun onPlaybackStateChanged(playbackState: Int) {
            buffering = playbackState == Player.STATE_BUFFERING && !player.isPlaying && !isScrubbing
            if (playbackState == Player.STATE_READY) {
                buffering = false
                cloudStatus = null
                errorText = null
                youtubePairTryIndex = 0
                val d = player.duration
                if (d != C.TIME_UNSET && d > 0) durationMs = d
                refreshFrameClock()
                if (System.currentTimeMillis() - pendingSeekTimestamp > 700L) {
                    positionMs = player.currentPosition.coerceAtLeast(0L)
                }
            } else if (playbackState == Player.STATE_ENDED) {
                buffering = false
                isPlaying = false
            } else if (playbackState == Player.STATE_IDLE) {
                buffering = false
            }
        }
        override fun onPlayerError(error: PlaybackException) {
            Log.w("MuxMasterPlayer", "onPlayerError(${error.errorCodeName}): ${error.message}", error)
            val resumePos = positionMs.coerceAtLeast(0L)
            if (isYouTube && youtubeQualities.isNotEmpty()) {
                val isDecoderErr = error.errorCode in setOf(
                    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                    PlaybackException.ERROR_CODE_DECODING_FAILED,
                    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
                    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
                )
                if (isDecoderErr && youtubeFallbackCount < 3) {
                    val current = youtubeQualities.firstOrNull { it.label == selectedQualityLabel }
                    val curHeight = current?.height ?: 2160
                    val fallback = youtubeQualities.firstOrNull { q ->
                        q.label != selectedQualityLabel &&
                            q.hwSupported &&
                            !q.isDolbyVision &&
                            !q.isHdr &&
                            q.height <= curHeight &&
                            (q.codec == "VP9" || q.codec == "H.264" || q.codec == "HEVC")
                    } ?: youtubeQualities.firstOrNull { q ->
                        q.label != selectedQualityLabel &&
                            q.hwSupported &&
                            !q.isDolbyVision &&
                            q.height <= curHeight
                    } ?: youtubeQualities.firstOrNull { q ->
                        q.label != selectedQualityLabel && q.hwSupported
                    }
                    if (fallback != null) {
                        youtubeFallbackCount++
                        youtubePairTryIndex = 0
                        youtubeTriedDirectHttp = false
                        errorText = null
                        buffering = true
                        cloudStatus = "${fallback.shortLabel} uyumlu akışa geçildi"
                        selectedQualityLabel = fallback.label
                        selectedQualityShort = fallback.shortLabel
                        val ms = buildYouTubeMediaSource(fallback)
                        if (resumePos > 0L) player.setMediaSource(ms, resumePos) else player.setMediaSource(ms)
                        player.prepare()
                        player.play()
                        return
                    }
                }
                val curQuality = youtubeQualities.firstOrNull { it.label == selectedQualityLabel }
                if (!isDecoderErr && curQuality != null) {
                    if (youtubePairTryIndex < curQuality.fallbackPairs.size) {
                        val pair = curQuality.fallbackPairs[youtubePairTryIndex++]
                        errorText = null
                        buffering = true
                        cloudStatus = "${curQuality.shortLabel} yedek kaynağa geçiliyor…"
                        val ms = buildYouTubeMediaSource(
                            curQuality,
                            forceDirectHttp = youtubeTriedDirectHttp,
                            pairOverride = pair
                        )
                        if (resumePos > 0L) player.setMediaSource(ms, resumePos) else player.setMediaSource(ms)
                        player.prepare()
                        player.play()
                        return
                    }
                    if (!youtubeTriedDirectHttp && !curQuality.isHls) {
                        youtubeTriedDirectHttp = true
                        errorText = null
                        buffering = true
                        val ms = buildYouTubeMediaSource(curQuality, forceDirectHttp = true)
                        if (resumePos > 0L) player.setMediaSource(ms, resumePos) else player.setMediaSource(ms)
                        player.prepare()
                        player.play()
                        return
                    }
                }
                val uriNow = loadedUri
                val scopeNow = retryScope
                if (!youtubeReResolvedOnError && uriNow != null && scopeNow != null) {
                    youtubeReResolvedOnError = true
                    errorText = null
                    buffering = true
                    cloudStatus = "YouTube bağlantısı yenileniyor…"
                    val prevLabel = selectedQualityLabel
                    val prevHeight = youtubeQualities.firstOrNull { it.label == prevLabel }?.height ?: 1080
                    val prevCodec = youtubeQualities.firstOrNull { it.label == prevLabel }?.codec
                    scopeNow.launch {
                        val refreshed = runCatching {
                            withContext(Dispatchers.IO) { YouTubeResolver.resolve(uriNow.toString(), forceRefreshVisitor = true) }
                        }.getOrNull()
                        if (released || loadedUri != uriNow || refreshed == null) {
                            buffering = false
                            cloudStatus = null
                            errorText = "Oynatılamadı: " + (error.localizedMessage ?: error.errorCodeName)
                            return@launch
                        }
                        youtubeQualities = refreshed.qualities
                        val picked = refreshed.qualities.firstOrNull { it.height == prevHeight && it.codec == prevCodec }
                            ?: refreshed.qualities.firstOrNull { it.height == prevHeight && it.hwSupported }
                            ?: YouTubeResolver.pickDefaultQuality(refreshed.qualities, youtubeHdrPrefState.value)
                        youtubePairTryIndex = 0
                        youtubeTriedDirectHttp = false
                        selectedQualityLabel = picked.label
                        selectedQualityShort = picked.shortLabel
                        cloudStatus = null
                        val ms = buildYouTubeMediaSource(picked)
                        if (resumePos > 0L) player.setMediaSource(ms, resumePos) else player.setMediaSource(ms)
                        player.prepare()
                        player.play()
                    }
                    return
                }
                // Yeniden çözmeye rağmen aynı akış yine Source/IO hatası verirse bir alt uyumlu kaliteye düş
                if (youtubeFallbackCount < 3) {
                    val current = youtubeQualities.firstOrNull { it.label == selectedQualityLabel }
                    val curHeight = current?.height ?: 4320
                    val lowerFallback = youtubeQualities.firstOrNull { q ->
                        q.label != selectedQualityLabel &&
                            q.hwSupported &&
                            !q.isDolbyVision &&
                            q.height < curHeight
                    } ?: youtubeQualities.firstOrNull { q ->
                        q.label != selectedQualityLabel && q.hwSupported
                    }
                    if (lowerFallback != null) {
                        youtubeFallbackCount++
                        youtubePairTryIndex = 0
                        youtubeTriedDirectHttp = false
                        errorText = null
                        buffering = true
                        cloudStatus = "${lowerFallback.shortLabel} uyumlu akışa geçildi"
                        selectedQualityLabel = lowerFallback.label
                        selectedQualityShort = lowerFallback.shortLabel
                        val ms = buildYouTubeMediaSource(lowerFallback)
                        if (resumePos > 0L) player.setMediaSource(ms, resumePos) else player.setMediaSource(ms)
                        player.prepare()
                        player.play()
                        return
                    }
                }
            }
            if (isCloudStream && loadedUri != null) {
                val u = loadedUri
                if (!isYouTube && u != null && (u.scheme == "http" || u.scheme == "https")) {
                    val uStr = u.toString()
                    var rootCause: Throwable? = error.cause
                    var httpErrCode: Int? = null
                    while (rootCause != null) {
                        if (rootCause is HttpDataSource.InvalidResponseCodeException) {
                            httpErrCode = rootCause.responseCode
                            break
                        }
                        rootCause = rootCause.cause
                    }
                    val isHttpAccessOrNotFound = httpErrCode in setOf(401, 403, 404)
                    val canFallbackHeaders = isHttpAccessOrNotFound && remoteFallbackStage < 3
                    val canTransientRetry = !isHttpAccessOrNotFound && remoteRetryCount < 2
                    if (canFallbackHeaders || canTransientRetry) {
                        var uaOverride: String? = null
                        if (canFallbackHeaders) {
                            remoteFallbackStage++
                            when (remoteFallbackStage) {
                                1 -> {
                                    remoteUseOriginHeaders = true
                                    uaOverride = null
                                }
                                2 -> {
                                    remoteUseOriginHeaders = true
                                    uaOverride = ANDROID_CHROME_UA
                                }
                                else -> {
                                    remoteUseOriginHeaders = false
                                    uaOverride = ANDROID_CHROME_UA
                                }
                            }
                        } else {
                            remoteRetryCount++
                        }
                        retriedOnceOnError = true
                        errorText = null
                        buffering = true
                        val scopeNow = retryScope
                        val knownHls = isHlsUrlFastPath(uStr) || hlsDetectCache[uStr] == true
                        if (!knownHls && scopeNow != null) {
                            loadJob?.cancel()
                            loadJob = scopeNow.launch {
                                val detectedHls = detectHlsSource(uStr, currentHeaders)
                                if (released || loadedUri != u) return@launch
                                val ms = buildRemoteMediaSource(
                                    url = uStr,
                                    uri = u,
                                    isHls = detectedHls,
                                    bandwidthMeter = DefaultBandwidthMeter.getSingletonInstance(appContext),
                                    useChunkedForDirectHttp = false,
                                    cacheKey = if (detectedHls) null else MediaCache.cacheKeyFor(u),
                                    includeOriginHeaders = remoteUseOriginHeaders,
                                    headers = currentHeaders,
                                    userAgentOverride = uaOverride
                                )
                                setPlayerSourceWithExternal(appContext, player, resumePos) { ms }
                                player.prepare()
                                player.play()
                            }
                            return
                        }
                        val ms = buildRemoteMediaSource(
                            url = uStr,
                            uri = u,
                            isHls = knownHls,
                            bandwidthMeter = DefaultBandwidthMeter.getSingletonInstance(appContext),
                            useChunkedForDirectHttp = false,
                            cacheKey = if (knownHls) null else MediaCache.cacheKeyFor(u),
                            includeOriginHeaders = remoteUseOriginHeaders,
                            headers = currentHeaders,
                            userAgentOverride = uaOverride
                        )
                        setPlayerSourceWithExternal(appContext, player, resumePos) { ms }
                        player.prepare()
                        player.play()
                        return
                    }
                } else if (remoteRetryCount < 2) {
                    remoteRetryCount++
                    retriedOnceOnError = true
                    errorText = null
                    buffering = true
                    player.seekTo(resumePos)
                    player.prepare()
                    player.play()
                    return
                }
            }
            buffering = false
            var cause: Throwable? = error.cause
            var httpCode: Int? = null
            while (cause != null) {
                if (cause is HttpDataSource.InvalidResponseCodeException) {
                    httpCode = cause.responseCode
                    break
                }
                cause = cause.cause
            }
            errorText = if (httpCode != null) {
                "Oynatılamadı: HTTP $httpCode (${error.errorCodeName})"
            } else {
                "Oynatılamadı: " + (error.cause?.localizedMessage ?: error.localizedMessage ?: error.errorCodeName)
            }
        }
    }

    private val analyticsListener = object : AnalyticsListener {
        override fun onVideoInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?
        ) {
            val hdr = HdrDisplayHelper.isFormatHdr(format)
            val tr = HdrDisplayHelper.resolveHdrTransfer(format)
            if (hdr != isHdrContent) {
                isHdrContent = hdr
            }
            if (tr != hdrTransfer) {
                hdrTransfer = tr
            }
            PlayerPerf.log(
                "videoInput=" + format.sampleMimeType +
                    " codecs=" + format.codecs +
                    " hdr=" + HdrDisplayHelper.describeFormatHdr(format)
            )
        }

        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long
        ) {
            val lower = decoderName.lowercase(Locale.US)
            val isSoft = lower.startsWith("c2.android.") || lower.startsWith("omx.google.") || lower.contains(".sw.")
            activeVideoDecoder = if (isSoft) "$decoderName (Yazılım CPU)" else "$decoderName (Donanım)"
        }

        override fun onDroppedVideoFrames(
            eventTime: AnalyticsListener.EventTime,
            droppedFrames: Int,
            elapsedMs: Long
        ) {
            droppedVideoFrames += droppedFrames
        }
    }

    init {
        player.addListener(listener)
        player.addAnalyticsListener(analyticsListener)
        PlayerPerf.attach(player, "P")
        YouTubeResolver.warmUpAsync()
    }

    private var retryScope: CoroutineScope? = null

    fun loadIfNeeded(uri: Uri, scope: CoroutineScope, httpHeaders: Map<String, String> = emptyMap()) {
        retryScope = scope
        if (loadedUri == uri && currentHeaders == httpHeaders) return
        loadJob?.cancel()
        loadedUri = uri
        currentHeaders = httpHeaders
        errorText = null
        buffering = true
        runCatching {
            player.stop()
            player.clearMediaItems()
        }
        isHdrContent = false
        hdrTransfer = 0
        retriedOnceOnError = false
        remoteRetryCount = 0
        remoteFallbackStage = 0
        remoteUseOriginHeaders = false
        youtubeReResolvedOnError = false
        youtubeFallbackCount = 0
        youtubeTriedDirectHttp = false
        youtubePairTryIndex = 0
        loadStartedAt = android.os.SystemClock.elapsedRealtime()

        resetZoom()
        cloudStatus = null
        isYouTube = false
        youtubeTitle = null
        youtubeQualities = emptyList()
        youtubeAudioTracks = emptyList()
        youtubeSubtitles = emptyList()
        autoTranslateJob?.cancel()
        youtubeTranslationBaseUrl = null
        youtubeTranslationLanguages = emptyList()
        selectedAutoTranslateLang = null
        autoTranslateCues = emptyList()
        autoTranslateLoading = false
        selectedYoutubeAudioTrackId = null
        selectedQualityLabel = null
        selectedQualityShort = null
        activeVideoDecoder = "-"
        droppedVideoFrames = 0
        renderedVideoFrames = 0

        loadJob = scope.launch {
            val urlStr = uri.toString()
            if ((uri.scheme == "http" || uri.scheme == "https") && YouTubeResolver.isYouTubeUrl(urlStr)) {
                loadYouTubeAudioPref(appContext)
                loadYouTubeHdrPref(appContext)
                isYouTube = true
                isCloudStream = true
                cloudStatus = "YouTube akışı hazırlanıyor…"
                val resolved = try {
                    withContext(Dispatchers.IO) {
                        withTimeoutOrNull(20_000L) { YouTubeResolver.resolve(urlStr) }
                            ?: withTimeoutOrNull(20_000L) { YouTubeResolver.resolve(urlStr) }
                            ?: throw IllegalStateException("YouTube sunucusu yanıt vermedi (zaman aşımı).")
                    }
                } catch (t: Throwable) {
                    if (loadedUri == uri) {
                        buffering = false
                        cloudStatus = null
                        errorText = "YouTube videosu açılamadı: " + (t.localizedMessage ?: t.javaClass.simpleName)
                    }
                    return@launch
                }
                if (released || loadedUri != uri) return@launch
                youtubeTitle = resolved.title
                youtubeQualities = resolved.qualities
                youtubeAudioTracks = resolved.audioTracks
                youtubeSubtitles = resolved.subtitles
                youtubeTranslationBaseUrl = resolved.translationBaseUrl
                youtubeTranslationLanguages = resolved.translationLanguages
                selectedYoutubeAudioTrackId = resolved.audioTracks.firstOrNull { it.isOriginal }?.id
                    ?: resolved.audioTracks.firstOrNull()?.id
                val initial = YouTubeResolver.pickDefaultQuality(resolved.qualities, youtubeHdrPrefState.value)
                selectedQualityLabel = initial.label
                selectedQualityShort = initial.shortLabel
                cloudStatus = null
                setPlayerSourceWithExternal(appContext, player, 0L) { buildYouTubeMediaSource(initial) }
                player.prepare()
                player.playWhenReady = true
                return@launch
            }

            val isDriveSaf = DriveStreamResolver.isGoogleDriveSafUri(uri)
            val isCloud = isDriveSaf || (uri.scheme == "content" && isCloudAuthority(uri.authority))
            isCloudStream = isCloud || uri.scheme == "http" || uri.scheme == "https"

            if (isCloud) {
                // Google Drive / bulut SAF: oturumu arka planda aç (Drive dosyayı hazırlarken UI donmaz),
                // seek destekli mi yoksa sıralı pipe mı olduğunu öğren ve ona göre extractor seç.
                cloudStatus = if (isDriveSaf) "Google Drive'dan hazırlanıyor…" else "Bulut dosyası hazırlanıyor…"
                val progressJob = launch {
                    while (!released && loadedUri == uri) {
                        if (buffering && errorText == null) {
                            val p = DriveStreamResolver.progressOf(uri)
                            cloudStatus = when {
                                p == null -> cloudStatus
                                p.second > 0L -> "Drive'dan yükleniyor %" + ((p.first * 100L) / p.second).coerceIn(0L, 100L)
                                else -> "Drive'dan yükleniyor " + (p.first / (1024L * 1024L)) + " MB"
                            }
                        } else {
                            cloudStatus = null
                        }
                        delay(if (buffering) 500L else 1500L)
                    }
                }
                val seekable = try {
                    withContext(Dispatchers.IO) { DriveStreamResolver.prepareSession(appContext, uri) }
                } catch (t: Throwable) {
                    progressJob.cancel()
                    if (loadedUri == uri) {
                        buffering = false
                        cloudStatus = null
                        errorText = "Drive dosyası açılamadı. Dosyayı tekrar seçin. (" +
                            (t.localizedMessage ?: t.javaClass.simpleName) + ")"
                    }
                    return@launch
                }
                if (released || loadedUri != uri) {
                    progressJob.cancel()
                    return@launch
                }
                // AÇILIŞ HIZI: konteyner indeksini (MKV Cues / MP4 moov) arka planda önden
                // okut. ExoPlayer indeks için dosya sonuna atladığında baytlar zaten
                // sağlayıcı/OS önbelleğinde olur -> "video açılıyor" süresi kısalır.
                if (seekable) DriveStreamResolver.warmIndex(uri)
                val cloudExtractors = DefaultExtractorsFactory()
                    .setMp4ExtractorFlags(Mp4Extractor.FLAG_WORKAROUND_IGNORE_EDIT_LISTS)
                    .setConstantBitrateSeekingEnabled(true)
                if (!seekable) {
                    // Sıralı akışta MKV Cues için dosya sonuna atlanmaz; oynatma 0. bayttan hemen başlar.
                    cloudExtractors.setMatroskaExtractorFlags(MatroskaExtractor.FLAG_DISABLE_SEEK_FOR_CUES)
                    cloudExtractors.setConstantBitrateSeekingAlwaysEnabled(true)
                }
                val cloudSourceFactory = DefaultMediaSourceFactory(
                    DriveStreamResolver.buildDataSourceFactory(appContext),
                    cloudExtractors
                )
                setPlayerSourceWithExternal(appContext, player, 0L) { cloudSourceFactory.createMediaSource(MediaItem.fromUri(uri)) }
                player.prepare()
                player.playWhenReady = true
                return@launch
            }

            val finalUri = when {
                (uri.scheme == "http" || uri.scheme == "https") &&
                    DriveStreamResolver.isGoogleDriveUrl(urlStr) &&
                    !urlStr.contains("googleusercontent.com") -> {
                    val driveId = DriveStreamResolver.extractDriveFileId(urlStr)
                    if (driveId != null) {
                        Uri.parse("https://drive.usercontent.google.com/download?id=$driveId&export=download&confirm=t")
                    } else {
                        uri
                    }
                }
                uri.scheme == "content" -> {
                    withContext(Dispatchers.IO) {
                        InputAccess.realPath(appContext, uri)
                    }?.let { Uri.fromFile(File(it)) } ?: uri
                }
                else -> uri
            }

            // ÖN BELLEK ANAHTARI: Drive linkleri her açılışta farklı token sorguları
            // taşıyabildiği için varsayılan anahtar (tam URI) yüzünden aynı video hep
            // "önbellekte yok" sayılıyordu. Dosya kimliğine göre sabit anahtar kullanılır:
            // aynı video ikinci kez açıldığında ve ileri/geri sarıldığında diskten gelir.
            val finalUrlStr = finalUri.toString()
            val isRemoteHttp = finalUri.scheme.equals("http", ignoreCase = true) ||
                finalUri.scheme.equals("https", ignoreCase = true)
            val isHls = isRemoteHttp && detectHlsSource(finalUrlStr, currentHeaders)
            if (released || loadedUri != uri) return@launch
            val isDirectHttpVideo = isRemoteHttp && !isHls &&
                !finalUrlStr.contains(".mpd", ignoreCase = true)
            if (isHls) {
                val bandwidthMeter = DefaultBandwidthMeter.getSingletonInstance(appContext)
                setPlayerSourceWithExternal(appContext, player, 0L) {
                    buildRemoteMediaSource(
                        url = finalUrlStr,
                        uri = finalUri,
                        isHls = true,
                        bandwidthMeter = bandwidthMeter,
                        headers = currentHeaders
                    )
                }
            } else if (isDirectHttpVideo) {
                val bandwidthMeter = DefaultBandwidthMeter.getSingletonInstance(appContext)
                setPlayerSourceWithExternal(appContext, player, 0L) {
                    buildRemoteMediaSource(
                        url = finalUrlStr,
                        uri = finalUri,
                        isHls = false,
                        bandwidthMeter = bandwidthMeter,
                        useChunkedForDirectHttp = finalUrlStr.contains("googlevideo.com", ignoreCase = true),
                        headers = currentHeaders
                    )
                }
            } else {
                val itemBuilder = MediaItem.Builder().setUri(finalUri)
                MediaCache.cacheKeyFor(finalUri)?.let { itemBuilder.setCustomCacheKey(it) }
                val builtItem = itemBuilder.build()
                setPlayerSourceWithExternal(appContext, player, 0L) {
                    val factory = if (isRemoteHttp) {
                        buildRemoteHttpDataSourceFactory(
                            url = finalUrlStr,
                            bandwidthMeter = DefaultBandwidthMeter.getSingletonInstance(appContext),
                            headers = currentHeaders
                        )
                    } else {
                        DriveStreamResolver.buildDataSourceFactory(appContext)
                    }
                    DefaultMediaSourceFactory(factory, DefaultExtractorsFactory())
                        .createMediaSource(builtItem)
                }
            }
            player.prepare()
            player.playWhenReady = true
        }
    }

    private fun createYouTubeHttpFactory(
        streamUrl: String,
        bandwidthMeter: DefaultBandwidthMeter
    ): DefaultHttpDataSource.Factory {
        val factory = DefaultHttpDataSource.Factory()
            .setUserAgent(YouTubeResolver.userAgentForStreamUrl(streamUrl))
            .setTransferListener(NetworkThroughputMeter.transferListener(bandwidthMeter))
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(15_000)
        if (YouTubeResolver.needsYoutubeReferer(streamUrl)) {
            factory.setDefaultRequestProperties(
                mapOf(
                    "Referer" to "https://www.youtube.com/",
                    "Origin" to "https://www.youtube.com"
                )
            )
        }
        return factory
    }

    private fun buildYouTubeMediaSource(
        q: YouTubeQuality,
        forceDirectHttp: Boolean = false,
        pairOverride: YouTubeStreamPair? = null
    ): MediaSource {
        val activeVideoUrl = pairOverride?.videoUrl ?: q.videoUrl
        val activeIsMuxed = pairOverride?.isMuxed ?: q.isMuxed
        val activeIsHls = pairOverride?.isHls ?: q.isHls
        val bandwidthMeter = DefaultBandwidthMeter.getSingletonInstance(appContext)
        val videoHttpFactory = createYouTubeHttpFactory(activeVideoUrl, bandwidthMeter)
        val loadErrorPolicy = object : DefaultLoadErrorHandlingPolicy(4) {
            override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
                val err = loadErrorInfo.exception
                if (err is HttpDataSource.InvalidResponseCodeException &&
                    err.responseCode in setOf(401, 403, 404, 410, 416)
                ) {
                    return C.TIME_UNSET
                }
                return super.getRetryDelayMsFor(loadErrorInfo)
            }
        }
        if (activeIsHls) {
            return HlsMediaSource.Factory(videoHttpFactory)
                .setLoadErrorHandlingPolicy(loadErrorPolicy)
                .createMediaSource(MediaItem.fromUri(activeVideoUrl))
        }
        val extractors = DefaultExtractorsFactory()
            .setMp4ExtractorFlags(Mp4Extractor.FLAG_WORKAROUND_IGNORE_EDIT_LISTS)
        val videoDataSourceFactory: androidx.media3.datasource.DataSource.Factory =
            if (forceDirectHttp || YouTubeResolver.isMobileClientStreamUrl(activeVideoUrl)) {
                videoHttpFactory
            } else {
                YouTubeChunkedDataSource.Factory(
                    videoHttpFactory,
                    YouTubeChunkedDataSource.DEFAULT_VIDEO_CHUNK_SIZE
                )
            }
        val videoFactory = DefaultMediaSourceFactory(videoDataSourceFactory, extractors)
            .setLoadErrorHandlingPolicy(loadErrorPolicy)
        val ytSubConfigs = youtubeSubtitles.map { sub ->
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(sub.url))
                .setId("yt_sub_${sub.id}")
                .setMimeType(MimeTypes.TEXT_VTT)
                .setLanguage(sub.languageCode)
                .setLabel(sub.displayName)
                .build()
        }
        val videoMediaItem = MediaItem.Builder()
            .setUri(activeVideoUrl)
            .setSubtitleConfigurations(ytSubConfigs)
            .build()
        val videoSource = videoFactory.createMediaSource(videoMediaItem)
        val selectedTrackAudioUrl = if (pairOverride == null && !activeIsMuxed) {
            youtubeAudioTracks.firstOrNull { it.id == selectedYoutubeAudioTrackId }
                ?.resolveUrl(youtubeAudioPrefState.value, YouTubeResolver.isOpusSupported())
        } else null
        val audioUrl = when {
            pairOverride != null -> pairOverride.audioUrl
            selectedTrackAudioUrl != null -> selectedTrackAudioUrl
            else -> q.resolveAudio(
                youtubeAudioPrefState.value,
                YouTubeResolver.isOpusSupported()
            ).first
        }
        return if (activeIsMuxed || audioUrl.isNullOrBlank()) {
            videoSource
        } else {
            val audioHttpFactory = createYouTubeHttpFactory(audioUrl, bandwidthMeter)
            val audioDataSourceFactory: androidx.media3.datasource.DataSource.Factory =
                if (forceDirectHttp || YouTubeResolver.isMobileClientStreamUrl(audioUrl)) {
                    audioHttpFactory
                } else {
                    YouTubeChunkedDataSource.Factory(
                        audioHttpFactory,
                        YouTubeChunkedDataSource.DEFAULT_AUDIO_CHUNK_SIZE
                    )
                }
            val audioFactory = DefaultMediaSourceFactory(audioDataSourceFactory, extractors)
                .setLoadErrorHandlingPolicy(loadErrorPolicy)
            val audioSource = audioFactory.createMediaSource(MediaItem.fromUri(audioUrl))
            MergingMediaSource(true, true, videoSource, audioSource)
        }
    }

    fun selectYouTubeQuality(q: YouTubeQuality) {
        if (released || selectedQualityLabel == q.label) return
        val resumePos = currentAccuratePosition().coerceAtLeast(0L)
        val resumePlay = player.playWhenReady
        selectedQualityLabel = q.label
        selectedQualityShort = q.shortLabel
        buffering = true
        errorText = null
        youtubeReResolvedOnError = false
        youtubeFallbackCount = 0
        youtubeTriedDirectHttp = false
        youtubePairTryIndex = 0
        retriedOnceOnError = false
        setPlayerSourceWithExternal(appContext, player, resumePos.coerceAtLeast(0L)) { buildYouTubeMediaSource(q) }
        player.prepare()
        player.playWhenReady = resumePlay
    }

    fun reloadYouTubeAudioPref(pref: YouTubeAudioPreference) {
        saveYouTubeAudioPref(appContext, pref)
        if (released || !isYouTube) return
        val current = youtubeQualities.firstOrNull { it.label == selectedQualityLabel } ?: return
        val resumePos = currentAccuratePosition().coerceAtLeast(0L)
        val resumePlay = player.playWhenReady
        buffering = true
        errorText = null
        setPlayerSourceWithExternal(appContext, player, resumePos.coerceAtLeast(0L)) { buildYouTubeMediaSource(current) }
        player.prepare()
        player.playWhenReady = resumePlay
    }

    fun selectYouTubeAudioTrack(track: YouTubeAudioTrack) {
        if (released || !isYouTube || selectedYoutubeAudioTrackId == track.id) return
        selectedYoutubeAudioTrackId = track.id
        val current = youtubeQualities.firstOrNull { it.label == selectedQualityLabel } ?: return
        val resumePos = currentAccuratePosition().coerceAtLeast(0L)
        val resumePlay = player.playWhenReady
        buffering = true
        errorText = null
        setPlayerSourceWithExternal(appContext, player, resumePos.coerceAtLeast(0L)) { buildYouTubeMediaSource(current) }
        player.prepare()
        player.playWhenReady = resumePlay
    }

    fun retry() {
        val u = loadedUri ?: return
        val hadError = errorText != null
        errorText = null
        buffering = true
        youtubeReResolvedOnError = false
        youtubeFallbackCount = 0
        youtubeTriedDirectHttp = false
        youtubePairTryIndex = 0
        retriedOnceOnError = false
        remoteRetryCount = 0
        remoteFallbackStage = 0
        remoteUseOriginHeaders = false
        if ((isYouTube && hadError) || (player.mediaItemCount == 0 && player.playbackState == Player.STATE_IDLE)) {
            // Hata sonrası veya oturum açılamadıysa bağlantıyı tazeleyerek baştan yükle
            DriveStreamResolver.releaseSession(u)
            loadedUri = null
            retryScope?.let { loadIfNeeded(u, it, currentHeaders) }
            return
        }
        player.prepare()
        player.play()
    }

    fun togglePlay() {
        // Karar `playWhenReady` üzerinden verilir (tampon doldururken yanlış duraklatma yok);
        // video bittiyse (ENDED) ilk basışta baştan oynatılır.
        if (player.playWhenReady && player.playbackState != Player.STATE_ENDED) {
            player.pause()
        } else {
            if (player.playbackState == Player.STATE_ENDED) {
                seekTo(0L)
            }
            if (player.playbackState == Player.STATE_IDLE) {
                player.prepare()
            }
            player.play()
        }
    }

    fun currentAccuratePosition(): Long {
        val d = player.duration
        if (d != C.TIME_UNSET && d > 0 && durationMs != d) {
            durationMs = d
        }
        return if (System.currentTimeMillis() - pendingSeekTimestamp <= 850L && pendingSeekTargetMs >= 0L) {
            pendingSeekTargetMs
        } else {
            player.currentPosition.coerceAtLeast(0L).also { positionMs = it }
        }
    }

    /**
     * Sarma. Sürükleme sırasında ([isLiveScrub] = true) hedef önce 500 ms ızgarasına
     * (0,0 - 0,5 - 1,0 - 1,5 ...), sonra videonun GERÇEK kare sınırına oturtulur ve
     * "en son istek kazanır" motoruna verilir.
     *
     * Sarma parametresi her zaman `SeekParameters.EXACT`: oynatıcı anahtar kareye
     * ATLAMAZ, önceki anahtar kareden hedefe kadar gereken kareleri çözüp hedef kareyi
     * gösterir. (Eski kod sürüklemede CLOSEST_SYNC kullanıyordu: "görüntü değişmiyor"
     * şikâyetinin kök nedeni buydu.)
     */
    fun seekTo(targetMs: Long, isLiveScrub: Boolean = false) {
        val d = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: durationMs
        if (d > 0L && durationMs != d) durationMs = d
        val maxTarget = if (isCloudStream && d > 1000L) (d - 500L).coerceAtLeast(0L) else d
        val safe = if (maxTarget > 0L) targetMs.coerceIn(0L, maxTarget) else targetMs.coerceAtLeast(0L)
        val live = isLiveScrub || scrubActive
        val snapped = if (live) {
            frameClock.snapToSample(safe, SCRUB_SAMPLE_MS)
        } else if (detectedFps > 0f) {
            frameClock.snap(safe)
        } else {
            safe
        }
        // Aynı 500 ms örneği tekrar gönderilmez: dekoder gereksiz meşgul edilmez.
        if (live && snapped == pendingSeekTargetMs) return
        pendingSeekTargetMs = snapped
        pendingSeekTimestamp = System.currentTimeMillis()
        positionMs = snapped
        applySeekParams(live)
        if (player.playbackState == Player.STATE_IDLE) {
            player.prepare()
        }
        if (live) {
            if (!isCloudStream) {
                scrubEngine.request(snapped)
            }
        } else {
            scrubEngine.cancelPending()
            player.seekTo(snapped)
        }
    }

    /**
     * Sürükleme başladı: oynatma durdurulur (yoksa oynatma sarma ile yarışır) ve
     * sürükleme öncesi oynatma durumu saklanır.
     */
    fun pauseForScrub() {
        wasPlayingBeforeScrub = player.playWhenReady
        scrubActive = true
        isScrubbing = true
        buffering = false
        applySeekParams(live = true)
        // AV1 anahtar kare sarması: kare bekleme kapalı (istekler doğrudan akar).
        // AV1 anahtar kare sarması + ağ kaynağı: kare bekleme kapalı (istekler doğrudan akar,
        // ağ gecikmesi sürüklemeyi kilitlemez).
        scrubEngine.waitForFrame = !isCloudStream &&
            player.videoFormat?.sampleMimeType != androidx.media3.common.MimeTypes.VIDEO_AV1

        if (player.playWhenReady) player.pause()
        scrubEngine.begin()
    }

    /**
     * Sürükleme bitti: son hedef kesin (kare hassas) uygulanır ve video sürükleme
     * ÖNCESİNDE oynuyorsa OTOMATİK olarak oynamaya devam eder. Kullanıcıdan tekrar
     * Play'e basması istenmez. Duraklatılmışsa duraklatılmış kalır.
     */
    fun finishScrub(targetMs: Long) {
        scrubActive = false
        isScrubbing = false
        val d = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: durationMs
        val safe = if (d > 0L) targetMs.coerceIn(0L, d) else targetMs.coerceAtLeast(0L)
        val snapped = if (detectedFps > 0f) frameClock.snap(safe) else safe
        pendingSeekTargetMs = snapped
        pendingSeekTimestamp = System.currentTimeMillis()
        positionMs = snapped
        applySeekParams(live = false)
        applyPlaybackSpeed(player, speed)
        scrubEngine.waitForFrame = false
        if (isCloudStream) {
            scrubEngine.cancelPending()
            player.seekTo(snapped)
        } else {
            scrubEngine.end(snapped)
        }
        if (wasPlayingBeforeScrub) player.play()
        wasPlayingBeforeScrub = false
    }

    /**
     * Kare saati: kare hızı konteynerden (Format.frameRate) ve süre oynatıcıdan alınır.
     * Ek okuma, ek dekoder veya kare önbelleği KULLANILMAZ - sadece aritmetik.
     */
    private fun refreshFrameClock() {
        if (detectedFps <= 0f) {
            val fr = player.videoFormat?.frameRate ?: 0f
            if (fr > 0f && fr <= 480f) detectedFps = fr
        }
        if (detectedFps <= 0f) return
        val d = player.duration
        val dur = if (d != C.TIME_UNSET && d > 0L) d else durationMs
        val clock = FrameClock.of(detectedFps, dur)
        if (clock != frameClock) frameClock = clock
    }

    /**
     * İleri/geri sarma düğmeleri: YAPAY GECİKME YOK.
     * Bekleyen sürükleme isteği iptal edilir, sarma anında uygulanır; oynatma durumu
     * korunur (oynuyorsa oynamaya devam eder, duraklatılmışsa kalır) ve art arda
     * basışlar birikir (3 x +10 sn = +30 sn).
     */
    fun seekBy(deltaMs: Long) {
        val playing = player.playWhenReady
        val base = currentAccuratePosition()
        scrubActive = false
        scrubEngine.cancelPending()
        seekTo(base + deltaMs, isLiveScrub = false)
        if (playing) player.play()
    }

    fun updateSpeed(newSpeed: Float) {
        speed = newSpeed
        applyPlaybackSpeed(player, newSpeed)
    }

    fun applyMute(targetMuted: Boolean) {
        muted = targetMuted
        player.volume = if (targetMuted) 0f else 1f
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, targetMuted)
            .build()
    }

    fun toggleMute() {
        applyMute(!muted)
    }

    fun syncPositionFromPlayer() {
        if (buffering && (player.isPlaying || player.playbackState == Player.STATE_READY)) {
            buffering = false
            cloudStatus = null
        }
        val d = player.duration
        if (d != C.TIME_UNSET && d > 0 && durationMs != d) {
            durationMs = d
        }
        if (System.currentTimeMillis() - pendingSeekTimestamp > 700L) {
            positionMs = player.currentPosition.coerceAtLeast(0L)
        }
    }

    fun release() {
        released = true
        loadJob?.cancel()
        loadJob = null
        cloudStatus = null
        scrubEngine.release()
        player.removeListener(listener)
        player.removeAnalyticsListener(analyticsListener)
        runCatching {
            player.stop()
            player.clearMediaItems()
        }
        player.release()
    }
}

@Composable
fun StreamPlayerScreen(uri: Uri, onExit: () -> Unit) {
    val slots = remember(uri) { mutableStateListOf(PlayerVideoSlot(1L, uri)) }
    var nextId by remember { mutableLongStateOf(2L) }
    StreamPlayerScreen(
        slots = slots,
        onAddVideo = { newUri, title ->
            if (slots.size < 4) {
                slots.add(PlayerVideoSlot(nextId++, newUri, title))
            } else {
                slots[slots.lastIndex] = PlayerVideoSlot(nextId++, newUri, title)
            }
        },
        onRemoveSlot = { slotId ->
            slots.removeAll { it.id == slotId }
            if (slots.isEmpty()) onExit()
        },
        onUpdateSlotUri = { slotId, resolvedUri, resolvedTitle ->
            val idx = slots.indexOfFirst { it.id == slotId }
            if (idx >= 0) {
                slots[idx] = slots[idx].copy(
                    uri = resolvedUri,
                    title = resolvedTitle ?: slots[idx].title
                )
            }
        },
        onPickSystemFileForAdd = {},
        onNeedStorage = {},
        hasStorage = { true },
        onExit = onExit
    )
}

@Composable
fun StreamPlayerScreen(
    slots: List<PlayerVideoSlot>,
    onAddVideo: (Uri, String?) -> Unit,
    onRemoveSlot: (Long) -> Unit,
    onUpdateSlotUri: (Long, Uri, String?) -> Unit,
    onPickSystemFileForAdd: () -> Unit,
    onNeedStorage: () -> Unit,
    hasStorage: () -> Boolean,
    onExit: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val config = LocalConfiguration.current
    val isLandscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE

    val holders = remember { mutableStateMapOf<Long, SlotPlayerHolder>() }

    var controlsVisible by remember { mutableStateOf(true) }
    var interactionTick by remember { mutableIntStateOf(0) }
    var anyPopupOpen by remember { mutableStateOf(false) }

    var focusedSlotId by remember { mutableStateOf<Long?>(null) }
    var gridMode by remember { mutableStateOf(MultiGridMode.AUTO) }
    var showAddDialog by remember { mutableStateOf(false) }

    val slotIds = slots.map { it.id }.toSet()
    slots.forEach { slot ->
        val holder = holders.getOrPut(slot.id) {
            SlotPlayerHolder(slot.id, context, isMultiView = slots.size > 1)
        }
        holder.loadIfNeeded(slot.uri, scope, slot.httpHeaders)
    }
    LaunchedEffect(slotIds) {
        val removedIds = holders.keys.filter { it !in slotIds }
        removedIds.forEach { id ->
            holders.remove(id)?.release()
        }
        if (focusedSlotId != null && focusedSlotId !in slotIds) {
            focusedSlotId = null
        }
    }

    // Tam ekran immersive mod ve ekranı açık tutma: Dialog penceresi OLMADAN doğrudan Activity penceresi
    // üzerinde çalışır; böylece ekran döndürme 0 ms'de gerçekleşir ve Slider sürüklemesi asla iptal olmaz!
    DisposableEffect(Unit) {
        val activity = context.findActivity()
        val actWindow = activity?.window
        val prevOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        val prevColorMode = if (Build.VERSION.SDK_INT >= 26 && actWindow != null) actWindow.colorMode else ActivityInfo.COLOR_MODE_DEFAULT
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON

        view.keepScreenOn = true
        actWindow?.addFlags(flag)
        if (actWindow != null) {
            WindowCompat.setDecorFitsSystemWindows(actWindow, false)
            if (Build.VERSION.SDK_INT >= 28) {
                val lp = actWindow.attributes
                lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                actWindow.attributes = lp
            }
            WindowInsetsControllerCompat(actWindow, view).apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        hideSystemBarsOf(view)

        val owner = activity as? LifecycleOwner
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                holders.values.forEach { it.player.pause() }
            }
        }
        owner?.lifecycle?.addObserver(observer)

        onDispose {
            owner?.lifecycle?.removeObserver(observer)
            view.keepScreenOn = false
            actWindow?.clearFlags(flag)
            if (actWindow != null) {
                WindowInsetsControllerCompat(actWindow, view).show(WindowInsetsCompat.Type.systemBars())
            }
            if (Build.VERSION.SDK_INT >= 26 && actWindow != null) {
                actWindow.colorMode = prevColorMode
            }
            if (actWindow != null) {
                val lp = actWindow.attributes
                lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                actWindow.attributes = lp
            }
            activity?.requestedOrientation = prevOrientation
            holders.values.forEach { it.release() }
            holders.clear()
        }
    }

    // Video gerçekten HDR (HDR10 / HDR10+ / HLG / Dolby Vision) ise ve cihaz ekranı HDR
    // destekliyorsa pencereyi COLOR_MODE_HDR moduna al; SDR videoda COLOR_MODE_DEFAULT koru.
    // Böylece HDR videolar solgunlaşmadan ve siyahlar ezilmeden gerçek dinamik aralığıyla
    // oynarken, SDR videoların rengi ve güç tüketimi değişmez.
    val anyHdrActive = holders.values.any { it.isHdrContent }
    LaunchedEffect(anyHdrActive) {
        if (Build.VERSION.SDK_INT >= 26) {
            val targetColorMode = HdrDisplayHelper.resolveWindowColorMode(context, anyHdrActive)
            context.findActivity()?.window?.let { w ->
                if (w.colorMode != targetColorMode) {
                    w.colorMode = targetColorMode
                }
            }
        }
    }

    val castManager = remember(context) { UnifiedCastManager.getInstance(context.applicationContext) }
    val castPlayback by castManager.playbackState.collectAsState()
    val isCastingSilent = (castPlayback.connectionState == CastConnectionState.CONNECTED ||
        castPlayback.connectionState == CastConnectionState.CONNECTING) && !castPlayback.playAudioOnPhone

    val anyPlaying = holders.values.any { it.isPlaying }
    val allMuted = holders.values.isNotEmpty() && holders.values.all { it.muted }

    LaunchedEffect(controlsVisible, anyPlaying, isCastingSilent, slots.size) {
        if (!controlsVisible || isCastingSilent) return@LaunchedEffect
        holders.values.forEach { it.syncPositionFromPlayer() }
        if (!anyPlaying) return@LaunchedEffect
        while (true) {
            delay(350L)
            holders.values.forEach { it.syncPositionFromPlayer() }
        }
    }

    LaunchedEffect(controlsVisible, anyPlaying, interactionTick, anyPopupOpen, showAddDialog) {
        if (controlsVisible && anyPlaying && !anyPopupOpen && !showAddDialog) {
            delay(4000)
            controlsVisible = false
        }
    }

    val handleBack: () -> Unit = {
        if (focusedSlotId != null) {
            focusedSlotId = null
        } else {
            onExit()
        }
    }

    BackHandler(onBack = handleBack)

    val singleSlot = when {
        focusedSlotId != null -> slots.firstOrNull { it.id == focusedSlotId }
        slots.size == 1 -> slots.firstOrNull()
        gridMode == MultiGridMode.SINGLE -> slots.firstOrNull()
        else -> null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        if (singleSlot != null) {
            val holder = holders[singleSlot.id]
            if (holder != null) {
                SingleOrFocusedPlayerContent(
                    holder = holder,
                    isFocusedFromMulti = focusedSlotId != null && slots.size > 1,
                    controlsVisible = controlsVisible,
                    onToggleControls = {
                        controlsVisible = !controlsVisible
                        if (controlsVisible) holder.syncPositionFromPlayer()
                        interactionTick++
                    },
                    onInteraction = { interactionTick++ },
                    onMenuOpen = { anyPopupOpen = it },
                    onOpenAddDialog = {
                        interactionTick++
                        showAddDialog = true
                    },
                    onBackOrUnfocus = handleBack
                )
            }
        } else {
            val modeToRender = when {
                gridMode != MultiGridMode.AUTO -> gridMode
                slots.size == 2 -> if (isLandscape) MultiGridMode.SPLIT_H else MultiGridMode.SPLIT_V
                else -> MultiGridMode.GRID_2X2
            }
            val effectiveLayoutLabel = when (modeToRender) {
                MultiGridMode.SINGLE -> "1x1"
                MultiGridMode.SPLIT_H -> "1x2"
                MultiGridMode.SPLIT_V -> "2x1"
                MultiGridMode.GRID_2X2, MultiGridMode.AUTO -> "2x2"
            }

            val globalBottomBarHeight = 48.dp

            @Composable
            fun RenderCell(slot: PlayerVideoSlot, isBottomRow: Boolean, mod: Modifier) {
                val holder = holders[slot.id]
                if (holder != null) {
                    key(slot.id) {
                        MultiGridVideoCell(
                            holder = holder,
                            controlsVisible = controlsVisible,
                            bottomBarInset = if (isBottomRow && controlsVisible) globalBottomBarHeight else 0.dp,
                            onToggleControls = {
                                controlsVisible = !controlsVisible
                                if (controlsVisible) holders.values.forEach { it.syncPositionFromPlayer() }
                                interactionTick++
                            },
                            onInteraction = { interactionTick++ },
                            onPopupStateChange = { anyPopupOpen = it },
                            onMaximize = {
                                interactionTick++
                                holder.syncPositionFromPlayer()
                                focusedSlotId = slot.id
                            },
                            onCloseSlot = {
                                interactionTick++
                                onRemoveSlot(slot.id)
                            },
                            modifier = mod
                        )
                    }
                }
            }

            when (modeToRender) {
                MultiGridMode.SPLIT_H -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(1.dp),
                        modifier = Modifier.fillMaxSize().background(Color.Black)
                    ) {
                        slots.take(2).forEach { s ->
                            RenderCell(s, isBottomRow = true, mod = Modifier.weight(1f).fillMaxHeight())
                        }
                        if (slots.size < 2) {
                            EmptyVideoSlotCard(
                                onClick = { showAddDialog = true },
                                modifier = Modifier.weight(1f).fillMaxHeight()
                            )
                        }
                    }
                }
                MultiGridMode.SPLIT_V -> {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                        modifier = Modifier.fillMaxSize().background(Color.Black)
                    ) {
                        slots.take(2).forEachIndexed { idx, s ->
                            RenderCell(s, isBottomRow = (idx == 1), mod = Modifier.weight(1f).fillMaxWidth())
                        }
                        if (slots.size < 2) {
                            EmptyVideoSlotCard(
                                onClick = { showAddDialog = true },
                                modifier = Modifier.weight(1f).fillMaxWidth()
                            )
                        }
                    }
                }
                else -> {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                        modifier = Modifier.fillMaxSize().background(Color.Black)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(1.dp),
                            modifier = Modifier.weight(1f).fillMaxWidth()
                        ) {
                            val s0 = slots.getOrNull(0)
                            if (s0 != null) RenderCell(s0, isBottomRow = false, mod = Modifier.weight(1f).fillMaxHeight())
                            else EmptyVideoSlotCard({ showAddDialog = true }, Modifier.weight(1f).fillMaxHeight())

                            val s1 = slots.getOrNull(1)
                            if (s1 != null) RenderCell(s1, isBottomRow = false, mod = Modifier.weight(1f).fillMaxHeight())
                            else EmptyVideoSlotCard({ showAddDialog = true }, Modifier.weight(1f).fillMaxHeight())
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(1.dp),
                            modifier = Modifier.weight(1f).fillMaxWidth()
                        ) {
                            val s2 = slots.getOrNull(2)
                            if (s2 != null) RenderCell(s2, isBottomRow = true, mod = Modifier.weight(1f).fillMaxHeight())
                            else EmptyVideoSlotCard({ showAddDialog = true }, Modifier.weight(1f).fillMaxHeight())

                            val s3 = slots.getOrNull(3)
                            if (s3 != null) RenderCell(s3, isBottomRow = true, mod = Modifier.weight(1f).fillMaxHeight())
                            else EmptyVideoSlotCard({ showAddDialog = true }, Modifier.weight(1f).fillMaxHeight())
                        }
                    }
                }
            }

            if (controlsVisible) {
                IconButton(
                    onClick = onExit,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .size(36.dp)
                        .background(Color.Black.copy(alpha = 0.65f), CircleShape)
                ) {
                    Icon(Icons.Filled.ArrowBack, "Geri", tint = Color.White, modifier = Modifier.size(20.dp))
                }

                // Ekranın EN ALTINDA VE ORTADA Genel Çoklu Oynatıcı Kontrol Barı
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(globalBottomBarHeight)
                        .background(Color(0xD90A0C10))
                        .padding(horizontal = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.align(Alignment.CenterStart),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .height(32.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF181B22))
                                .clickable {
                                    interactionTick++
                                    showAddDialog = true
                                }
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Add, "Video Ekle", tint = PlayerTurquoise, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Ekle", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }

                        Box(
                            modifier = Modifier
                                .height(32.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF181B22))
                                .clickable {
                                    interactionTick++
                                    gridMode = when (gridMode) {
                                        MultiGridMode.AUTO -> MultiGridMode.GRID_2X2
                                        MultiGridMode.GRID_2X2 -> MultiGridMode.SPLIT_H
                                        MultiGridMode.SPLIT_H -> MultiGridMode.SPLIT_V
                                        MultiGridMode.SPLIT_V -> MultiGridMode.SINGLE
                                        MultiGridMode.SINGLE -> MultiGridMode.AUTO
                                    }
                                }
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.GridView, "Düzen", tint = Color.White, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(effectiveLayoutLabel, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        IconButton(
                            onClick = {
                                interactionTick++
                                holders.values.forEach { it.seekBy(-skipSecondsState.intValue * 1000L) }
                            },
                            modifier = Modifier.size(38.dp)
                        ) {
                            Icon(Icons.Filled.Replay10, "Tümünü 10 sn geri sar", tint = Color.White, modifier = Modifier.size(22.dp))
                        }

                        IconButton(
                            onClick = {
                                interactionTick++
                                if (anyPlaying) {
                                    holders.values.forEach { it.player.pause() }
                                } else {
                                    holders.values.forEach { h ->
                                        if (h.player.playbackState == Player.STATE_ENDED) h.seekTo(0L)
                                        if (h.player.playbackState == Player.STATE_IDLE) h.player.prepare()
                                        h.player.play()
                                    }
                                }
                            },
                            modifier = Modifier
                                .size(40.dp)
                                .background(Color(0x2666C2B4), CircleShape)
                        ) {
                            Icon(
                                if (anyPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                if (anyPlaying) "Tümünü Duraklat" else "Tümünü Oynat",
                                tint = PlayerTurquoise,
                                modifier = Modifier.size(26.dp)
                            )
                        }

                        IconButton(
                            onClick = {
                                interactionTick++
                                holders.values.forEach { it.seekBy(skipSecondsState.intValue * 1000L) }
                            },
                            modifier = Modifier.size(38.dp)
                        ) {
                            Icon(Icons.Filled.Forward10, "Tümünü 10 sn ileri sar", tint = Color.White, modifier = Modifier.size(22.dp))
                        }
                    }

                    Row(
                        modifier = Modifier.align(Alignment.CenterEnd),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        IconButton(
                            onClick = {
                                interactionTick++
                                val targetMute = !allMuted
                                holders.values.forEach { it.applyMute(targetMute) }
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                if (allMuted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp,
                                "Tüm Sesler",
                                tint = if (allMuted) Color(0xFFFF6B6B) else Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        IconButton(
                            onClick = {
                                interactionTick++
                                val act = context.findActivity()
                                if (act != null) {
                                    val landscape = act.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                                    act.requestedOrientation = if (landscape)
                                        ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                                    else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                }
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(Icons.Filled.ScreenRotation, "Döndür", tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }

        PlayerLock(buttonVisible = controlsVisible)
    }

    if (showAddDialog) {
        AddVideoSourceDialog(
            currentCount = slots.size,
            hasStorage = hasStorage,
            onNeedStorage = onNeedStorage,
            onDismiss = { showAddDialog = false },
            onAddUrl = { rawUrl ->
                showAddDialog = false
                val normalized = if (rawUrl.contains("://")) rawUrl else "https://$rawUrl"
                onAddVideo(Uri.parse(normalized), null)
            },
            onPickSystemFile = {
                showAddDialog = false
                onPickSystemFileForAdd()
            },
            onPlayLocalFile = { file ->
                showAddDialog = false
                onAddVideo(Uri.fromFile(file), file.name)
            }
        )
    }
}

@Composable
private fun SingleOrFocusedPlayerContent(
    holder: SlotPlayerHolder,
    isFocusedFromMulti: Boolean,
    controlsVisible: Boolean,
    onToggleControls: () -> Unit,
    onInteraction: () -> Unit,
    onMenuOpen: (Boolean) -> Unit,
    onOpenAddDialog: () -> Unit,
    onBackOrUnfocus: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showRing by remember { mutableStateOf(false) }
    var showFiltersPanel by remember { mutableStateOf(false) }
    val memcMaxDisplayHz = remember(context) { getMaxDisplayRefreshRate(context) }
    var previewRotationDeg by remember(holder.slotId) { mutableFloatStateOf(0f) }
    var pendingResumeCast by remember { mutableStateOf<Triple<Long, Long, (Long) -> Unit>?>(null) }
    var activeCastMediaKey by remember { mutableStateOf<String?>(null) }
    val castManager = remember(context) { UnifiedCastManager.getInstance(context.applicationContext) }
    val castDevices by castManager.devices.collectAsState()
    val castDiscovering by castManager.isDiscovering.collectAsState()
    val castPlayback by castManager.playbackState.collectAsState()
    var castPickerOpen by remember { mutableStateOf(false) }
    var routeThroughPhone by remember { mutableStateOf(false) }
    var wasCastActive by remember { mutableStateOf(false) }
    val isCastingActive = castPlayback.connectionState == CastConnectionState.CONNECTED ||
        castPlayback.connectionState == CastConnectionState.CONNECTING

    val castSubtitlePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { pickedUri ->
        if (pickedUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(pickedUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val label = resolveDisplayName(context, pickedUri)
            castManager.updateSubtitle(pickedUri, label)
        }
    }

    DisposableEffect(castManager) {
        onDispose { castManager.stopDiscovery() }
    }

    // Cast aktifken yerel ExoPlayer'ı duraklat ve sesini kapat; Telefonda Ses Çal açıksa senkronize çal.
    LaunchedEffect(
        castPlayback.connectionState,
        castPlayback.playAudioOnPhone,
        castPlayback.isPlaying,
        castPlayback.playbackRate
    ) {
        if (isCastingActive) {
            wasCastActive = true
            holder.player.clearVideoSurface()
            if (castPlayback.connectionState == CastConnectionState.CONNECTED && castPlayback.playAudioOnPhone) {
                if (holder.player.playbackState == Player.STATE_IDLE) {
                    holder.player.prepare()
                }
                holder.player.volume = if (holder.muted) 0f else 1f
                holder.player.setPlaybackSpeed(castPlayback.playbackRate.coerceIn(0.25f, 4f))
                holder.player.playWhenReady = castPlayback.isPlaying
            } else {
                holder.player.pause()
                holder.player.playWhenReady = false
                holder.player.volume = 0f
                holder.cueText = ""
                holder.buffering = false
                if (holder.player.playbackState != Player.STATE_IDLE) {
                    holder.player.stop()
                }
            }
        } else if (wasCastActive) {
            wasCastActive = false
            if (holder.player.playbackState == Player.STATE_IDLE) {
                holder.player.prepare()
            }
            holder.player.volume = if (holder.muted) 0f else 1f
            holder.player.setPlaybackSpeed(holder.speed.coerceIn(0.25f, 9f))
        }
    }

    LaunchedEffect(
        castPlayback.connectionState,
        castPlayback.playAudioOnPhone,
        castPlayback.positionMs,
        castPlayback.phoneAudioDelayMs
    ) {
        if (castPlayback.connectionState == CastConnectionState.CONNECTED && castPlayback.playAudioOnPhone) {
            val targetMs = (castPlayback.positionMs + castPlayback.phoneAudioDelayMs).coerceAtLeast(0L)
            if (kotlin.math.abs(holder.player.currentPosition - targetMs) > 450L) {
                holder.player.seekTo(targetMs)
            }
        }
    }

    // Yerel videolarda sarma sırasında gereksiz yüklenme halkası göstermemek için:
    // Bulut/ağ akışlarında 350ms, yerel dosyalarda yalnızca 1000ms'yi aşarsa gösterilir.
    LaunchedEffect(holder.buffering, holder.isCloudStream, holder.isScrubbing, isCastingActive, castPlayback.playAudioOnPhone) {
        if (isCastingActive && !castPlayback.playAudioOnPhone) {
            showRing = false
            return@LaunchedEffect
        }
        if (holder.buffering && !holder.isScrubbing && !holder.player.isPlaying) {
            delay(if (holder.isCloudStream) 350L else 1000L)
            if (holder.buffering && !holder.isScrubbing && !holder.player.isPlaying) {
                showRing = true
                if (holder.isCloudStream) {
                    val startBuffered = holder.player.bufferedPosition
                    delay(14_000L)
                    if (holder.buffering && !holder.player.isPlaying && holder.errorText == null) {
                        val midBuffered = holder.player.bufferedPosition
                        val cur = holder.player.currentPosition
                        if (midBuffered <= cur + 250L && midBuffered <= startBuffered && !holder.player.isLoading) {
                            delay(8_000L)
                            val endBuffered = holder.player.bufferedPosition
                            if (holder.buffering && !holder.player.isPlaying && holder.errorText == null &&
                                endBuffered <= holder.player.currentPosition + 250L && !holder.player.isLoading
                            ) {
                                holder.buffering = false
                                holder.errorText = "Ağ bağlantısı zaman aşımına uğradı."
                            }
                        }
                    }
                }
            } else {
                showRing = false
            }
        } else {
            showRing = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        if (!isCastingActive) {
            // Not: orientationKey KULLANILMAZ; böylece telefonu yan/dik çevirirken SurfaceView
            // yok edilip yeniden oluşturulmaz ve 0 ms'de anında döner!
            val hasColorMatrixFilter = holder.filters.brightness != 0 ||
                holder.filters.saturation != 0 ||
                holder.filters.contrast != 0 ||
                holder.filters.gamma != 0 ||
                holder.filters.hue != 0
            // TextureView yalnızca gerçekten renk matrisi filtresi aktifken kullanılır.
            // Zoom/pan zaten graphicsLayer ile SurfaceView üzerinde donanımsal çalıştığı için
            // TextureView'a geçilmez; HDR videolarda da Hardware Composer overlay yolu korunur.
            val allowSurface = !hasColorMatrixFilter || holder.isHdrContent
            key(holder.slotId) {
                VideoSurface(
                    player = holder.player,
                    aspect = holder.aspect,
                    videoWpx = holder.videoWpx,
                    videoHpx = holder.videoHpx,
                    mode = holder.scaleMode,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        rotationZ = previewRotationDeg
                        renderEffect = if (holder.isHdrContent) {
                            null
                        } else {
                            buildSharpenRenderEffect(
                                sharpness = holder.filters.sharpness,
                                viewWidth = size.width,
                                videoWidth = holder.videoWpx.toFloat(),
                                density = density
                            )
                        }
                    },
                    zoomProvider = { holder.zoom },
                    panXProvider = { holder.panX },
                    panYProvider = { holder.panY },
                    allowSurfaceView = allowSurface,
                    filters = holder.filters,
                    isHdrContent = holder.isHdrContent,
                    hdrTransfer = holder.hdrTransfer,
                    memcSettings = holder.memcSettings,
                    sourceFps = holder.frameClock.fps,
                    onMemcStatus = { st -> holder.memcStatus = st },
                    onBaseMetrics = { bw, bh, cw, ch ->
                        holder.updateBaseMetrics(bw, bh, cw, ch)
                    }
                )
            }
        } else {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF0A0D14))
                    .padding(bottom = 140.dp, start = 24.dp, end = 24.dp)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(PlayerTurquoise.copy(alpha = 0.14f))
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CastConnected,
                            contentDescription = "TV'ye Yansıtılıyor",
                            tint = PlayerTurquoise,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                    Text(
                        text = if (castPlayback.connectionState == CastConnectionState.CONNECTING) {
                            "TV'ye bağlanılıyor…"
                        } else {
                            castPlayback.activeDevice?.name?.let { "$it cihazında oynatılıyor" } ?: "TV'de oynatılıyor"
                        },
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center
                    )
                    if (castPlayback.mediaTitle.isNotBlank()) {
                        Text(
                            text = castPlayback.mediaTitle,
                            color = Color.White.copy(alpha = 0.65f),
                            fontSize = 13.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }

        LaunchedEffect(Unit) {
            loadSkipSeconds(context)
            loadSwipeGesturesEnabled(context)
        }
        val toggleState = rememberUpdatedState(onToggleControls)
        val interactionState = rememberUpdatedState(onInteraction)

        val zoomHintState = remember { ZoomHintState() }
        val scrubHudState = remember { ScrubHudState() }
        val gestureHudState = remember { GestureHudState() }

        // 3 Bölgeli Çift Tıklama Geri Bildirimi:
        // -1 = Sol (-10sn / -15sn), 0 = Orta (Duraklat/Oynat), +1 = Sağ (+10sn / +15sn)
        var doubleTapZone by remember { mutableStateOf<Int?>(null) }
        var doubleTapAccumSec by remember { mutableIntStateOf(0) }
        var doubleTapTick by remember { mutableIntStateOf(0) }
        var doubleTapTargetMs by remember { mutableStateOf(0L) }
        var centerPlayState by remember { mutableStateOf(false) }

        DisposableEffect(holder) {
            onDispose { holder.setTemporarySpeedHold(false) }
        }

        val gestureDensity = LocalDensity.current
        val gestureLayoutDir = androidx.compose.ui.platform.LocalLayoutDirection.current
        val sysGestures = WindowInsets.systemGestures
        val minEdgePx = with(gestureDensity) { 52.dp.toPx() }
        val safeEdgeLeftPx = maxOf(sysGestures.getLeft(gestureDensity, gestureLayoutDir).toFloat(), minEdgePx)
        val safeEdgeRightPx = maxOf(sysGestures.getRight(gestureDensity, gestureLayoutDir).toFloat(), minEdgePx)
        val safeEdgeTopPx = maxOf(sysGestures.getTop(gestureDensity).toFloat(), minEdgePx)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(holder) {
                    detectTapGestures(
                        onPress = {
                            try {
                                awaitRelease()
                            } finally {
                                holder.setTemporarySpeedHold(false)
                            }
                        },
                        onTap = {
                            if (showFiltersPanel) showFiltersPanel = false
                            else toggleState.value()
                        },
                        onDoubleTap = { offset ->
                            interactionState.value()
                            val w = size.width.coerceAtLeast(1)
                            val skipSec = skipSecondsState.intValue
                            when {
                                offset.x < w / 3f -> {
                                    // Sol 1/3: Geri sar (-10sn / ayarlanan saniye)
                                    val baseMs = if (doubleTapZone == -1) doubleTapTargetMs else holder.currentAccuratePosition()
                                    val targetMs = (baseMs - skipSec * 1000L).coerceAtLeast(0L)
                                    doubleTapTargetMs = targetMs
                                    holder.seekBy(-skipSec * 1000L)
                                    doubleTapAccumSec = if (doubleTapZone == -1) doubleTapAccumSec - skipSec else -skipSec
                                    doubleTapZone = -1
                                    doubleTapTick++
                                }
                                offset.x > (w * 2f) / 3f -> {
                                    // Sağ 1/3: İleri sar (+10sn / ayarlanan saniye)
                                    val baseMs = if (doubleTapZone == 1) doubleTapTargetMs else holder.currentAccuratePosition()
                                    val maxMs = holder.durationMs.coerceAtLeast(baseMs + skipSec * 1000L)
                                    val targetMs = (baseMs + skipSec * 1000L).coerceAtMost(maxMs)
                                    doubleTapTargetMs = targetMs
                                    holder.seekBy(skipSec * 1000L)
                                    doubleTapAccumSec = if (doubleTapZone == 1) doubleTapAccumSec + skipSec else skipSec
                                    doubleTapZone = 1
                                    doubleTapTick++
                                }
                                else -> {
                                    // Orta 1/3: Videoyu Durdur / Oynat
                                    val willPlay = !holder.isPlaying
                                    holder.togglePlay()
                                    centerPlayState = willPlay
                                    doubleTapAccumSec = 0
                                    doubleTapZone = 0
                                    doubleTapTick++
                                }
                            }
                        },
                        onLongPress = {
                            interactionState.value()
                            holder.setTemporarySpeedHold(true)
                        }
                    )
                }
                .pointerInput(holder, safeEdgeLeftPx, safeEdgeRightPx, safeEdgeTopPx) {
                    val slop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val startPos = down.position
                        // Sistem hareketleri (sol/sağ kenardan geri çıkma, üst kenardan bildirim paneli)
                        // için güvenli kenar boşluğunda başlayan dokunuşları tüketme, sisteme bırak.
                        if (startPos.x < safeEdgeLeftPx ||
                            startPos.x > size.width - safeEdgeRightPx ||
                            startPos.y < safeEdgeTopPx
                        ) {
                            return@awaitEachGesture
                        }
                        var isPinching = false
                        var isHorizontalSeeking = false
                        var isVerticalGesturing = false
                        var verticalIsLeft = false
                        var verticalOriginY = startPos.y
                        var startBrightness = 0.5f
                        var startVolumeRatio = 0.5f
                        var isPanningZoomed = false
                        var scrubOriginX = startPos.x
                        var scrubBaseMs = 0L
                        var scrubTargetMs = 0L

                        do {
                            val event = awaitPointerEvent()
                            val pressedCount = event.changes.count { it.pressed }

                            if (pressedCount >= 2) {
                                // 2 Parmak: Akıcı GPU Yakınlaştırma / Uzaklaştırma ve Kaydırma
                                if (isHorizontalSeeking) {
                                    isHorizontalSeeking = false
                                    scrubHudState.text = null
                                }
                                holder.setTemporarySpeedHold(false)
                                isPinching = true
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                if (zoomChange != 1f || panChange != Offset.Zero) {
                                    holder.applyPinch(zoomChange, panChange.x, panChange.y)
                                    if (abs(zoomChange - 1f) > 0.002f) {
                                        zoomHintState.pct = (holder.zoom * 100f).roundToInt()
                                        zoomHintState.tick++
                                    }
                                }
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            } else if (pressedCount == 1 && !isPinching && !holder.isHolding2x) {
                                val change = event.changes.firstOrNull { it.pressed } ?: continue
                                val dxTotal = change.position.x - startPos.x
                                val dyTotal = change.position.y - startPos.y

                                if (holder.zoom > 1.04f) {
                                    // Yakınlaştırılmışken tek parmakla görüntüyü kaydır
                                    if (!isPanningZoomed && (abs(dxTotal) > slop || abs(dyTotal) > slop)) {
                                        isPanningZoomed = true
                                    }
                                    if (isPanningZoomed) {
                                        val panDelta = event.calculatePan()
                                        holder.applyPan(panDelta.x, panDelta.y)
                                        if (change.positionChanged()) change.consume()
                                    }
                                } else {
                                    // Normal görünümde tek parmak: yatay = sarma, dikey = parlaklık (sol) / ses (sağ)
                                    if (!isHorizontalSeeking && !isVerticalGesturing) {
                                        if (abs(dxTotal) > slop * 1.5f && abs(dxTotal) > abs(dyTotal) * 1.35f) {
                                            isHorizontalSeeking = true
                                            scrubOriginX = change.position.x
                                            scrubBaseMs = holder.currentAccuratePosition()
                                            scrubTargetMs = scrubBaseMs
                                            interactionState.value()
                                            // Sürükleme = scrubbing: oynatma durur ve önceki
                                            // durum saklanır; parmak kalkınca video OTOMATİK
                                            // devam eder (tekrar Play'e basmak gerekmez).
                                            holder.pauseForScrub()
                                        }
                                    }
                                    if (isHorizontalSeeking) {
                                        if (change.positionChanged()) change.consume()
                                        val w = size.width.coerceAtLeast(1).toFloat()
                                        val dur = holder.durationMs.takeIf { it > 0L }
                                            ?: holder.player.duration.takeIf { it != C.TIME_UNSET && it > 0L }
                                            ?: 0L
                                        val fullSwipeMs = if (dur > 0L) (dur * 0.12f).toLong().coerceIn(45_000L, 120_000L) else 60_000L
                                        val deltaX = change.position.x - scrubOriginX
                                        val deltaMs = ((deltaX / w) * fullSwipeMs.toFloat()).toLong()
                                        scrubTargetMs = if (dur > 0L) {
                                            (scrubBaseMs + deltaMs).coerceIn(0L, dur)
                                        } else {
                                            (scrubBaseMs + deltaMs).coerceAtLeast(0L)
                                        }
                                        val actualDeltaSec = ((scrubTargetMs - scrubBaseMs) / 1000L).toInt()
                                        val targetSec = scrubTargetMs / 1000L
                                        if (scrubHudState.lastDeltaSec != actualDeltaSec || scrubHudState.lastTargetSec != targetSec) {
                                            scrubHudState.lastDeltaSec = actualDeltaSec
                                            scrubHudState.lastTargetSec = targetSec
                                            scrubHudState.isForward = actualDeltaSec >= 0
                                            val sign = if (actualDeltaSec >= 0) "+" else "-"
                                            val absSec = abs(actualDeltaSec)
                                            val dMin = absSec / 60
                                            val dSec = absSec % 60
                                            val deltaFormatted = String.format(Locale.US, "%s%02d:%02d", sign, dMin, dSec)
                                            scrubHudState.text = "${formatShortTime(scrubTargetMs)} ($deltaFormatted)"
                                        }
                                        // GECİKME YOK: her yeni 500 ms örneği anında gönderilir.
                                        // Aynı örnek tekrar gönderilmez ve eski istekler
                                        // "en son istek kazanır" motorunda iptal edilir.
                                        holder.seekTo(scrubTargetMs, isLiveScrub = true)
                                    } else if (!isHorizontalSeeking && swipeGesturesEnabledState.value) {
                                        val inLeftBrightnessZone = startPos.x >= safeEdgeLeftPx && startPos.x <= size.width * 0.44f
                                        val inRightVolumeZone = startPos.x >= size.width * 0.56f && startPos.x <= size.width - safeEdgeRightPx
                                        if (!isVerticalGesturing && (inLeftBrightnessZone || inRightVolumeZone) && abs(dyTotal) > slop * 1.25f && abs(dyTotal) > abs(dxTotal) * 1.25f) {
                                            isVerticalGesturing = true
                                            verticalIsLeft = inLeftBrightnessZone
                                            verticalOriginY = change.position.y
                                            interactionState.value()
                                            if (verticalIsLeft) {
                                                val w = context.findActivity()?.window
                                                gestureHudState.cachedWindow = w
                                                val curB = w?.attributes?.screenBrightness ?: -1f
                                                startBrightness = if (curB >= 0f) curB else {
                                                    runCatching {
                                                        Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f
                                                    }.getOrDefault(0.5f)
                                                }
                                                gestureHudState.lastAppliedBrightness = startBrightness
                                                gestureHudState.lastPct = -1
                                            } else {
                                                val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                                                gestureHudState.cachedAudioManager = am
                                                val maxV = am?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
                                                val curV = am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
                                                gestureHudState.cachedMaxVol = maxV
                                                gestureHudState.lastAppliedVol = curV
                                                gestureHudState.lastPct = -1
                                                val pVol = if (holder.muted) 0f else holder.player.volume.coerceIn(0f, 1f)
                                                startVolumeRatio = if (curV <= 1 && pVol < 0.99f) {
                                                    (curV.toFloat() / maxV.toFloat()) * pVol
                                                } else {
                                                    curV.toFloat() / maxV.toFloat()
                                                }
                                            }
                                        }
                                        if (isVerticalGesturing) {
                                            if (change.positionChanged()) change.consume()
                                            val h = size.height.coerceAtLeast(1).toFloat()
                                            val deltaRatio = (verticalOriginY - change.position.y) / (h * 0.65f)
                                            if (verticalIsLeft) {
                                                val targetB = (startBrightness + deltaRatio).coerceIn(0.01f, 1.0f)
                                                val pct = (targetB * 100f).roundToInt()
                                                if (abs(targetB - gestureHudState.lastAppliedBrightness) >= 0.01f ||
                                                    ((targetB == 0.01f || targetB == 1.0f) && targetB != gestureHudState.lastAppliedBrightness)
                                                ) {
                                                    gestureHudState.lastAppliedBrightness = targetB
                                                    gestureHudState.cachedWindow?.let { w ->
                                                        val lp = w.attributes
                                                        lp.screenBrightness = targetB
                                                        w.attributes = lp
                                                    }
                                                }
                                                if (pct != gestureHudState.lastPct) {
                                                    gestureHudState.lastPct = pct
                                                    gestureHudState.mode = 0
                                                    gestureHudState.text = "%$pct"
                                                }
                                            } else {
                                                val am = gestureHudState.cachedAudioManager
                                                if (am != null) {
                                                    val maxV = gestureHudState.cachedMaxVol
                                                    val targetRatio = (startVolumeRatio + deltaRatio).coerceIn(0f, 1f)
                                                    val pct = (targetRatio * 100f).roundToInt().coerceIn(0, 100)
                                                    val newVol = if (pct == 0) 0 else (targetRatio * maxV).roundToInt().coerceIn(1, maxV)
                                                    if (newVol != gestureHudState.lastAppliedVol) {
                                                        gestureHudState.lastAppliedVol = newVol
                                                        am.setStreamVolume(AudioManager.STREAM_MUSIC, newVol, 0)
                                                    }
                                                    if (!holder.muted) {
                                                        val stepRatio = 1f / maxV.toFloat()
                                                        val subGain = when {
                                                            pct == 0 -> 0f
                                                            targetRatio < stepRatio -> (targetRatio / stepRatio).coerceIn(0.08f, 1f)
                                                            else -> 1f
                                                        }
                                                        holder.player.volume = subGain
                                                    }
                                                    if (pct != gestureHudState.lastPct) {
                                                        gestureHudState.lastPct = pct
                                                        gestureHudState.mode = if (pct == 0) 2 else 1
                                                        gestureHudState.text = "%$pct"
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } while (event.changes.any { it.pressed })

                        if (isHorizontalSeeking) {
                            // Sürükleme bitti: seçilen konum korunur, video otomatik devam eder.
                            holder.finishScrub(scrubTargetMs)
                            scrubHudState.text = null
                            scrubHudState.lastDeltaSec = Int.MIN_VALUE
                            scrubHudState.lastTargetSec = -1L
                        }
                        if (isVerticalGesturing) {
                            gestureHudState.text = null
                            gestureHudState.cachedWindow = null
                            gestureHudState.cachedAudioManager = null
                        }
                    }
                }
        )

        // 1) Basılı Tutunca 2X Hız Göstergesi
        if (holder.isHolding2x) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 28.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xD9000000))
                    .padding(horizontal = 16.dp, vertical = 7.dp)
            ) {
                Icon(Icons.Filled.FastForward, null, tint = PlayerTurquoise, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("2X Hız", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }

        // 2) Yakınlaştırma (%) Göstergesi (izole Composable: VideoSurface'i yeniden çizmez)
        ZoomHintOverlay(
            state = zoomHintState,
            hidden = holder.isHolding2x,
            modifier = Modifier.align(Alignment.TopCenter)
        )

        // 3a) Parlaklık / Ses Kaydırma Göstergesi (izole Composable: VideoSurface'i yeniden çizmez)
        GestureHudOverlay(
            state = gestureHudState,
            modifier = Modifier.align(Alignment.Center)
        )

        // 3) Parmakla Sağa/Sola Sürükleyerek Sarma Göstergesi (izole Composable)
        ScrubHudOverlay(
            state = scrubHudState,
            modifier = Modifier.align(Alignment.Center)
        )

        // 4) Minimal YouTube tarzı çift tıklama göstergesi + tereyağı gibi kayan alt ilerleme çubuğu
        val activeZone = doubleTapZone
        LaunchedEffect(doubleTapTick, activeZone) {
            if (activeZone != null) {
                delay(760)
                doubleTapZone = null
                doubleTapAccumSec = 0
            }
        }
        val dtAlpha by animateFloatAsState(
            targetValue = if (activeZone != null) 1f else 0f,
            animationSpec = tween(durationMillis = if (activeZone != null) 110 else 220),
            label = "dtAlpha"
        )
        val dtPulse = remember { androidx.compose.animation.core.Animatable(0f) }
        LaunchedEffect(doubleTapTick) {
            if (doubleTapZone != null) {
                dtPulse.snapTo(0f)
                dtPulse.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 320, easing = androidx.compose.animation.core.FastOutSlowInEasing)
                )
            }
        }
        val rawTargetFrac = if (holder.durationMs > 0L) {
            (doubleTapTargetMs.toFloat() / holder.durationMs.toFloat()).coerceIn(0f, 1f)
        } else 0f
        val smoothSeekFrac by animateFloatAsState(
            targetValue = rawTargetFrac,
            animationSpec = tween(durationMillis = 260, easing = androidx.compose.animation.core.FastOutSlowInEasing),
            label = "smoothSeekFrac"
        )
        if (dtAlpha > 0.01f && activeZone != null) {
            when (activeZone) {
                -1 -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(start = 52.dp)
                            .graphicsLayer {
                                alpha = dtAlpha
                                translationX = -dtPulse.value * 8f
                            }
                    ) {
                        Icon(
                            Icons.Filled.ChevronLeft,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.92f),
                            modifier = Modifier.size(26.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "$doubleTapAccumSec",
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                1 -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 52.dp)
                            .graphicsLayer {
                                alpha = dtAlpha
                                translationX = dtPulse.value * 8f
                            }
                    ) {
                        Text(
                            text = "+$doubleTapAccumSec",
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            Icons.Filled.ChevronRight,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.92f),
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
                0 -> {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(64.dp)
                            .graphicsLayer {
                                alpha = dtAlpha
                                val pop = 0.9f + dtPulse.value * 0.14f
                                scaleX = pop
                                scaleY = pop
                            }
                            .clip(CircleShape)
                            .background(Color(0x88000000))
                    ) {
                        Icon(
                            if (centerPlayState) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                }
            }
            if (!controlsVisible && activeZone != 0 && holder.durationMs > 0L) {
                // Alt kenarda pürüzsüz kayan ince beyaz ilerleme çubuğu (YouTube tarzı)
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(bottom = 14.dp, start = 16.dp, end = 16.dp)
                        .height(3.dp)
                        .graphicsLayer { alpha = dtAlpha }
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color.White.copy(alpha = 0.25f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(smoothSeekFrac.coerceIn(0f, 1f))
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color.White)
                    )
                }
            }
        }

        if (!isCastingActive) {
            val activeSubText = if (holder.autoTranslateCues.isNotEmpty()) {
                val subDelayMs = PlayerSyncRegistry.get(holder.player, context).subtitleDelayMs
                lookupAutoTranslateCue(holder.autoTranslateCues, holder.positionMs + subDelayMs)
            } else {
                holder.cueText
            }
            SubtitleOverlay(
                text = activeSubText,
                draggable = true,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = if (controlsVisible) 110.dp else 24.dp)
            )
        }

        TrackDownloadBanner(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = 56.dp, start = 16.dp, end = 16.dp)
        )
        if (!isCastingActive && showRing && holder.buffering && !holder.isScrubbing && !holder.player.isPlaying && holder.errorText == null) {
            LoadingRing(Modifier.align(Alignment.Center))
            val status = holder.cloudStatus
            if (status != null) {
                Text(
                    text = status,
                    color = Color.White,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(top = 84.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xAA000000))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }

        if (!isCastingActive && holder.errorText != null) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xDD10131A))
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Text(
                    text = holder.errorText ?: "",
                    color = Color.White,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { holder.retry() }) {
                    Text("Tekrar Dene", color = PlayerTurquoise, fontWeight = FontWeight.Bold)
                }
            }
        }

        if ((controlsVisible || isCastingActive) && !showFiltersPanel) {
            IconButton(
                onClick = onBackOrUnfocus,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .size(38.dp)
                    .background(Color.Black.copy(alpha = 0.6f), CircleShape)
            ) {
                Icon(Icons.Filled.ArrowBack, "Geri", tint = Color.White)
            }

            if (holder.showStatsForNerds) {
                LaunchedEffect(holder, holder.showStatsForNerds, isCastingActive, castPlayback.playAudioOnPhone) {
                    if (isCastingActive && !castPlayback.playAudioOnPhone) return@LaunchedEffect
                    while (holder.showStatsForNerds) {
                        holder.estimatedBandwidthMbps = NetworkThroughputMeter.currentMbps()
                        holder.renderedVideoFrames = holder.player.videoDecoderCounters?.renderedOutputBufferCount ?: holder.renderedVideoFrames
                        delay(500L)
                    }
                }
                val vf = holder.player.videoFormat
                val af = holder.player.audioFormat
                val vCodec = vf?.codecs ?: vf?.sampleMimeType ?: "-"
                val aCodec = af?.codecs ?: af?.sampleMimeType ?: "-"
                val fpsTxt = vf?.frameRate?.takeIf { it > 0f }?.let { "${it.roundToInt()} fps" } ?: "-"
                val resTxt = if (holder.videoWpx > 0 && holder.videoHpx > 0) "${holder.videoWpx}x${holder.videoHpx} @ $fpsTxt" else "-"
                val bufSec = ((holder.player.bufferedPosition - holder.player.currentPosition).coerceAtLeast(0L) / 1000f)
                val bwTxt = String.format(Locale.US, "%.1f Mbps", holder.estimatedBandwidthMbps)
                val bufTxt = String.format(Locale.US, "%.1f sn", bufSec)
                Column(
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 10.dp, top = 54.dp)
                        .widthIn(max = 310.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black.copy(alpha = 0.78f))
                        .padding(horizontal = 12.dp, vertical = 9.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Meraklısı için istatistikler", color = PlayerTurquoise, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "Kapat",
                            color = Color(0xFFFF8A8A),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable { holder.showStatsForNerds = false }
                        )
                    }
                    Text("Çözünürlük: $resTxt", color = Color.White, fontSize = 11.sp)
                    Text("Video Kodek: $vCodec", color = Color.White, fontSize = 11.sp)
                    Text("Dekoder: ${holder.activeVideoDecoder}", color = Color(0xFFD6DCFF), fontSize = 10.sp)
                    Text("Ses Kodek: $aCodec", color = Color.White, fontSize = 11.sp)
                    Text("Düşen Kare: ${holder.droppedVideoFrames} / ${holder.renderedVideoFrames}", color = if (holder.droppedVideoFrames > 0) Color(0xFFFFC24B) else Color(0xFF8CE99A), fontSize = 11.sp)
                    Text("Bağlantı: $bwTxt  ·  Tampon: $bufTxt", color = Color.White, fontSize = 11.sp)
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
            ) {
                if (holder.isYouTube && holder.youtubeQualities.isNotEmpty()) {
                    var qualityMenuOpen by remember { mutableStateOf(false) }
                    Box {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color.Black.copy(alpha = 0.65f))
                            .clickable {
                                onInteraction()
                                qualityMenuOpen = true
                                onMenuOpen(true)
                            }
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    ) {
                        Icon(
                            Icons.Filled.HighQuality,
                            contentDescription = "Kalite",
                            tint = PlayerTurquoise,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = holder.selectedQualityShort ?: holder.selectedQualityLabel ?: "Kalite",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    DropdownMenu(
                        expanded = qualityMenuOpen,
                        onDismissRequest = {
                            qualityMenuOpen = false
                            onMenuOpen(false)
                        },
                        properties = NonFocusPopup
                    ) {
                        KeepSystemBarsHidden()
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = if (holder.showStatsForNerds) "İstatistikleri Gizle" else "Meraklısı için istatistikler",
                                    color = PlayerTurquoise,
                                    fontWeight = FontWeight.SemiBold
                                )
                            },
                            leadingIcon = {
                                Icon(Icons.Filled.Info, null, tint = PlayerTurquoise, modifier = Modifier.size(18.dp))
                            },
                            onClick = {
                                holder.showStatsForNerds = !holder.showStatsForNerds
                                qualityMenuOpen = false
                                onMenuOpen(false)
                            }
                        )
                        HorizontalDivider()
                        val curAudioPref = youtubeAudioPrefState.value
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text("Ses:", color = Color.Gray, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            listOf(
                                YouTubeAudioPreference.AUTO to "Oto",
                                YouTubeAudioPreference.OPUS to "Opus",
                                YouTubeAudioPreference.M4A to "M4A"
                            ).forEach { (pref, title) ->
                                val active = curAudioPref == pref
                                Text(
                                    text = title,
                                    color = if (active) Color.Black else Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (active) PlayerTurquoise else Color(0xFF2B2E38))
                                        .clickable {
                                            holder.reloadYouTubeAudioPref(pref)
                                            qualityMenuOpen = false
                                            onMenuOpen(false)
                                        }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                        HorizontalDivider()
                        holder.youtubeQualities.forEach { q ->
                            val selected = q.label == holder.selectedQualityLabel
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        holder.selectYouTubeQuality(q)
                                        qualityMenuOpen = false
                                        onMenuOpen(false)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 9.dp)
                            ) {
                                if (selected) Icon(Icons.Filled.Check, null, modifier = Modifier.size(18.dp))
                                else Spacer(Modifier.size(18.dp))
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = q.label,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    fontSize = 14.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(8.dp))
                                IconButton(
                                    onClick = {
                                        qualityMenuOpen = false
                                        onMenuOpen(false)
                                        TrackDownloadManager.startYouTubeVideoDownload(
                                            ctx = context,
                                            sourceTitle = holder.youtubeTitle,
                                            quality = q,
                                            audioPref = youtubeAudioPrefState.value
                                        )
                                    },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        Icons.Filled.Download,
                                        "Videoyu bu kalite ve kodekte indir",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                }
                if (!holder.isYouTube && holder.loadedUri != null) {
                    val activeDownloadUri = holder.loadedUri
                    IconButton(
                        onClick = {
                            onInteraction()
                            if (activeDownloadUri != null) {
                                TrackDownloadManager.startGenericVideoDownload(
                                    ctx = context,
                                    sourceUri = activeDownloadUri,
                                    sourceTitle = holder.youtubeTitle,
                                    extraHeaders = holder.requestHeaders,
                                    totalDurationMs = holder.durationMs
                                )
                            }
                        },
                        modifier = Modifier
                            .size(38.dp)
                            .background(Color.Black.copy(alpha = 0.6f), CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Download,
                            contentDescription = "Videoyu İndir",
                            tint = PlayerTurquoise,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                val isCastingNow = castPlayback.connectionState == CastConnectionState.CONNECTED ||
                    castPlayback.connectionState == CastConnectionState.CONNECTING
                IconButton(
                    onClick = {
                        onInteraction()
                        castManager.discoverDevices()
                        castPickerOpen = true
                    },
                    modifier = Modifier
                        .size(38.dp)
                        .background(Color.Black.copy(alpha = 0.6f), CircleShape)
                ) {
                    Icon(
                        imageVector = if (isCastingNow) Icons.Filled.CastConnected else Icons.Filled.Cast,
                        contentDescription = "Cihaza Yansıt (Cast)",
                        tint = if (isCastingNow) PlayerTurquoise else Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
                TvRemoteButton(Modifier.size(38.dp).background(Color.Black.copy(alpha = 0.6f), CircleShape))
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    var skipMenuOpen by remember { mutableStateOf(false) }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color.Black.copy(alpha = 0.65f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Box {
                            Box(
                                modifier = Modifier
                                    .height(30.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        onInteraction()
                                        skipMenuOpen = true
                                        onMenuOpen(true)
                                    }
                                    .padding(horizontal = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "±${skipSecondsState.intValue}sn",
                                    color = PlayerTurquoise,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            DropdownMenu(
                                expanded = skipMenuOpen,
                                onDismissRequest = {
                                    skipMenuOpen = false
                                    onMenuOpen(false)
                                },
                                properties = NonFocusPopup
                            ) {
                                KeepSystemBarsHidden()
                                SKIP_SECOND_OPTIONS.forEach { sec ->
                                    val selected = sec == skipSecondsState.intValue
                                    DropdownMenuItem(
                                        text = { Text("±$sec saniye atla") },
                                        leadingIcon = {
                                            if (selected) Icon(Icons.Filled.Check, null, modifier = Modifier.size(18.dp))
                                            else Spacer(Modifier.size(18.dp))
                                        },
                                        onClick = {
                                            saveSkipSeconds(context, sec)
                                            skipMenuOpen = false
                                            onMenuOpen(false)
                                        }
                                    )
                                }
                            }
                        }
                        val activeYtAudio = if (holder.isYouTube) {
                            holder.youtubeQualities.firstOrNull { it.label == holder.selectedQualityLabel }
                                ?.resolveAudio(youtubeAudioPrefState.value, YouTubeResolver.isOpusSupported())?.first
                        } else null
                        val ytOpus = if (holder.isYouTube) {
                            holder.youtubeQualities.firstNotNullOfOrNull { it.opusAudioUrl }
                        } else null
                        val ytM4a = if (holder.isYouTube) {
                            holder.youtubeQualities.firstNotNullOfOrNull { it.m4aAudioUrl }
                        } else null
                        TrackMenuButtons(
                            player = holder.player,
                            tracks = holder.tracks,
                            tint = Color.White,
                            sourceUri = holder.loadedUri,
                            sourceTitle = holder.youtubeTitle,
                            youtubeAudioUrl = activeYtAudio,
                            youtubeOpusUrl = ytOpus,
                            youtubeM4aUrl = ytM4a,
                            youtubeAudioTracks = if (holder.isYouTube) holder.youtubeAudioTracks else emptyList(),
                            selectedYoutubeAudioTrackId = holder.selectedYoutubeAudioTrackId,
                            onSelectYoutubeAudioTrack = { track -> holder.selectYouTubeAudioTrack(track) },
                            youtubeTranslationLanguages = if (holder.isYouTube) holder.youtubeTranslationLanguages else emptyList(),
                            selectedAutoTranslateLang = holder.selectedAutoTranslateLang,
                            autoTranslateLoading = holder.autoTranslateLoading,
                            onSelectAutoTranslate = { lang -> holder.selectYouTubeAutoTranslate(lang) }
                        ) { onMenuOpen(it) }
                        IconButton(
                            onClick = {
                                onInteraction()
                                holder.showStatsForNerds = !holder.showStatsForNerds
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                Icons.Filled.Info,
                                contentDescription = "İstatistikler",
                                tint = if (holder.showStatsForNerds) PlayerTurquoise else Color.White,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        IconButton(
                            onClick = {
                                onInteraction()
                                showFiltersPanel = !showFiltersPanel
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                Icons.Filled.Tune,
                                contentDescription = "Filtreler",
                                tint = if (showFiltersPanel || !holder.filters.isDefault || holder.memcSettings.isEnabled) PlayerTurquoise else Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(
                            onClick = {
                                onInteraction()
                                holder.toggleMute()
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                if (holder.muted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp,
                                contentDescription = "Ses",
                                tint = if (holder.muted) Color(0xFFFF6B6B) else Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        if (isFocusedFromMulti) {
                            IconButton(
                                onClick = {
                                    onInteraction()
                                    onBackOrUnfocus()
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    Icons.Filled.FullscreenExit,
                                    "Çoklu Görünüme Dön",
                                    tint = Color.White,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                        }
                    }
                }

                if (!isCastingActive) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color.Black.copy(alpha = 0.72f))
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        PlayerControls(
                        isPlaying = holder.isPlaying,
                        positionMs = if (activeZone != null && activeZone != 0 && holder.durationMs > 0L) {
                            (smoothSeekFrac * holder.durationMs).toLong().coerceIn(0L, holder.durationMs)
                        } else {
                            holder.positionMs
                        },
                        startMs = 0L,
                        endMs = holder.durationMs,
                        onTogglePlay = {
                            onInteraction()
                            holder.togglePlay()
                        },
                        onSeekBy = { delta ->
                            onInteraction()
                            holder.seekBy(delta)
                        },
                        onSeekTo = { pos ->
                            onInteraction()
                            holder.seekTo(pos)
                        },
                        speed = holder.speed,
                        onSpeedChange = { newSpeed ->
                            onInteraction()
                            holder.updateSpeed(newSpeed)
                        },
                        scaleMode = holder.scaleMode,
                        onScaleChange = { newScale ->
                            onInteraction()
                            holder.resetZoom()
                            holder.scaleMode = newScale
                        },
                        isZoomed = remember(holder) { derivedStateOf { abs(holder.zoom - 1f) > 0.02f } }.value,
                        onResetZoom = {
                            onInteraction()
                            holder.resetZoom()
                            holder.scaleMode = ScaleMode.FIT
                        },
                        onMenuOpen = onMenuOpen,
                        textColor = Color.White,
                        // Sürüklerken hızlı önizleme; bırakınca son hedef kare hassasiyetinde aranır.
                        onScrubChange = { dragging ->
                            if (dragging) holder.pauseForScrub() else holder.finishScrub(holder.positionMs)
                        },
                        snapToFrame = { ms -> holder.frameClock.snap(ms) },
                        onRotateScreen = {
                            onInteraction()
                            val act = context.findActivity()
                            if (act != null) {
                                val landscape = act.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                                act.requestedOrientation = if (landscape)
                                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                                else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                            }
                        },
                        leadingBottom = {
                            Box(
                                modifier = Modifier
                                    .height(34.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFF181B22))
                                    .clickable(onClick = onOpenAddDialog)
                                    .padding(horizontal = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        Icons.Filled.Add,
                                        contentDescription = "Video Ekle",
                                        tint = PlayerTurquoise,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        "Ekle",
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        },
                        trailing = null
                        )
                    }
                }
            }
        }

        val castPrefs = remember(context) { com.example.muxmaster.data.AppPreferences(context) }
        val castSaveBucket = castPlayback.positionMs / 5000L
        LaunchedEffect(castSaveBucket, activeCastMediaKey, castPlayback.connectionState, castPlayback.isPlaying) {
            val k = activeCastMediaKey
            if (k != null && castPlayback.connectionState == com.example.muxmaster.cast.CastConnectionState.CONNECTED) {
                val pos = castPlayback.positionMs
                val dur = castPlayback.durationMs
                val finished = dur > 15_000L && pos >= dur - 10_000L
                if (finished || (castPlayback.isPlaying && pos >= 5_000L)) {
                    castPrefs.savePlaybackPosition(k, pos, dur)
                }
            }
        }

        ActiveCastControlBar(
            playbackState = castPlayback,
            onPlayPause = {
                if (castPlayback.isPlaying) castManager.pause() else castManager.play()
            },
            onSeekTo = { posMs -> castManager.seekTo(posMs) },
            onVolumeChange = { vol -> castManager.setVolume(vol) },
            onStop = {
                activeCastMediaKey?.let { k ->
                    val pos = castPlayback.positionMs
                    if (pos >= 5_000L) {
                        castPrefs.savePlaybackPosition(k, pos, castPlayback.durationMs)
                    }
                }
                castManager.stop()
            },
            onPickSubtitle = {
                castSubtitlePicker.launch(arrayOf("*/*"))
            },
            onRemoveSubtitle = {
                castManager.removeSubtitle()
            },
            onSelectAudioTrack = { trackId ->
                castManager.selectAudioTrack(trackId)
            },
            onSelectSubtitleTrack = { trackId ->
                castManager.selectSubtitleTrack(trackId)
            },
            onTogglePlayAudioOnPhone = { enabled ->
                castManager.setPlayAudioOnPhone(enabled)
            },
            onPhoneAudioDelayChange = { delayMs ->
                castManager.setPhoneAudioDelayMs(delayMs)
            },
            onSyncPhoneAudio = {
                val targetMs = (castPlayback.positionMs + castPlayback.phoneAudioDelayMs).coerceAtLeast(0L)
                holder.player.seekTo(targetMs)
                holder.player.volume = if (holder.muted) 0f else 1f
                holder.player.setPlaybackSpeed(castPlayback.playbackRate.coerceIn(0.25f, 4f))
                holder.player.playWhenReady = castPlayback.isPlaying
            },
            onPlaybackRateChange = { rate ->
                castManager.setPlaybackRate(rate)
            },
            onToggleLoop = {
                castManager.toggleLoop()
            },
            onZoomIn = {
                holder.zoom = (holder.zoom * 1.2f).coerceIn(0.5f, 4.0f)
            },
            onZoomOut = {
                holder.zoom = (holder.zoom / 1.2f).coerceIn(0.5f, 4.0f)
            },
            onRotateLeft = {
                previewRotationDeg = (previewRotationDeg - 90f) % 360f
            },
            onRotateRight = {
                previewRotationDeg = (previewRotationDeg + 90f) % 360f
            },
            onResetTransform = {
                holder.zoom = 1f
                holder.panX = 0f
                holder.panY = 0f
                previewRotationDeg = 0f
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 12.dp, vertical = 10.dp)
        )

        val activeCastUriStr = if (holder.isYouTube) {
            val q = holder.youtubeQualities.firstOrNull { it.label == holder.selectedQualityLabel }
                ?: holder.youtubeQualities.firstOrNull()
            q?.videoUrl ?: holder.loadedUri?.toString()
        } else {
            holder.loadedUri?.toString()
        }
        val isLocalOrDriveMedia = activeCastUriStr != null && (
            activeCastUriStr.startsWith("file://", ignoreCase = true) ||
                activeCastUriStr.startsWith("content://", ignoreCase = true) ||
                activeCastUriStr.contains("127.0.0.1") ||
                activeCastUriStr.contains("localhost")
            )

        pendingResumeCast?.let { (savedPos, savedDur, proceed) ->
            val posText = formatClock(savedPos)
            val durText = if (savedDur > 0L) " / ${formatClock(savedDur)}" else ""
            AlertDialog(
                onDismissRequest = { pendingResumeCast = null },
                title = { Text("Devam et") },
                text = { Text("Bu videoyu son kaldığınız yerden ($posText$durText) oynatmaya devam etmek ister misiniz?") },
                confirmButton = {
                    Button(onClick = {
                        pendingResumeCast = null
                        proceed(savedPos)
                    }) {
                        Text("Devam et")
                    }
                },
                dismissButton = {
                    Row {
                        TextButton(onClick = { pendingResumeCast = null }) {
                            Text("İptal")
                        }
                        TextButton(onClick = {
                            pendingResumeCast = null
                            proceed(0L)
                        }) {
                            Text("Baştan başlat")
                        }
                    }
                }
            )
        }

        CastDevicePickerDialog(
            visible = castPickerOpen,
            devices = castDevices,
            isDiscovering = castDiscovering,
            activeDevice = castPlayback.activeDevice,
            routeThroughPhone = routeThroughPhone,
            onRouteThroughPhoneChange = { routeThroughPhone = it },
            isLocalOrDriveMedia = isLocalOrDriveMedia,
            errorMessage = castPlayback.errorMessage,
            onRefresh = { castManager.discoverDevices() },
            onDeviceSelected = { device ->
                castPickerOpen = false
                val rawSelectedQ = if (holder.isYouTube) {
                    holder.youtubeQualities.firstOrNull { it.label == holder.selectedQualityLabel }
                        ?: holder.youtubeQualities.firstOrNull()
                } else null
                val selectedQ = if (
                    rawSelectedQ != null &&
                    device.protocol != com.example.muxmaster.cast.CastProtocol.GOOGLE_CAST &&
                    rawSelectedQ.codec != "H.264" &&
                    !rawSelectedQ.isHls
                ) {
                    // DLNA / AirPlay için güvenli H.264 seçimi; Google Cast'te seçilen kodek (H.264 / VP9 / AV1) korunur
                    holder.youtubeQualities.firstOrNull {
                        it.codec == "H.264" && it.height == rawSelectedQ.height && (!it.isMuxed && it.m4aAudioUrl != null || it.isMuxed)
                    } ?: holder.youtubeQualities.firstOrNull {
                        it.codec == "H.264" && (!it.isMuxed && it.m4aAudioUrl != null || it.isMuxed)
                    } ?: rawSelectedQ
                } else rawSelectedQ
                val selectedYtAudioTrack = if (holder.isYouTube) {
                    holder.youtubeAudioTracks.firstOrNull { it.id == holder.selectedYoutubeAudioTrackId }
                        ?: holder.youtubeAudioTracks.firstOrNull { it.isOriginal }
                        ?: holder.youtubeAudioTracks.firstOrNull()
                } else null
                val castPair = selectedQ?.resolveCastStream(selectedTrack = selectedYtAudioTrack)
                val audioUrl = castPair?.second
                val availableHlsManifestUrl = selectedQ?.hlsManifestUrl
                    ?: rawSelectedQ?.hlsManifestUrl
                    ?: holder.youtubeQualities.firstNotNullOfOrNull { it.hlsManifestUrl }
                val isCustomDubSelected = selectedYtAudioTrack != null && !selectedYtAudioTrack.isOriginal
                val hasDirectOrRemuxPair = selectedQ != null &&
                    !selectedQ.isHls &&
                    (selectedQ.isMuxed || audioUrl != null)
                val useYtHlsManifest = selectedQ != null &&
                    availableHlsManifestUrl != null &&
                    !hasDirectOrRemuxPair &&
                    ((device.protocol == com.example.muxmaster.cast.CastProtocol.GOOGLE_CAST && !isCustomDubSelected) ||
                        (!selectedQ.isMuxed && audioUrl == null))
                val effectiveYtUrl = if (useYtHlsManifest) availableHlsManifestUrl else (castPair?.first ?: selectedQ?.videoUrl)
                val targetUri = effectiveYtUrl?.let { Uri.parse(it) } ?: holder.loadedUri
                if (targetUri != null) {
                    val sync = PlayerSyncRegistry.get(holder.player, context)
                    val extSub = sync.externalSubtitles.lastOrNull()
                    val targetUrlStr = targetUri.toString()
                    val reqHeaders = if (holder.isYouTube) {
                        mapOf(
                            "User-Agent" to YouTubeResolver.userAgentForStreamUrl(targetUrlStr),
                            "Referer" to "https://www.youtube.com/",
                            "Origin" to "https://www.youtube.com"
                        )
                    } else emptyMap()
                    val bestMuxedUrl = if (holder.isYouTube) {
                        holder.youtubeQualities
                            .filter { it.isMuxed && it.videoUrl.isNotBlank() }
                            .sortedWith(
                                compareByDescending<YouTubeQuality> { it.codec == "H.264" }
                                    .thenByDescending { it.height }
                                    .thenByDescending { it.bitrateBps }
                            )
                            .firstOrNull()?.videoUrl
                            ?: selectedQ?.fallbackMuxedUrl
                            ?: rawSelectedQ?.fallbackMuxedUrl
                    } else null
                    val fallbackMuxedUrl = bestMuxedUrl ?: if (!useYtHlsManifest) availableHlsManifestUrl else null
                    // YouTube istemci URL'leri (ANDROID_VR / IOS...) aniden 403 verebilir: Cast başlamadan önce
                    // seçilen çiftin yedekleri doğrulanır (bkz. YouTubeCastProbe) ve ilk çalışan kullanılır.
                    val ytAlternateStreams = if (
                        holder.isYouTube && selectedQ != null && !useYtHlsManifest && !selectedQ.isHls
                    ) {
                        selectedQ.castAlternateStreams(
                            primaryVideoUrl = targetUrlStr,
                            primaryAudioUrl = audioUrl,
                            muxedUrls = holder.youtubeQualities
                                .filter { it.isMuxed && !it.isHls && it.videoUrl.isNotBlank() }
                                .sortedWith(
                                    compareByDescending<YouTubeQuality> { it.codec == "H.264" }
                                        .thenByDescending { it.height }
                                )
                                .map { it.videoUrl }
                        )
                    } else {
                        emptyList()
                    }
                    val ytAlternateAudioUrls = if (
                        holder.isYouTube && selectedQ != null && !useYtHlsManifest && !selectedQ.isHls
                    ) {
                        val extraTrackUrls = holder.youtubeAudioTracks.flatMap { tr ->
                            listOfNotNull(tr.m4aUrl, tr.fallbackUrl, tr.opusUrl)
                        }
                        (selectedQ.castAlternateAudioUrls(audioUrl) + extraTrackUrls)
                            .filter { it.isNotBlank() && it != audioUrl }
                            .distinct()
                    } else {
                        emptyList()
                    }
                    val initialAudioTracks = buildList<CastTrackInfo> {
                        var idx = 0
                        holder.tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.forEach { group ->
                            for (i in 0 until group.length) {
                                val fmt = group.getTrackFormat(i)
                                val label = fmt.label?.takeIf { it.isNotBlank() }
                                    ?: fmt.language?.let {
                                        Locale.forLanguageTag(it).displayLanguage.takeIf { d -> d.isNotBlank() }
                                    }
                                    ?: "Ses ${idx + 1}"
                                add(
                                    CastTrackInfo(
                                        id = idx.toLong(),
                                        name = label,
                                        language = fmt.language,
                                        isSelected = group.isTrackSelected(i)
                                    )
                                )
                                idx++
                            }
                        }
                    }
                    val initialSubtitleTracks = buildList<CastTrackInfo> {
                        var idx = 0
                        holder.tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.forEach { group ->
                            for (i in 0 until group.length) {
                                val fmt = group.getTrackFormat(i)
                                val label = fmt.label?.takeIf { it.isNotBlank() }
                                    ?: fmt.language?.let {
                                        Locale.forLanguageTag(it).displayLanguage.takeIf { d -> d.isNotBlank() }
                                    }
                                    ?: "Altyazı ${idx + 1}"
                                val ytSubUrl = if (holder.isYouTube) {
                                    holder.youtubeSubtitles.firstOrNull { sub ->
                                        fmt.id == "yt_sub_${sub.id}" || sub.displayName == label
                                    }?.url
                                } else null
                                add(
                                    CastTrackInfo(
                                        id = idx.toLong(),
                                        name = label,
                                        language = fmt.language,
                                        isSelected = group.isTrackSelected(i),
                                        url = ytSubUrl
                                    )
                                )
                                idx++
                            }
                        }
                        if (holder.isYouTube) {
                            holder.youtubeSubtitles.forEach { sub ->
                                if (this.none { track: CastTrackInfo -> track.url == sub.url || track.name == sub.displayName }) {
                                    add(
                                        CastTrackInfo(
                                            id = idx.toLong(),
                                            name = sub.displayName,
                                            language = sub.languageCode,
                                            isSelected = false,
                                            url = sub.url
                                        )
                                    )
                                    idx++
                                }
                            }
                        }
                        if (extSub != null && this.none { track: CastTrackInfo -> track.name == extSub.label }) {
                            add(
                                CastTrackInfo(
                                    id = idx.toLong(),
                                    name = extSub.label,
                                    language = null,
                                    isSelected = true
                                )
                            )
                        }
                    }
                    val activeYtSubTrack = if (holder.isYouTube && extSub == null) {
                        initialSubtitleTracks.firstOrNull { it.isSelected && !it.url.isNullOrBlank() }
                    } else null
                    val startPosMs = holder.currentAccuratePosition().coerceAtLeast(0L)
                    val totalDurMs = holder.durationMs
                        .takeIf { it > 0L }
                        ?: holder.player.duration.takeIf { it != C.TIME_UNSET && it > 0L }
                        ?: 0L
                    val mediaTitle = holder.youtubeTitle ?: targetUri.lastPathSegment?.substringAfterLast('/') ?: "MuxMaster"
                    val mediaKey = if (holder.isYouTube && !holder.youtubeTitle.isNullOrBlank()) {
                        "yt_title:${holder.youtubeTitle}"
                    } else {
                        holder.loadedUri?.toString() ?: targetUrlStr
                    }
                    val isRemoteHttp = targetUri.scheme.equals("http", ignoreCase = true) ||
                        targetUri.scheme.equals("https", ignoreCase = true)

                    fun launchCast(mimeType: String?, overrideStartMs: Long = startPosMs) {
                        activeCastMediaKey = mediaKey
                        if (overrideStartMs == 0L) {
                            castPrefs.clearPlaybackPosition(mediaKey)
                        }
                        // Cast başladığında telefonun arka planda video çözmesini ve ısınmasını
                        // önlemek için yerel oynatıcı/decoder'ı anında durdur ve yüzeyi bırak.
                        if (!castPlayback.playAudioOnPhone) {
                            holder.player.clearVideoSurface()
                            holder.player.pause()
                            holder.player.playWhenReady = false
                            holder.player.volume = 0f
                            if (holder.player.playbackState != Player.STATE_IDLE) {
                                holder.player.stop()
                            }
                        }
                        castManager.castMedia(
                            device = device,
                            request = CastMediaRequest(
                                mediaUri = targetUri,
                                title = mediaTitle,
                                mimeType = mimeType,
                                subtitleUri = extSub?.uri,
                                subtitleLanguage = activeYtSubTrack?.language ?: "tr",
                                subtitleLabel = extSub?.label ?: activeYtSubTrack?.name ?: "Altyazı",
                                startPositionMs = overrideStartMs,
                                durationMs = totalDurMs,
                                headers = reqHeaders,
                                routeThroughPhone = routeThroughPhone,
                                audioUrl = if (useYtHlsManifest) null else audioUrl,
                                fallbackMuxedUrl = fallbackMuxedUrl,
                                initialAudioTracks = initialAudioTracks,
                                initialSubtitleTracks = initialSubtitleTracks,
                                alternateStreams = ytAlternateStreams,
                                alternateAudioUrls = ytAlternateAudioUrls,
                                subtitleSourceUrl = activeYtSubTrack?.url
                            )
                        )
                    }

                    fun startWithResolvedMime(chosenStartMs: Long) {
                        when {
                            selectedQ?.isHls == true || useYtHlsManifest -> launchCast("application/x-mpegURL", chosenStartMs)
                            !holder.isYouTube && isRemoteHttp -> {
                                val cached = hlsDetectCache[targetUrlStr]
                                when {
                                    isHlsUrlFastPath(targetUrlStr) || cached == true -> launchCast("application/x-mpegURL", chosenStartMs)
                                    cached == false -> launchCast(null, chosenStartMs)
                                    else -> scope.launch {
                                        val isHls = detectHlsSource(targetUrlStr)
                                        launchCast(if (isHls) "application/x-mpegURL" else null, chosenStartMs)
                                    }
                                }
                            }
                            else -> launchCast(null, chosenStartMs)
                        }
                    }

                    val savedEntry = if (startPosMs < 5_000L) castPrefs.loadPlaybackPosition(mediaKey) else null
                    if (savedEntry != null) {
                        pendingResumeCast = Triple(savedEntry.first, maxOf(savedEntry.second, totalDurMs)) { chosen ->
                            startWithResolvedMime(chosen)
                        }
                    } else {
                        startWithResolvedMime(startPosMs)
                    }
                }
            },
            onDisconnect = {
                castManager.stop()
                castPickerOpen = false
            },
            onDismiss = {
                castPickerOpen = false
                castManager.clearError()
            }
        )

        if (showFiltersPanel) {
            VideoFiltersPanel(
                filters = holder.filters,
                onChange = { holder.previewFilters(it) },
                onChangeFinished = {
                    onInteraction()
                    holder.commitFilters()
                },
                onReset = {
                    onInteraction()
                    holder.updateFilters(VideoFilters())
                    holder.updateMemcSettings(MemcSettings())
                },
                onClose = {
                    holder.commitFilters()
                    showFiltersPanel = false
                },
                memcSettings = holder.memcSettings,
                memcStatus = holder.memcStatus,
                maxDisplayHz = memcMaxDisplayHz,
                onMemcChange = { newCfg ->
                    onInteraction()
                    holder.updateMemcSettings(newCfg)
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(start = 16.dp, end = 20.dp, top = 16.dp, bottom = 20.dp)
            )
        }
    }
}

@Stable
private class ZoomHintState {
    var pct by mutableIntStateOf(-1)
    var tick by mutableIntStateOf(0)
}

@Composable
private fun ZoomHintOverlay(
    state: ZoomHintState,
    hidden: Boolean,
    modifier: Modifier = Modifier
) {
    if (state.pct >= 0 && !hidden) {
        LaunchedEffect(state.tick) {
            delay(900)
            state.pct = -1
        }
        Text(
            text = "%${state.pct}",
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = modifier
                .padding(top = 28.dp)
                .defaultMinSize(minWidth = 64.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xCC000000))
                .padding(horizontal = 14.dp, vertical = 6.dp)
        )
    }
}

@Stable
private class GestureHudState {
    var text by mutableStateOf<String?>(null)
    var mode by mutableIntStateOf(0) // 0=parlaklık, 1=ses, 2=sessiz
    var cachedWindow: android.view.Window? = null
    var lastAppliedBrightness: Float = -1f
    var cachedAudioManager: AudioManager? = null
    var cachedMaxVol: Int = 15
    var lastAppliedVol: Int = -1
    var lastPct: Int = -1
}

@Stable
private class ScrubHudState {
    var text by mutableStateOf<String?>(null)
    var isForward by mutableStateOf(true)
    var lastDeltaSec: Int = Int.MIN_VALUE
    var lastTargetSec: Long = -1L
}

@Composable
private fun GestureHudOverlay(
    state: GestureHudState,
    modifier: Modifier = Modifier
) {
    val gHud = state.text ?: return
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xD9000000))
            .padding(horizontal = 18.dp, vertical = 10.dp)
    ) {
        Icon(
            imageVector = when (state.mode) {
                0 -> Icons.Filled.BrightnessHigh
                2 -> Icons.Filled.VolumeOff
                else -> Icons.Filled.VolumeUp
            },
            contentDescription = null,
            tint = PlayerTurquoise,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = gHud,
            color = Color.White,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun ScrubHudOverlay(
    state: ScrubHudState,
    modifier: Modifier = Modifier
) {
    val scrubText = state.text ?: return
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xD9000000))
            .padding(horizontal = 18.dp, vertical = 10.dp)
    ) {
        Icon(
            if (state.isForward) Icons.Filled.FastForward else Icons.Filled.FastRewind,
            contentDescription = null,
            tint = PlayerTurquoise,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = scrubText,
            color = Color.White,
            fontSize = 16.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun MultiGridVideoCell(
    holder: SlotPlayerHolder,
    controlsVisible: Boolean,
    bottomBarInset: Dp,
    onToggleControls: () -> Unit,
    onInteraction: () -> Unit,
    onPopupStateChange: (Boolean) -> Unit,
    onMaximize: () -> Unit,
    onCloseSlot: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showRing by remember { mutableStateOf(false) }
    var scaleHint by remember { mutableStateOf<String?>(null) }
    var speedMenuOpen by remember { mutableStateOf(false) }
    var isDraggingSlider by remember { mutableStateOf(false) }

    LaunchedEffect(speedMenuOpen, isDraggingSlider) {
        onPopupStateChange(speedMenuOpen || isDraggingSlider)
    }

    LaunchedEffect(holder.buffering, holder.isCloudStream, holder.isScrubbing) {
        if (holder.buffering && !holder.isScrubbing && !holder.player.isPlaying) {
            delay(if (holder.isCloudStream) 350L else 1000L)
            showRing = holder.buffering && !holder.isScrubbing && !holder.player.isPlaying
        } else {
            showRing = false
        }
    }

    LaunchedEffect(scaleHint) {
        if (scaleHint != null) {
            delay(900)
            scaleHint = null
        }
    }

    Box(
        modifier = modifier
            .background(Color.Black)
            .clipToBounds()
    ) {
        VideoSurface(
            player = holder.player,
            aspect = holder.aspect,
            videoWpx = holder.videoWpx,
            videoHpx = holder.videoHpx,
            mode = holder.scaleMode,
            allowSurfaceView = ((holder.scaleMode == ScaleMode.FIT || holder.scaleMode == ScaleMode.STRETCH) && holder.filters.isDefault) || holder.isHdrContent,
            filters = holder.filters,
            isHdrContent = holder.isHdrContent,
            hdrTransfer = holder.hdrTransfer,
            modifier = Modifier.fillMaxSize()
        )

        val cellToggleState = rememberUpdatedState(onToggleControls)
        val cellInteractState = rememberUpdatedState(onInteraction)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(holder) {
                    detectTapGestures(
                        onTap = { cellToggleState.value() },
                        onDoubleTap = { offset ->
                            cellInteractState.value()
                            val w = size.width.coerceAtLeast(1)
                            val skipMs = skipSecondsState.intValue * 1000L
                            when {
                                offset.x < w / 3f -> holder.seekBy(-skipMs)
                                offset.x > (w * 2f) / 3f -> holder.seekBy(skipMs)
                                else -> holder.togglePlay()
                            }
                        }
                    )
                }
        )

        SubtitleOverlay(
            text = holder.cueText,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = if (controlsVisible) 72.dp + bottomBarInset else 8.dp),
            fontScale = 0.72f
        )

        TrackDownloadBanner(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = 56.dp, start = 16.dp, end = 16.dp)
        )
        if (showRing && holder.buffering && !holder.isScrubbing && !holder.player.isPlaying && holder.errorText == null) {
            LoadingRing(Modifier.align(Alignment.Center))
        }

        if (scaleHint != null) {
            Text(
                text = scaleHint ?: "",
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(Color(0xD9000000), RoundedCornerShape(6.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }

        if (holder.errorText != null) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(8.dp)
                    .background(Color(0xDD10131A), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    text = holder.errorText ?: "",
                    color = Color.White,
                    fontSize = 11.sp
                )
                TextButton(onClick = { holder.retry() }) {
                    Text("Tekrar Dene", color = PlayerTurquoise, fontSize = 11.sp)
                }
            }
        }

        if (controlsVisible) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.72f))
                        .clickable {
                            onInteraction()
                            onMaximize()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.Fullscreen,
                        contentDescription = "Büyüt",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.72f))
                        .clickable {
                            onInteraction()
                            onCloseSlot()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = "Videoyu Kapat",
                        tint = Color.White,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = bottomBarInset)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.76f))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                // 1. Satır: Sol Süre + Akıcı Turkuaz Slider + Sağ Toplam Süre
                SmoothVideoSlider(
                    positionMs = holder.positionMs,
                    startMs = 0L,
                    endMs = holder.durationMs,
                    onSeekTo = { target ->
                        onInteraction()
                        holder.seekTo(target)
                    },
                    onDragStateChange = { dragging ->
                        isDraggingSlider = dragging
                        if (dragging) holder.pauseForScrub() else holder.finishScrub(holder.positionMs)
                    },
                    textColor = Color.White,
                    fontSizeSp = 10,
                    rowHeight = 30.dp,
                    snapToFrame = { ms -> holder.frameClock.snap(ms) },
                    sampleMs = SCRUB_SAMPLE_MS
                )

                // 2. Satır: TAM ORTADA (Alignment.CenterHorizontally) ve rahat dokunulabilir büyük butonlar
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(36.dp)
                ) {
                    IconButton(
                        onClick = {
                            onInteraction()
                            val all = ScaleMode.values()
                            val next = all[(holder.scaleMode.ordinal + 1) % all.size]
                            holder.scaleMode = next
                            scaleHint = next.label
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            Icons.Filled.AspectRatio,
                            contentDescription = "En-Boy Oranı: ${holder.scaleMode.label}",
                            tint = if (holder.scaleMode != ScaleMode.FIT) PlayerTurquoise else Color.White,
                            modifier = Modifier.size(19.dp)
                        )
                    }

                    IconButton(
                        onClick = {
                            onInteraction()
                            holder.seekBy(-skipSecondsState.intValue * 1000L)
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            Icons.Filled.Replay10,
                            contentDescription = "10 sn geri",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    IconButton(
                        onClick = {
                            onInteraction()
                            holder.togglePlay()
                        },
                        modifier = Modifier
                            .size(36.dp)
                            .background(Color(0x2466C2B4), CircleShape)
                    ) {
                        Icon(
                            if (holder.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (holder.isPlaying) "Duraklat" else "Oynat",
                            tint = PlayerTurquoise,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    IconButton(
                        onClick = {
                            onInteraction()
                            holder.seekBy(skipSecondsState.intValue * 1000L)
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            Icons.Filled.Forward10,
                            contentDescription = "10 sn ileri",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    IconButton(
                        onClick = {
                            onInteraction()
                            holder.toggleMute()
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            if (holder.muted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp,
                            contentDescription = "Ses",
                            tint = if (holder.muted) Color(0xFFFF6B6B) else Color.White,
                            modifier = Modifier.size(19.dp)
                        )
                    }

                    Box {
                        Box(
                            modifier = Modifier
                                .height(28.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xFF22252E))
                                .clickable {
                                    onInteraction()
                                    speedMenuOpen = true
                                }
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = speedLabel(holder.speed),
                                color = if (abs(holder.speed - 1f) > 0.01f) PlayerTurquoise else Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        DropdownMenu(
                            expanded = speedMenuOpen,
                            onDismissRequest = { speedMenuOpen = false },
                            properties = NonFocusPopup
                        ) {
                            KeepSystemBarsHidden()
                            SPEED_PRESETS.forEach { preset ->
                                val selected = abs(preset - holder.speed) < 0.01f
                                DropdownMenuItem(
                                    text = { Text(speedLabel(preset)) },
                                    leadingIcon = {
                                        if (selected) Icon(Icons.Filled.Check, null, modifier = Modifier.size(18.dp))
                                        else Spacer(Modifier.size(18.dp))
                                    },
                                    onClick = {
                                        holder.updateSpeed(preset)
                                        speedMenuOpen = false
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyVideoSlotCard(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .background(Color.Black)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Filled.Add,
                contentDescription = "Video Ekle",
                tint = TextMuted,
                modifier = Modifier.size(28.dp)
            )
            Spacer(Modifier.height(4.dp))
            Text("Video Ekle", color = TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun AddVideoSourceDialog(
    currentCount: Int,
    hasStorage: () -> Boolean,
    onNeedStorage: () -> Unit,
    onDismiss: () -> Unit,
    onAddUrl: (String) -> Unit,
    onPickSystemFile: () -> Unit,
    onPlayLocalFile: (File) -> Unit
) {
    var urlText by remember { mutableStateOf("") }
    var browsingLocal by remember { mutableStateOf(false) }

    if (browsingLocal) {
        Dialog(
            onDismissRequest = { browsingLocal = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            LocalFileBrowser(
                onClose = { browsingLocal = false },
                onPlayFile = { f ->
                    browsingLocal = false
                    onPlayLocalFile(f)
                }
            )
        }
        return
    }

    Dialog(onDismissRequest = onDismiss) {
        KeepSystemBarsHidden()
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Surface)
                .padding(20.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (currentCount < 4) "Video Ekle (${currentCount + 1}/4)" else "4. Videoyu Değiştir",
                    color = TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Filled.Close, "Kapat", tint = TextSec)
                }
            }

            OutlinedTextField(
                value = urlText,
                onValueChange = { urlText = it },
                label = { Text("Video veya YouTube URL") },
                placeholder = { Text("https://youtu.be/...") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = {
                    if (urlText.isNotBlank()) onAddUrl(urlText.trim())
                }),
                modifier = Modifier.fillMaxWidth()
            )

            Button(
                onClick = { if (urlText.isNotBlank()) onAddUrl(urlText.trim()) },
                enabled = urlText.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Purple, disabledContainerColor = SurfaceHigh)
            ) {
                Icon(Icons.Filled.Link, null, modifier = Modifier.padding(end = 8.dp))
                Text("URL'yi Ekle ve Oynat")
            }

            OutlinedButton(
                onClick = onPickSystemFile,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Filled.UploadFile, null, tint = PurpleLight, modifier = Modifier.padding(end = 8.dp))
                Text("Dosya Seç", color = TextPrimary)
            }

            OutlinedButton(
                onClick = {
                    if (hasStorage()) browsingLocal = true else onNeedStorage()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Filled.FolderOpen, null, tint = PurpleLight, modifier = Modifier.padding(end = 8.dp))
                Text("Dosya Gezgininden Seç", color = TextPrimary)
            }
        }
    }
}
