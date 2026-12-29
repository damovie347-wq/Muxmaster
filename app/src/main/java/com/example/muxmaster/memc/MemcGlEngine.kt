package com.example.muxmaster.memc

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import androidx.media3.common.C
import com.example.muxmaster.ui.components.VideoFilters
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Zero-Copy OpenGL ES 3.0 GPU kare enterpolasyonu (MEMC) motoru — v3.
 *
 *  - Her çözülen kare, ekran çıkışıyla aynı çözünürlükte küçük bir halkaya alınır.
 *  - Hareket analizi kare başına BİR kez, küçük luma piramidinde (kaba -> ince) yapılır.
 *  - Her VSync'te, düzenli zaman çizelgesine göre iki gerçek kare arasındaki doğru an üretilir.
 *  - Kaynak zaten hedef FPS'te ise analiz yapılmaz; kare doğrudan gösterilir.
 */
internal class MemcGlEngine(
    private val context: Context,
    private val outputSurface: Surface,
    private val onInputSurfaceReady: (Surface) -> Unit,
    private val onStatusUpdate: (MemcStatus) -> Unit
) {
    private val tag = "MuxMEMC"
    private val profiler = DeviceCapabilityProfiler(context)
    private val maxDisplayHz = getMaxDisplayRefreshRate(context)

    private var glThread: HandlerThread? = null
    private var glHandler: Handler? = null
    @Volatile
    private var released = false

    // EGL
    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var supportsPresentationTime = false
    private var supportsHalfFloatFbo = false
    private var hdrTransfer = 0
    private var activeHdrEgl = false
    private var useRgb10A2Frames = false

    // Giriş yüzeyi (MediaCodec -> GL_TEXTURE_EXTERNAL_OES)
    private var oesTexId = 0
    private var inputSurfaceTexture: SurfaceTexture? = null
    private var inputSurface: Surface? = null
    private val stMatrix = FloatArray(16)

    // Durum
    @Volatile
    private var settings = MemcSettings(mode = MemcMode.AUTO, quality = MemcQuality.AUTO)
    @Volatile
    private var activeFilters = VideoFilters()
    @Volatile
    private var sourceFps = 30f
    @Volatile
    private var videoW = 0
    @Volatile
    private var videoH = 0
    @Volatile
    private var fallbackReason: String? = null
    @Volatile
    private var forcePassThrough = false

    private class Tex(val id: Int, val fbo: Int, val w: Int, val h: Int)

    /** Halkadaki bir kare: tam görüntü + luma piramidi + önceki kareden bu kareye MV. */
    private class Slot(var full: Tex) {
        var luma: Array<Tex>? = null
        var mv: Tex? = null
        var stat: Tex? = null
        var mask: Tex? = null    // kapanma haritası
        var seq = -1L       // -1 = boş
        var timeNs = 0L
        var motionFromSeq = -1L
    }

    private val slots = ArrayList<Slot>()
    private var frameSeq = 0L
    private var coarseMv: Tex? = null
    private var midMv: Tex? = null
    private var rawMv: Tex? = null
    private var swapMv: Tex? = null      // düzenlileştirme için ikinci tampon
    private var medianMv: Tex? = null
    private var globalCost: Tex? = null
    private var globalMv: Tex? = null
    private var meW = 0
    private var meH = 0
    private var activeMvDivisor = 4

    // Zamanlama
    private val timeline = MemcTimeline()
    private var choreographer: Choreographer? = null
    private var vsyncRunning = false
    private var vsyncPeriodNs = 16_666_667L
    private var lastVsyncNs = 0L
    private var nextOutputNs = 0L
    private var lastVideoTimeNs = 0L
    private var lastArrivalNs = 0L
    private var lockNs = 0L
    private var extraDelayNs = 0L
    private var underruns = 0
    private var pacingTotal = 0
    private var pacingMissed = 0
    private var interpolating = false
    private var lastDrawnA = -1L
    private var lastDrawnB = -1L
    private var lastDrawnT = -1f
    private var lastStatusPushMs = 0L
    private var appliedSurfaceRate = 0f

    // Programlar
    private var progCopyOes = 0
    private var progBlit = 0
    private var progLuma = 0
    private var progMotion = 0
    private var progMedian = 0
    private var progStat = 0
    private var progInterpolate = 0
    private var progGlobalCost = 0
    private var progGlobalPick = 0
    private var progRegularize = 0
    private var progRefine = 0
    private var progMask = 0
    private val uniforms = HashMap<Long, Int>()

    // Tam ekran quad (x, y, u, v)
    private val quadBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(4 * 4 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(
                floatArrayOf(
                    -1f, -1f, 0f, 0f,
                     1f, -1f, 1f, 0f,
                    -1f,  1f, 0f, 1f,
                     1f,  1f, 1f, 1f
                )
            )
            position(0)
        }

    private val vsyncCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (released || !vsyncRunning) return
            renderOnVsync(frameTimeNanos)
            // Duraklatınca döngü tamamen durur (boşta GPU/CPU = 0); yeni kare gelince başlar.
            if (System.nanoTime() - lastArrivalNs > IDLE_STOP_NS) {
                vsyncRunning = false
                lastVsyncNs = 0L
            } else {
                choreographer?.postFrameCallback(this)
            }
        }
    }

    fun start(
        initialSettings: MemcSettings,
        initialSourceFps: Float,
        initialWidth: Int,
        initialHeight: Int,
        initialSurfaceW: Int,
        initialSurfaceH: Int,
        initialHdrTransfer: Int = 0
    ) {
        settings = initialSettings
        hdrTransfer = initialHdrTransfer
        sourceFps = if (initialSourceFps.isFinite() && initialSourceFps >= 10f) initialSourceFps else 0f
        videoW = initialWidth
        videoH = initialHeight

        val thread = HandlerThread("MuxMemcGL", Process.THREAD_PRIORITY_DISPLAY)
        thread.start()
        glThread = thread
        val handler = Handler(thread.looper)
        glHandler = handler
        handler.post {
            val ok = initEglAndShaders()
            if (ok && !released) {
                choreographer = Choreographer.getInstance()
                applySurfaceFrameRate()
                pushStatus(force = true)
            }
        }
    }

    fun updateFilters(newFilters: VideoFilters) {
        if (newFilters == activeFilters) return
        activeFilters = newFilters
        glHandler?.post { redraw() }
    }

    fun updateSettings(newSettings: MemcSettings) {
        if (newSettings == settings) return
        settings = newSettings
        glHandler?.post {
            profiler.resetAdaptation()
            extraDelayNs = 0L
            applySurfaceFrameRate()
            pushStatus(force = true)
        }
    }

    fun updateSourceFps(fps: Float) {
        if (fps.isFinite() && fps >= 10f && fps <= 240f && fps != sourceFps) {
            sourceFps = fps
            glHandler?.post {
                applySurfaceFrameRate()
                pushStatus(force = true)
            }
        }
    }

    fun updateVideoSize(width: Int, height: Int) {
        if (width > 0 && height > 0) {
            videoW = width
            videoH = height
        }
    }

    fun updateSurfaceSize(width: Int, height: Int) {
        // Gerçek tampon boyutu her karede EGL'den okunur; burada yalnızca yeniden çizim tetiklenir.
        if (width > 0 && height > 0) glHandler?.post { redraw() }
    }

    fun release() {
        if (released) return
        released = true
        val handler = glHandler
        if (handler != null) {
            handler.post {
                vsyncRunning = false
                runCatching { choreographer?.removeFrameCallback(vsyncCallback) }
                cleanupGl()
                glThread?.quitSafely()
            }
        } else {
            glThread?.quitSafely()
        }
    }

    private fun effectiveSourceFps(): Float {
        if (sourceFps.isFinite() && sourceFps >= 10f) return sourceFps
        val interval = timeline.intervalNs
        if (interval in 4_000_000L..120_000_000L) {
            return (1_000_000_000f / interval.toFloat()).coerceIn(15f, 120f)
        }
        return 30f
    }

    private fun targetFps(): Int = resolveTargetFps(settings.mode, effectiveSourceFps(), maxDisplayHz)

    private fun currentProfile(): MemcTierProfile = profiler.selectProfile(
        videoWidth = videoW,
        videoHeight = videoH,
        quality = settings.quality
    )

    private fun applySurfaceFrameRate() {
        if (Build.VERSION.SDK_INT < 30) return
        val target = targetFps().toFloat()
        if (target == appliedSurfaceRate) return
        appliedSurfaceRate = target
        runCatching {
            // DEFAULT: kareleri biz ürettiğimiz için kaynak FPS'ine kilitli değiliz.
            if (Build.VERSION.SDK_INT >= 31) {
                outputSurface.setFrameRate(
                    target,
                    Surface.FRAME_RATE_COMPATIBILITY_DEFAULT,
                    Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS
                )
            } else {
                outputSurface.setFrameRate(target, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
            }
        }
    }

    private fun initEglAndShaders(): Boolean {
        return try {
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (eglDisplay == EGL14.EGL_NO_DISPLAY) {
                failToPassThrough("EGL display yok")
                return false
            }
            val version = IntArray(2)
            if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
                failToPassThrough("EGL başlatılamadı")
                return false
            }

            val eglExts = EGL14.eglQueryString(eglDisplay, EGL14.EGL_EXTENSIONS) ?: ""
            val wantPq = hdrTransfer == C.COLOR_TRANSFER_ST2084 &&
                eglExts.contains("EGL_KHR_gl_colorspace") &&
                eglExts.contains("EGL_EXT_gl_colorspace_bt2020_pq")
            val wantHlg = hdrTransfer == C.COLOR_TRANSFER_HLG &&
                eglExts.contains("EGL_KHR_gl_colorspace") &&
                eglExts.contains("EGL_EXT_gl_colorspace_bt2020_hlg")
            val wantHdr = wantPq || wantHlg

            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            var eglConfig: EGLConfig? = null
            var chosen10Bit = false
            if (wantHdr) {
                val hdrConfigAttribs = intArrayOf(
                    EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
                    EGL14.EGL_RED_SIZE, 10,
                    EGL14.EGL_GREEN_SIZE, 10,
                    EGL14.EGL_BLUE_SIZE, 10,
                    EGL14.EGL_ALPHA_SIZE, 2,
                    EGL14.EGL_DEPTH_SIZE, 0,
                    EGL14.EGL_STENCIL_SIZE, 0,
                    EGL14.EGL_NONE
                )
                if (EGL14.eglChooseConfig(eglDisplay, hdrConfigAttribs, 0, configs, 0, 1, numConfigs, 0) &&
                    numConfigs[0] != null
                ) {
                    eglConfig = configs[0]
                    chosen10Bit = true
                }
            }
            if (eglConfig == null) {
                val configAttribs = intArrayOf(
                    EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
                    EGL14.EGL_RED_SIZE, 8,
                    EGL14.EGL_GREEN_SIZE, 8,
                    EGL14.EGL_BLUE_SIZE, 8,
                    EGL14.EGL_ALPHA_SIZE, 0,
                    EGL14.EGL_DEPTH_SIZE, 0,
                    EGL14.EGL_STENCIL_SIZE, 0,
                    EGL14.EGL_NONE
                )
                if (!EGL14.eglChooseConfig(eglDisplay, configAttribs, 0, configs, 0, 1, numConfigs, 0) ||
                    numConfigs[0] == null
                ) {
                    failToPassThrough("GLES 3.0 config yok")
                    return false
                }
                eglConfig = configs[0]
            }

            val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
            eglContext = EGL14.eglCreateContext(eglDisplay, eglConfig, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            if (eglContext == EGL14.EGL_NO_CONTEXT) {
                failToPassThrough("EGL context oluşturulamadı")
                return false
            }

            val hdrColorspace = when {
                wantPq -> EGL_GL_COLORSPACE_BT2020_PQ_EXT
                wantHlg -> EGL_GL_COLORSPACE_BT2020_HLG_EXT
                else -> 0
            }
            if (hdrColorspace != 0) {
                val hdrSurfaceAttribs = intArrayOf(
                    EGL_GL_COLORSPACE_KHR, hdrColorspace,
                    EGL14.EGL_NONE
                )
                eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, outputSurface, hdrSurfaceAttribs, 0)
                if (eglSurface != EGL14.EGL_NO_SURFACE) {
                    activeHdrEgl = true
                    useRgb10A2Frames = chosen10Bit
                } else {
                    Log.w(tag, "HDR EGL colorspace failed, falling back to default surface")
                }
            }
            if (eglSurface == EGL14.EGL_NO_SURFACE) {
                val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
                eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, outputSurface, surfaceAttribs, 0)
                activeHdrEgl = false
                useRgb10A2Frames = false
            }
            if (eglSurface == EGL14.EGL_NO_SURFACE) {
                failToPassThrough("EGL surface oluşturulamadı")
                return false
            }

            if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
                failToPassThrough("eglMakeCurrent başarısız")
                return false
            }

            EGL14.eglSwapInterval(eglDisplay, 1)
            supportsPresentationTime = EGL14.eglQueryString(eglDisplay, EGL14.EGL_EXTENSIONS)
                ?.contains("EGL_ANDROID_presentation_time") == true

            val glExts = GLES30.glGetString(GLES30.GL_EXTENSIONS) ?: ""
            supportsHalfFloatFbo = glExts.contains("GL_EXT_color_buffer_half_float") ||
                glExts.contains("GL_EXT_color_buffer_float")

            val renderer = GLES30.glGetString(GLES30.GL_RENDERER)
            profiler.classifyGpu(renderer)
            Log.d(tag, "MEMC GL ready: gpu=$renderer class=${profiler.gpuClass} halfFloat=$supportsHalfFloatFbo hdr=$activeHdrEgl rgb10a2=$useRgb10A2Frames transfer=$hdrTransfer")

            // Giriş OES texture + SurfaceTexture (MediaCodec donanım hedefi)
            val oesArr = IntArray(1)
            GLES30.glGenTextures(1, oesArr, 0)
            oesTexId = oesArr[0]
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

            val st = SurfaceTexture(oesTexId)
            // Her kare GELDİĞİ AN alınır: dekoder kuyruğu tıkanmaz, gelecek kare önceden hazır olur.
            st.setOnFrameAvailableListener({ onDecodedFrame() }, glHandler)
            inputSurfaceTexture = st
            inputSurface = Surface(st)

            progCopyOes = buildProgram(MemcShaders.VERTEX_OES, MemcShaders.COPY_OES)
            if (progCopyOes == 0) {
                failToPassThrough("OES shader hatası")
                return false
            }
            bindSamplers(progCopyOes, "uTex")

            progBlit = buildProgram(MemcShaders.VERTEX, MemcShaders.BLIT)
            progLuma = buildProgram(MemcShaders.VERTEX, MemcShaders.LUMA_DOWN)
            progMotion = buildProgram(MemcShaders.VERTEX, MemcShaders.MOTION)
            progMedian = buildProgram(MemcShaders.VERTEX, MemcShaders.MEDIAN)
            progStat = buildProgram(MemcShaders.VERTEX, MemcShaders.STAT)
            progInterpolate = buildProgram(MemcShaders.VERTEX, MemcShaders.INTERPOLATE)

            progGlobalCost = buildProgram(MemcShaders.VERTEX, MemcShaders.GLOBAL_COST)
            progGlobalPick = buildProgram(MemcShaders.VERTEX, MemcShaders.GLOBAL_PICK)
            progRegularize = buildProgram(MemcShaders.VERTEX, MemcShaders.REGULARIZE)
            progRefine = buildProgram(MemcShaders.VERTEX, MemcShaders.REFINE)
            progMask = buildProgram(MemcShaders.VERTEX, MemcShaders.MASK)

            if (progBlit == 0 || progLuma == 0 || progMotion == 0 || progMedian == 0 ||
                progStat == 0 || progInterpolate == 0 || progGlobalCost == 0 ||
                progGlobalPick == 0 || progRegularize == 0 || progRefine == 0 || progMask == 0
            ) {
                forcePassThrough = true
                fallbackReason = "Shader derlenemedi (pass-through)"
                Log.w(tag, "MEMC shader compilation fell back to pass-through")
            } else {
                bindSamplers(progBlit, "uTex")
                bindSamplers(progLuma, "uTex")
                bindSamplers(progMotion, "uPrev", "uCurr", "uPred", "uTemporal", "uGlobal")
                bindSamplers(progGlobalCost, "uPrev", "uCurr")
                bindSamplers(progGlobalPick, "uCost")
                bindSamplers(progRegularize, "uPrev", "uCurr", "uMv")
                bindSamplers(progRefine, "uPrev", "uCurr", "uMv")
                bindSamplers(progMask, "uPrev", "uCurr", "uMv")
                bindSamplers(progMedian, "uMv")
                bindSamplers(progStat, "uPrev", "uCurr", "uMv")
                bindSamplers(progInterpolate, "uPrevFull", "uCurrFull", "uMv", "uStat", "uMask")
            }

            onInputSurfaceReady(inputSurface!!)
            true
        } catch (t: Throwable) {
            Log.e(tag, "MEMC init error", t)
            failToPassThrough("GPU başlatma hatası")
            false
        }
    }

    // ── Kare girişi ──────────────────────────────────────────────────────────

    private fun onDecodedFrame() {
        if (released || eglSurface == EGL14.EGL_NO_SURFACE) return
        val st = inputSurfaceTexture ?: return
        val ok = runCatching {
            st.updateTexImage()
            st.getTransformMatrix(stMatrix)
        }.isSuccess
        if (!ok) return

        val now = System.nanoTime()
        lastArrivalNs = now
        // ExoPlayer damgası = karenin ekranda görünmesi gereken an (System.nanoTime tabanı)
        val stamp = st.timestamp.let { if (abs(it - now) > 1_000_000_000L) now else it }
        val (timeNs, discontinuity) = timeline.push(stamp)
        if (discontinuity) {
            slots.forEach { it.seq = -1L }
            lockNs = 0L
            lastVideoTimeNs = 0L
        }

        val profile = currentProfile()
        val interval = timeline.intervalNs
        val srcFps = if (interval > 0L) 1_000_000_000f / interval else effectiveSourceFps()
        val outFps = minOf(targetFps().toFloat(), maxDisplayHz)
        val wasInterpolating = interpolating
        interpolating = !forcePassThrough && settings.isEnabled && !profile.bypassInterpolation &&
            outFps - srcFps > (if (wasInterpolating) 2f else 5f)
        if (interpolating != wasInterpolating) {
            slots.forEach { it.seq = -1L }
            if (!interpolating) deleteFrameResources()
        }

        if (!interpolating) {
            drawDirect(stamp)
            pushStatus(force = false)
            return
        }

        val start = System.nanoTime()
        val (w, h) = outputSize()
        if (!ensureResources(w, h, ringSizeFor(srcFps), profile)) {
            interpolating = false
            drawDirect(stamp)
            return
        }

        val prev = slots.filter { it.seq >= 0L }.maxByOrNull { it.seq }
        val slot = slots.firstOrNull { it.seq < 0L } ?: slots.minByOrNull { it.seq }!!
        slot.seq = frameSeq++
        slot.timeNs = timeNs
        slot.motionFromSeq = -1L

        // Ham kare (filtre yalnızca son çıkışta uygulanır)
        bindTarget(slot.full)
        drawOes(filtered = false)
        buildPyramid(slot)
        if (prev != null && prev !== slot) estimateMotion(prev, slot, profile)

        profiler.recordFrameGpuTimeMs((System.nanoTime() - start) / 1_000_000f)

        // Sarma sonrası / duraklamada tek kare: hemen göster
        if (prev == null) drawSingle(slot, now)
        startVsync()
        pushStatus(force = false)
    }

    private fun ringSizeFor(srcFps: Float): Int = if (srcFps > 40f) 7 else 5

    private fun startVsync() {
        if (vsyncRunning) return
        val c = choreographer ?: return
        vsyncRunning = true
        nextOutputNs = 0L
        c.postFrameCallback(vsyncCallback)
    }

    // ── Hareket analizi (kaynak karesi başına bir kez) ───────────────────────

    private fun buildPyramid(slot: Slot) {
        val levels = slot.luma ?: return
        var src = slot.full
        for ((i, level) in levels.withIndex()) {
            bindTarget(level)
            GLES30.glUseProgram(progLuma)
            GLES30.glUniform2f(loc(progLuma, "uDstTexel"), 1f / level.w, 1f / level.h)
            // İlk seviye: büyük küçültme oranı için birden çok örnek; sonrakiler tam 2x2 kutu
            val taps = if (i == 0) ((src.w / level.w + 1) / 2).coerceIn(1, 4) else 1
            GLES30.glUniform1i(loc(progLuma, "uTaps"), taps)
            bindTex2D(0, src.id)
            drawQuad()
            src = level
        }
    }

    private fun estimateMotion(prev: Slot, curr: Slot, profile: MemcTierProfile) {
        val a = prev.luma ?: return
        val b = curr.luma ?: return
        val coarse = coarseMv ?: return
        val mid = midMv ?: return
        val raw = rawMv ?: return
        val spare = swapMv ?: return
        val median = medianMv ?: return
        val gCost = globalCost ?: return
        val global = globalMv ?: return
        val out = curr.mv ?: return
        val stat = curr.stat ?: return
        val mask = curr.mask ?: return
        val temporal = if (prev.motionFromSeq >= 0L) prev.mv else null

        // Hedefi bağlar, programı seçer, önceki/sonraki luma kademesini 0-1 birimlerine koyar
        fun begin(target: Tex, program: Int, level: Int) {
            bindTarget(target)
            GLES30.glUseProgram(program)
            GLES30.glUniform2f(loc(program, "uTexel"), 1f / a[level].w, 1f / a[level].h)
            GLES30.glUniform1i(loc(program, "uHalfFloat"), if (supportsHalfFloatFbo) 1 else 0)
            bindTex2D(0, a[level].id)
            bindTex2D(1, b[level].id)
        }

        // 1) Genel (kamera) hareketi
        begin(gCost, progGlobalCost, 2)
        drawQuad()
        bindTarget(global)
        GLES30.glUseProgram(progGlobalPick)
        GLES30.glUniform2f(loc(progGlobalPick, "uTexel"), 1f / a[2].w, 1f / a[2].h)
        GLES30.glUniform1i(loc(progGlobalPick, "uHalfFloat"), if (supportsHalfFloatFbo) 1 else 0)
        bindTex2D(0, gCost.id)
        drawQuad()

        // 2) Kademeli blok eşleştirme
        fun pass(target: Tex, level: Int, stage: Int, radius: Int, pred: Tex?) {
            begin(target, progMotion, level)
            GLES30.glUniform2f(loc(progMotion, "uPredTexel"), 1f / (pred?.w ?: 1), 1f / (pred?.h ?: 1))
            GLES30.glUniform1i(loc(progMotion, "uStage"), stage)
            GLES30.glUniform1i(loc(progMotion, "uRadius"), radius)
            GLES30.glUniform1i(loc(progMotion, "uHasTemporal"), if (temporal != null) 1 else 0)
            bindTex2D(2, pred?.id ?: 0)
            bindTex2D(3, temporal?.id ?: 0)
            bindTex2D(4, global.id)
            drawQuad()
        }

        pass(coarse, level = 2, stage = 0, radius = profile.coarseRadius, pred = null)
        pass(mid, level = 1, stage = 1, radius = 1, pred = coarse)
        pass(raw, level = 0, stage = 2, radius = 1, pred = mid)

        // 3) Vektör alanını düzenlileştir (geniş adımdan dara)
        var src = raw
        var dst = spare
        for (step in REGULARIZE_STEPS) {
            begin(dst, progRegularize, 1)
            GLES30.glUniform2f(loc(progRegularize, "uMvTexel"), 1f / src.w, 1f / src.h)
            GLES30.glUniform1f(loc(progRegularize, "uStep"), step)
            bindTex2D(2, src.id)
            drawQuad()
            src = dst.also { dst = src }
        }

        bindTarget(median)
        GLES30.glUseProgram(progMedian)
        GLES30.glUniform2f(loc(progMedian, "uTexel"), 1f / src.w, 1f / src.h)
        GLES30.glUniform1i(loc(progMedian, "uHalfFloat"), if (supportsHalfFloatFbo) 1 else 0)
        bindTex2D(0, src.id)
        drawQuad()

        // 4) Nesne sınırlarında 2x yoğun alan
        begin(out, progRefine, 0)
        GLES30.glUniform2f(loc(progRefine, "uMvSize"), median.w.toFloat(), median.h.toFloat())
        bindTex2D(2, median.id)
        drawQuad()

        // 5) Kapanma haritası ve sahne kesmesi istatistiği
        begin(mask, progMask, 1)
        bindTex2D(2, out.id)
        drawQuad()
        begin(stat, progStat, 1)
        bindTex2D(2, out.id)
        drawQuad()
        bindTex2D(0, stat.id)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)

        curr.motionFromSeq = prev.seq
    }

    // ── Çıkış (her VSync) ────────────────────────────────────────────────────

    private fun renderOnVsync(vsyncNs: Long) {
        if (released || eglSurface == EGL14.EGL_NO_SURFACE || !interpolating) {
            lastVsyncNs = vsyncNs
            return
        }

        if (lastVsyncNs > 0L) {
            val d = vsyncNs - lastVsyncNs
            if (d in 4_000_000L..40_000_000L) {
                if (d < vsyncPeriodNs * 3 / 4) {
                    vsyncPeriodNs = d
                } else if (d < vsyncPeriodNs * 3 / 2) {
                    vsyncPeriodNs = (vsyncPeriodNs * 9 + d) / 10
                } else {
                    pacingMissed++
                    // Ekran yenileme hızı düştüyse yeni periyodu yavaşça benimse
                    vsyncPeriodNs += (d - vsyncPeriodNs) / 50
                }
                if (++pacingTotal >= 240) {
                    profiler.recordPacing(pacingMissed, pacingTotal)
                    // Gelecek kare sık yetişmiyorsa gecikme payını bir VSync artır
                    if (underruns > 12) extraDelayNs = minOf(extraDelayNs + vsyncPeriodNs, 50_000_000L)
                    pacingTotal = 0
                    pacingMissed = 0
                    underruns = 0
                }
            }
        }
        lastVsyncNs = vsyncNs

        // Hedef FPS temposu (ör. 120 Hz ekranda 60 veya 90 kare/sn)
        val outFps = targetFps().coerceIn(24, 120)
        val period = 1_000_000_000L / outFps
        if (nextOutputNs == 0L || vsyncNs - nextOutputNs > period) nextOutputNs = vsyncNs
        if (vsyncNs < nextOutputNs - vsyncPeriodNs / 2) return
        nextOutputNs += period

        val interval = timeline.intervalNs
        // Sonraki karenin elde olması için gereken en küçük gecikme (ses eşliği korunur)
        val delay = (interval + 2 * vsyncPeriodNs - 35_000_000L).coerceIn(0L, 60_000_000L) + extraDelayNs
        var videoNs = vsyncNs + 2 * vsyncPeriodNs - delay

        var a: Slot? = null
        var b: Slot? = null
        fun pick(t: Long) {
            a = null
            b = null
            for (s in slots) {
                if (s.seq < 0L) continue
                if (s.timeNs <= t) {
                    if (a == null || s.seq > a!!.seq) a = s
                } else if (b == null || s.seq < b!!.seq) {
                    b = s
                }
            }
        }

        // Faz kilidi: 30->60, 30->90 gibi tam katlarda çıkış anlarını gerçek karelere hizala
        var ratio = 0
        if (interval > 0L) {
            val r = outFps.toDouble() * interval / 1e9
            if (abs(r - r.roundToInt()) < 0.03 && r.roundToInt() >= 2) ratio = r.roundToInt()
        }
        pick(videoNs + lockNs)
        val anchor = a
        if (ratio > 0 && anchor != null) {
            val step = interval / ratio
            var error = (videoNs + lockNs - anchor.timeNs) % step
            if (error > step / 2) error -= step
            lockNs = (lockNs - error / 8).coerceIn(-step, step)
        } else {
            lockNs = 0L
        }
        videoNs = max(videoNs + lockNs, lastVideoTimeNs) // zaman asla geri gitmez (titreme yok)
        lastVideoTimeNs = videoNs
        pick(videoNs)

        val first = a
        val second = b
        val presentNs = vsyncNs + vsyncPeriodNs
        if (first == null) {
            second?.let { drawSingle(it, presentNs) }
            return
        }
        if (second == null) {
            if (System.nanoTime() - lastArrivalNs < interval * 2) underruns++
            drawSingle(first, presentNs)
            return
        }

        var t = ((videoNs - first.timeNs).toFloat() / (second.timeNs - first.timeNs).toFloat())
            .coerceIn(0f, 1f)
        if (ratio > 0) {
            val snapped = (t * ratio).roundToInt()
            if (abs(t * ratio - snapped) < 0.2f) t = snapped.toFloat() / ratio
        }
        when {
            t <= 0.03f -> drawSingle(first, presentNs)
            t >= 0.97f -> drawSingle(second, presentNs)
            second.motionFromSeq != first.seq -> drawSingle(if (t <= 0.52f) first else second, presentNs)
            else -> drawInterpolated(first, second, t, presentNs)
        }
    }

    /** Aynı görüntü zaten ekrandaysa tekrar çizilmez (GPU boşa çalışmaz). */
    private fun alreadyShown(a: Long, b: Long, t: Float): Boolean {
        if (a == lastDrawnA && b == lastDrawnB && abs(t - lastDrawnT) < 0.01f) return true
        lastDrawnA = a
        lastDrawnB = b
        lastDrawnT = t
        return false
    }

    private fun drawSingle(slot: Slot, presentNs: Long) {
        if (alreadyShown(slot.seq, slot.seq, 0f)) return
        bindScreen()
        GLES30.glUseProgram(progBlit)
        uploadColorFilterUniforms(loc(progBlit, "uColorA"), loc(progBlit, "uColorB"))
        bindTex2D(0, slot.full.id)
        drawQuad()
        swap(presentNs)
    }

    private fun drawInterpolated(a: Slot, b: Slot, t: Float, presentNs: Long) {
        val mv = b.mv ?: return
        val stat = b.stat ?: return
        val mask = b.mask ?: return
        if (alreadyShown(a.seq, b.seq, t)) return
        bindScreen()
        GLES30.glUseProgram(progInterpolate)
        GLES30.glUniform1f(loc(progInterpolate, "uT"), t)
        GLES30.glUniform2f(loc(progInterpolate, "uFullSize"), b.full.w.toFloat(), b.full.h.toFloat())
        GLES30.glUniform1i(loc(progInterpolate, "uSharp"), if (currentProfile().sharpSampling) 1 else 0)
        GLES30.glUniform1i(loc(progInterpolate, "uHalfFloat"), if (supportsHalfFloatFbo) 1 else 0)
        uploadColorFilterUniforms(loc(progInterpolate, "uColorA"), loc(progInterpolate, "uColorB"))
        bindTex2D(0, a.full.id)
        bindTex2D(1, b.full.id)
        bindTex2D(2, mv.id)
        bindTex2D(3, stat.id)
        bindTex2D(4, mask.id)
        drawQuad()
        swap(presentNs)
    }

    /** Enterpolasyon gerekmiyorsa / pasifse: dekoder karesi doğrudan ekrana. */
    private fun drawDirect(presentNs: Long) {
        lastDrawnA = -1L
        bindScreen()
        drawOes(filtered = true)
        swap(presentNs)
    }

    /** Duraklatılmışken filtre / boyut değişince son kareyi yeniden çizer. */
    private fun redraw() {
        if (released || eglSurface == EGL14.EGL_NO_SURFACE || lastArrivalNs == 0L) return
        lastDrawnA = -1L
        if (!interpolating) {
            drawDirect(System.nanoTime())
        } else if (!vsyncRunning) {
            slots.filter { it.seq >= 0L }.maxByOrNull { it.seq }?.let { drawSingle(it, System.nanoTime()) }
        }
    }

    private fun drawOes(filtered: Boolean) {
        GLES30.glUseProgram(progCopyOes)
        GLES30.glUniformMatrix4fv(loc(progCopyOes, "uTexMatrix"), 1, false, stMatrix, 0)
        if (filtered) {
            uploadColorFilterUniforms(loc(progCopyOes, "uColorA"), loc(progCopyOes, "uColorB"))
        } else {
            GLES30.glUniform4f(loc(progCopyOes, "uColorB"), 0f, 0f, 0f, 0f)
        }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        drawQuad()
    }

    private fun uploadColorFilterUniforms(locA: Int, locB: Int) {
        val f = activeFilters
        val hasColor = (f.brightness != 0 || f.contrast != 0 || f.saturation != 0 || f.gamma != 0 || f.hue != 0)
        if (locA >= 0) {
            val br = f.brightness / 200f                                  // -0.5 .. +0.5
            val ct = 1f + f.contrast / 100f                             // 0.0 .. 2.0
            val sat = 1f + f.saturation / 100f                          // 0.0 .. 2.0
            val gam = Math.pow(2.0, (-f.gamma / 100.0)).toFloat()       // 0.5 .. 2.0
            GLES30.glUniform4f(locA, br, ct, sat, gam)
        }
        if (locB >= 0) {
            val hueRad = (f.hue / 100f) * Math.PI.toFloat()             // -pi .. +pi
            GLES30.glUniform4f(locB, hueRad, if (hasColor) 1f else 0f, 0f, 0f)
        }
    }

    // ── GL yardımcıları ──────────────────────────────────────────────────────

    private fun outputSize(): Pair<Int, Int> {
        val v = IntArray(1)
        EGL14.eglQuerySurface(eglDisplay, eglSurface, EGL14.EGL_WIDTH, v, 0)
        val w = max(v[0], 16)
        EGL14.eglQuerySurface(eglDisplay, eglSurface, EGL14.EGL_HEIGHT, v, 0)
        return w to max(v[0], 16)
    }

    private fun bindScreen() {
        val (w, h) = outputSize()
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, w, h)
    }

    private fun bindTarget(t: Tex) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, t.fbo)
        GLES30.glViewport(0, 0, t.w, t.h)
    }

    private fun bindTex2D(unit: Int, texId: Int) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
    }

    private fun loc(program: Int, name: String): Int =
        uniforms.getOrPut((program.toLong() shl 32) or (name.hashCode().toLong() and 0xffffffffL)) {
            GLES30.glGetUniformLocation(program, name)
        }

    private fun bindSamplers(program: Int, vararg names: String) {
        GLES30.glUseProgram(program)
        names.forEachIndexed { unit, name -> GLES30.glUniform1i(loc(program, name), unit) }
    }

    private fun drawQuad() {
        quadBuffer.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, quadBuffer)
        quadBuffer.position(2)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, quadBuffer)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun swap(presentNs: Long) {
        if (supportsPresentationTime && presentNs > 0L) {
            runCatching { EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, presentNs) }
        }
        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    private fun createTex(
        w: Int,
        h: Int,
        halfFloat: Boolean = false,
        mipmap: Boolean = false,
        rgb10a2: Boolean = false
    ): Tex {
        val arr = IntArray(1)
        GLES30.glGenTextures(1, arr, 0)
        val id = arr[0]
        bindTex2D(0, id)
        val internalFmt = when {
            halfFloat -> GLES30.GL_RGBA16F
            rgb10a2 -> GLES30.GL_RGB10_A2
            else -> GLES30.GL_RGBA8
        }
        val type = when {
            halfFloat -> GLES30.GL_HALF_FLOAT
            rgb10a2 -> GLES30.GL_UNSIGNED_INT_2_10_10_10_REV
            else -> GLES30.GL_UNSIGNED_BYTE
        }
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0,
            internalFmt,
            w, h, 0, GLES30.GL_RGBA,
            type,
            null
        )
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER,
            if (mipmap) GLES30.GL_LINEAR_MIPMAP_NEAREST else GLES30.GL_LINEAR
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glGenFramebuffers(1, arr, 0)
        val fbo = arr[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, id, 0)
        val tex = Tex(id, fbo, w, h)
        if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            deleteTex(tex)
            throw IllegalStateException("FBO tamamlanamadı")
        }
        return tex
    }

    private fun createMvTex(w: Int, h: Int): Tex {
        if (supportsHalfFloatFbo) {
            runCatching { return createTex(w, h, halfFloat = true) }
            supportsHalfFloatFbo = false
            deleteMotionResources()
        }
        return createTex(w, h)
    }

    private fun ensureResources(w: Int, h: Int, ringSize: Int, profile: MemcTierProfile): Boolean {
        return try {
            val old = slots.firstOrNull()?.full
            if (old == null || old.w != w || old.h != h) {
                deleteFrameResources()
            }
            while (slots.size < ringSize) {
                val fullTex = if (activeHdrEgl && useRgb10A2Frames) {
                    runCatching { createTex(w, h, rgb10a2 = true) }
                        .getOrElse {
                            useRgb10A2Frames = false
                            createTex(w, h, halfFloat = supportsHalfFloatFbo)
                        }
                } else {
                    createTex(w, h)
                }
                slots.add(Slot(fullTex))
            }

            val long = profile.motionLongSide
            val mw = ((if (w >= h) long else long * w / h) / 4 * 4).coerceAtLeast(64)
            val mh = ((if (w >= h) long * h / w else long) / 4 * 4).coerceAtLeast(64)
            if (mw != meW || mh != meH) {
                deleteMotionResources()
                meW = mw
                meH = mh
            }
            activeMvDivisor = (max(w, h).toFloat() / max(mw, mh)).roundToInt().coerceAtLeast(1)
            if (coarseMv == null) coarseMv = createMvTex(meW / 4, meH / 4)
            if (midMv == null) midMv = createMvTex(meW / 2, meH / 2)
            if (rawMv == null) rawMv = createMvTex(meW / 2, meH / 2)
            if (swapMv == null) swapMv = createMvTex(meW / 2, meH / 2)
            if (medianMv == null) medianMv = createMvTex(meW / 2, meH / 2)
            if (globalCost == null) globalCost = createTex(GLOBAL_GRID, GLOBAL_GRID)
            if (globalMv == null) globalMv = createMvTex(1, 1)
            for (s in slots) {
                if (s.mv == null) {
                    s.mv = createMvTex(meW, meH)
                    s.mask = createTex(meW / 2, meH / 2)
                    s.luma = arrayOf(createTex(meW, meH), createTex(meW / 2, meH / 2), createTex(meW / 4, meH / 4))
                    s.stat = createTex(64, 64, mipmap = true).also {
                        bindTex2D(0, it.id)
                        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
                    }
                    s.seq = -1L
                }
            }
            true
        } catch (t: Throwable) {
            Log.e(tag, "ensureResources failed", t)
            deleteFrameResources()
            forcePassThrough = true
            fallbackReason = "FBO oluşturulamadı (pass-through)"
            false
        }
    }

    private fun deleteTex(t: Tex?) {
        if (t == null) return
        GLES30.glDeleteTextures(1, intArrayOf(t.id), 0)
        GLES30.glDeleteFramebuffers(1, intArrayOf(t.fbo), 0)
    }

    private fun deleteMotionResources() {
        deleteTex(coarseMv); coarseMv = null
        deleteTex(midMv); midMv = null
        deleteTex(rawMv); rawMv = null
        deleteTex(swapMv); swapMv = null
        deleteTex(medianMv); medianMv = null
        deleteTex(globalCost); globalCost = null
        deleteTex(globalMv); globalMv = null
        for (s in slots) {
            deleteTex(s.mv); s.mv = null
            deleteTex(s.stat); s.stat = null
            deleteTex(s.mask); s.mask = null
            s.luma?.forEach { deleteTex(it) }
            s.luma = null
            s.motionFromSeq = -1L
        }
    }

    private fun deleteFrameResources() {
        deleteMotionResources()
        slots.forEach { deleteTex(it.full) }
        slots.clear()
        lastDrawnA = -1L
    }

    private fun pushStatus(force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastStatusPushMs < 500L) return
        lastStatusPushMs = now
        val profile = currentProfile()
        onStatusUpdate(
            MemcStatus(
                active = settings.isEnabled && !forcePassThrough && !profile.bypassInterpolation,
                sourceFps = effectiveSourceFps(),
                targetFps = targetFps(),
                displayHz = maxDisplayHz,
                videoWidth = videoW,
                videoHeight = videoH,
                mvDivisor = activeMvDivisor,
                gpuName = profiler.gpuRendererName,
                thermalLabel = profiler.getThermalLabel(),
                avgGpuMs = profiler.getAvgGpuMs(),
                fallbackReason = fallbackReason
                    ?: if (profile.bypassInterpolation) "Isı/GPU koruması (pasif)" else null
            )
        )
    }

    private fun failToPassThrough(reason: String) {
        forcePassThrough = true
        fallbackReason = reason
        pushStatus(force = true)
    }

    private fun cleanupGl() {
        runCatching {
            deleteFrameResources()
            listOf(
                progCopyOes, progBlit, progLuma, progMotion, progMedian, progStat, progInterpolate,
                progGlobalCost, progGlobalPick, progRegularize, progRefine, progMask
            )
                .forEach { if (it != 0) GLES30.glDeleteProgram(it) }
            if (oesTexId != 0) GLES30.glDeleteTextures(1, intArrayOf(oesTexId), 0)
            inputSurface?.release()
            inputSurfaceTexture?.release()
            inputSurface = null
            inputSurfaceTexture = null
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
                if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
                EGL14.eglTerminate(eglDisplay)
            }
        }
        eglDisplay = EGL14.EGL_NO_DISPLAY
        eglContext = EGL14.EGL_NO_CONTEXT
        eglSurface = EGL14.EGL_NO_SURFACE
    }

    private fun buildProgram(vsSource: String, fsSource: String): Int {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vsSource)
        if (vs == 0) return 0
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fsSource)
        if (fs == 0) {
            GLES30.glDeleteShader(vs)
            return 0
        }
        val prog = GLES30.glCreateProgram()
        GLES30.glAttachShader(prog, vs)
        GLES30.glAttachShader(prog, fs)
        GLES30.glLinkProgram(prog)
        val status = IntArray(1)
        GLES30.glGetProgramiv(prog, GLES30.GL_LINK_STATUS, status, 0)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        if (status[0] == 0) {
            Log.e(tag, "Program link error: ${GLES30.glGetProgramInfoLog(prog)}")
            GLES30.glDeleteProgram(prog)
            return 0
        }
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, src)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e(tag, "Shader compile error: ${GLES30.glGetShaderInfoLog(shader)}")
            GLES30.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    private companion object {
        const val IDLE_STOP_NS = 500_000_000L
        const val EGL_GL_COLORSPACE_KHR = 0x309D
        const val EGL_GL_COLORSPACE_BT2020_PQ_EXT = 0x3340
        const val EGL_GL_COLORSPACE_BT2020_HLG_EXT = 0x3540
        const val GLOBAL_GRID = 33 // MemcShaders.GLOBAL_COST / GLOBAL_PICK ile aynı olmalı
        val REGULARIZE_STEPS = floatArrayOf(8f, 4f, 2f, 1f)
    }
}
