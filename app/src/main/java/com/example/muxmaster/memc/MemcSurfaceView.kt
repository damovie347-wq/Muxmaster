package com.example.muxmaster.memc

import android.content.Context
import android.os.Build
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.media3.exoplayer.ExoPlayer
import com.example.muxmaster.ui.components.VideoFilters

/**
 * [ExoPlayer] donanım dekoderini [MemcGlEngine]'e sıfır-kopya (zero-copy) bağlayan
 * izole [SurfaceView] sarmalayıcısı.
 *
 * Ekran döndürme, arka plana geçiş ve view bırakma sırasında kaynakları güvenle temizler.
 */
internal class MemcSurfaceView(context: Context) : SurfaceView(context), SurfaceHolder.Callback {

    private var player: ExoPlayer? = null
    private var engine: MemcGlEngine? = null
    private var attachedInputSurface: Surface? = null
    private var currentSettings: MemcSettings = MemcSettings()
    private var currentFilters: VideoFilters = VideoFilters()
    private var currentSourceFps: Float = 30f
    private var currentVideoW: Int = 0
    private var currentVideoH: Int = 0
    private var currentHdrTransfer: Int = 0
    private var bufferW: Int = 0
    private var bufferH: Int = 0
    private var statusCallback: ((MemcStatus) -> Unit)? = null

    init {
        if (Build.VERSION.SDK_INT >= 29) {
            isForceDarkAllowed = false
        }
        holder.addCallback(this)
    }

    fun bind(
        exoPlayer: ExoPlayer,
        settings: MemcSettings,
        filters: VideoFilters = VideoFilters(),
        sourceFps: Float,
        videoW: Int,
        videoH: Int,
        hdrTransfer: Int = 0,
        onStatus: ((MemcStatus) -> Unit)?
    ) {
        val playerChanged = player !== exoPlayer
        val hdrChanged = hdrTransfer != currentHdrTransfer
        player = exoPlayer
        currentSettings = settings
        currentFilters = filters
        if (sourceFps.isFinite() && sourceFps >= 10f) currentSourceFps = sourceFps
        if (videoW > 0) currentVideoW = videoW
        if (videoH > 0) currentVideoH = videoH
        currentHdrTransfer = hdrTransfer
        statusCallback = onStatus

        if (hdrChanged && engine != null && holder.surface.isValid) {
            startEngine(holder.surface, holder.surfaceFrame.width(), holder.surfaceFrame.height())
            return
        }

        engine?.updateSettings(currentSettings)
        engine?.updateFilters(currentFilters)
        engine?.updateSourceFps(currentSourceFps)
        engine?.updateVideoSize(currentVideoW, currentVideoH)
        applyBufferSize()

        if (playerChanged) {
            attachedInputSurface?.let { s ->
                if (s.isValid) exoPlayer.setVideoSurface(s)
            }
        }
    }

    fun unbindPlayerIfMatching(target: ExoPlayer) {
        if (player === target) {
            attachedInputSurface?.let { s ->
                runCatching { target.clearVideoSurface(s) }
            }
            player = null
        }
        stopEngine()
    }

    /**
     * Çıkış tamponu görünüm boyutunda değil videonun kendi çözünürlüğünde tutulur (ekran
     * çözünürlüğüyle sınırlı). Ölçekleme, MEMC kapalıyken olduğu gibi donanım birleştiricisine
     * bırakılır; yakınlaştırma / kırpma modlarında görüntü yumuşamaz.
     */
    private fun applyBufferSize() {
        val w = currentVideoW
        val h = currentVideoH
        if (w <= 0 || h <= 0) return
        val dm = resources.displayMetrics
        val screenLong = maxOf(dm.widthPixels, dm.heightPixels).toFloat()
        val screenShort = minOf(dm.widthPixels, dm.heightPixels).toFloat()
        val scale = minOf(1f, screenLong / maxOf(w, h), screenShort / minOf(w, h))
        val bw = (w * scale).toInt().coerceAtLeast(16)
        val bh = (h * scale).toInt().coerceAtLeast(16)
        if (bw != bufferW || bh != bufferH) {
            bufferW = bw
            bufferH = bh
            holder.setFixedSize(bw, bh)
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        startEngine(holder.surface, holder.surfaceFrame.width(), holder.surfaceFrame.height())
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        val e = engine
        if (e == null) {
            startEngine(holder.surface, width, height)
        } else {
            e.updateSurfaceSize(width, height)
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        stopEngine()
    }

    private fun startEngine(outputSurface: Surface, width: Int, height: Int) {
        stopEngine()
        if (!outputSurface.isValid) return
        val newEngine = MemcGlEngine(
            context = context.applicationContext,
            outputSurface = outputSurface,
            onInputSurfaceReady = { inputSurf ->
                post {
                    if (engine == null) return@post
                    attachedInputSurface = inputSurf
                    player?.let { p ->
                        if (inputSurf.isValid) p.setVideoSurface(inputSurf)
                    }
                }
            },
            onStatusUpdate = { st ->
                post { statusCallback?.invoke(st) }
            }
        )
        engine = newEngine
        newEngine.updateFilters(currentFilters)
        newEngine.start(
            initialSettings = currentSettings,
            initialSourceFps = currentSourceFps,
            initialWidth = currentVideoW,
            initialHeight = currentVideoH,
            initialSurfaceW = width,
            initialSurfaceH = height,
            initialHdrTransfer = currentHdrTransfer
        )
    }

    private fun stopEngine() {
        val oldSurface = attachedInputSurface
        attachedInputSurface = null
        if (oldSurface != null) {
            runCatching { player?.clearVideoSurface(oldSurface) }
        }
        engine?.release()
        engine = null
    }
}
