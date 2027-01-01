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
import com.example.muxmaster.ui.components.VideoFilters
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Zero-Copy OpenGL ES 3.0 GPU kare enterpolasyonu (MEMC) motoru — v5.
 *
 *  - Her çözülen kare, ekran çıkışıyla aynı çözünürlükte küçük bir halkaya alınır.
 *  - Hareket analizi kare başına BİR kez, küçük luma piramidinde (kaba -> ince) yapılır:
 *    yama araması (gradyan inişi) + foto ağırlıklı yoğunlaştırma ile ileri ve geri iki alan,
 *    tutarlılık (occlusion) denetimi, renk kılavuzlu doldurma.
 *  - Her çıkış karesinde iki alan ağ olarak ara ana sıçratılır, sonra tam çözünürlükte
 *    yalnızca görünür taraftan örneklenir.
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

    /** Halkadaki bir kare: tam görüntü + luma piramidi + önceki kareyle arasındaki hareket verisi. */
    private class Slot(var full: Tex) {
        var luma: Array<Tex>? = null
        var fc: Tex? = null          // bu kare -> önceki kare alanı
        var fp: Tex? = null          // önceki kare -> bu kare alanı
        var overlay: Tex? = null     // sabit yazı/logo sayacı
        var rel: Tex? = null         // çiftin tutarlılık (R, G) ve fotometrik hata (B, A) haritası
        var maskedPrev: Tex? = null  // çiftin analiz görüntüleri (A = 0: sabit yazı)
        var maskedCurr: Tex? = null
        var maskedFbo = 0            // maskedPrev + maskedCurr (iki hedefli)
        var globalMv: Tex? = null    // 1x1 kamera hareketi
        var stat: Tex? = null
        var seq = -1L       // -1 = boş
        var timeNs = 0L
        var motionFromSeq = -1L
    }

    /** İki renk ekli çerçeve arabelleği (vektör + güven/ağırlık aynı geçişte yazılır). */
    private class DualTarget(val fbo: Int, val first: Tex, val second: Tex)

    private val slots = ArrayList<Slot>()
    private var frameSeq = 0L
    // Hareket analizi geçici dokuları. Seviye dizileri [0] = tam analiz boyu, [1] = 1/2, [2] = 1/4
    private var gradPrev: Array<Tex>? = null
    private var gradCurr: Array<Tex>? = null
    private var patchSeed: Array<Tex>? = null            // yama vektörleri, 1. geçiş
    private var patchFlow: Array<Tex>? = null            // yama vektörleri, yayılım sonrası
    private var denseCoarse: Array<Tex>? = null          // 1/2 ve 1/4 seviyenin yoğun alanı
    private var rawFlow: Array<Tex>? = null              // [0] Fc, [1] Fp (doldurma öncesi)
    private var fillTargets: Array<DualTarget>? = null   // doldurma için gidip gelen iki hedef
    // Çıkış geçişleri
    private var splats: Array<DualTarget>? = null        // [0] sonraki kareden, [1] önceki kareden
    private var splatDepth = 0
    private var projected: DualTarget? = null            // ara ana yansıtılmış alan
    private var smoothed: DualTarget? = null             // medyanla temizlenmiş alan
    private var maskedPrevLevels: Array<Tex>? = null     // 1. ve 2. piramit seviyesi
    private var maskedCurrLevels: Array<Tex>? = null
    private var globalCost: Tex? = null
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
    private var progGradient = 0
    private var progSearch = 0
    private var progDensify = 0
    private var progRegularize = 0
    private var progCheck = 0
    private var progFill = 0
    private var progOverlay = 0
    private var progOverlayApply = 0
    private var progSplat = 0
    private var progProject = 0
    private var progSmooth = 0
    private var progStat = 0
    private var progInterpolate = 0
    private var progGlobalCost = 0
    private var progGlobalPick = 0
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
        initialSurfaceH: Int
    ) {
        settings = initialSettings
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
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!EGL14.eglChooseConfig(eglDisplay, configAttribs, 0, configs, 0, 1, numConfigs, 0) ||
                numConfigs[0] == null
            ) {
                failToPassThrough("GLES 3.0 config yok")
                return false
            }
            val eglConfig = configs[0]!!

            val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
            eglContext = EGL14.eglCreateContext(eglDisplay, eglConfig, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            if (eglContext == EGL14.EGL_NO_CONTEXT) {
                failToPassThrough("EGL context oluşturulamadı")
                return false
            }

            val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
            eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, outputSurface, surfaceAttribs, 0)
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
            Log.d(tag, "MEMC GL ready: gpu=$renderer class=${profiler.gpuClass} halfFloat=$supportsHalfFloatFbo")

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
            progGradient = buildProgram(MemcShaders.VERTEX, MemcShaders.GRADIENT)
            progSearch = buildProgram(MemcShaders.VERTEX, MemcShaders.SEARCH)
            progDensify = buildProgram(MemcShaders.VERTEX, MemcShaders.DENSIFY)
            progRegularize = buildProgram(MemcShaders.VERTEX, MemcShaders.REGULARIZE)
            progCheck = buildProgram(MemcShaders.VERTEX, MemcShaders.CHECK)
            progFill = buildProgram(MemcShaders.VERTEX, MemcShaders.FILL)
            progSplat = buildProgram(MemcShaders.SPLAT_VERTEX, MemcShaders.SPLAT)
            progOverlay = buildProgram(MemcShaders.VERTEX, MemcShaders.OVERLAY)
            progOverlayApply = buildProgram(MemcShaders.VERTEX, MemcShaders.OVERLAY_APPLY)
            progProject = buildProgram(MemcShaders.VERTEX, MemcShaders.PROJECT)
            progSmooth = buildProgram(MemcShaders.VERTEX, MemcShaders.SMOOTH)
            progStat = buildProgram(MemcShaders.VERTEX, MemcShaders.STAT)
            progInterpolate = buildProgram(MemcShaders.VERTEX, MemcShaders.INTERPOLATE)
            progGlobalCost = buildProgram(MemcShaders.VERTEX, MemcShaders.GLOBAL_COST)
            progGlobalPick = buildProgram(MemcShaders.VERTEX, MemcShaders.GLOBAL_PICK)

            if (motionPrograms().any { it == 0 } || progBlit == 0) {
                forcePassThrough = true
                fallbackReason = "Shader derlenemedi (pass-through)"
                Log.w(tag, "MEMC shader compilation fell back to pass-through")
            } else {
                bindSamplers(progBlit, "uTex")
                bindSamplers(progLuma, "uTex")
                bindSamplers(progGlobalCost, "uPrev", "uCurr")
                bindSamplers(progGlobalPick, "uCost")
                bindSamplers(progOverlay, "uPrev", "uCurr", "uState", "uGlobal")
                bindSamplers(progOverlayApply, "uPrev", "uCurr", "uState")
                bindSamplers(progGradient, "uTex")
                bindSamplers(progSearch, "uA", "uGrad", "uR", "uInit", "uTemporal", "uGlobal")
                bindSamplers(progDensify, "uPatch", "uA", "uR")
                bindSamplers(progRegularize, "uMv", "uGuide")
                bindSamplers(progCheck, "uPrev", "uCurr", "uFc", "uFp")
                bindSamplers(progFill, "uMv", "uRel", "uGuide", "uGlobal")
                bindSamplers(progSplat, "uFlow", "uRel")
                bindSamplers(progStat, "uPrev", "uCurr", "uMv", "uMask")
                bindSamplers(
                    progProject, "uPrev", "uCurr", "uFc", "uFp", "uGlobal", "uStat",
                    "uSplatC", "uSplatCq", "uSplatP", "uSplatPq"
                )
                bindSamplers(progSmooth, "uMv", "uWeight")
                bindSamplers(progInterpolate, "uPrevFull", "uCurrFull", "uMv", "uWeight", "uOverlay")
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
            // Dolgulu dekoder tamponunda (ör. 1080p için 1088 satır) görüntü yumuşamasın
            MemcCrop.removeShrink(stMatrix, videoW, videoH)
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
        if (prev != null && prev !== slot) estimateMotion(prev, slot)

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
            // İlk seviye: büyük küçültme oranı için birden çok örnek; sonrakiler tam 2x2 kutu
            val taps = if (i == 0) ((src.w / level.w + 1) / 2).coerceIn(1, 4) else 1
            downsample(src, level, fromRgb = i == 0, taps = taps)
            src = level
        }
    }

    private fun setTexel(program: Int, level: Tex) {
        GLES30.glUniform2f(loc(program, "uTexel"), 1f / level.w, 1f / level.h)
    }

    private fun setHalfFloat(program: Int) {
        GLES30.glUniform1i(loc(program, "uHalfFloat"), if (supportsHalfFloatFbo) 1 else 0)
    }

    private fun downsample(src: Tex, dst: Tex, fromRgb: Boolean, taps: Int) {
        bindTarget(dst)
        GLES30.glUseProgram(progLuma)
        GLES30.glUniform2f(loc(progLuma, "uDstTexel"), 1f / dst.w, 1f / dst.h)
        GLES30.glUniform1i(loc(progLuma, "uTaps"), taps)
        GLES30.glUniform1i(loc(progLuma, "uFromRgb"), if (fromRgb) 1 else 0)
        bindTex2D(0, src.id)
        drawQuad()
    }

    private fun estimateMotion(prev: Slot, curr: Slot) {
        val a = prev.luma ?: return
        val b = curr.luma ?: return
        val gPrev = gradPrev ?: return
        val gCurr = gradCurr ?: return
        val raw = rawFlow ?: return
        val fill = fillTargets ?: return
        val pmLevels = maskedPrevLevels ?: return
        val cmLevels = maskedCurrLevels ?: return
        val gCost = globalCost ?: return
        val global = curr.globalMv ?: return
        val overlay = curr.overlay ?: return
        val maskedPrev = curr.maskedPrev ?: return
        val maskedCurr = curr.maskedCurr ?: return
        val outFc = curr.fc ?: return
        val outFp = curr.fp ?: return
        val rel = curr.rel ?: return
        val stat = curr.stat ?: return
        val hasPrevMotion = prev.motionFromSeq >= 0L
        val prevOverlay = if (hasPrevMotion) prev.overlay else null

        // 1) Genel (kamera) hareketi
        bindTarget(gCost)
        GLES30.glUseProgram(progGlobalCost)
        setTexel(progGlobalCost, b[1])
        bindTex2D(0, a[1].id)
        bindTex2D(1, b[1].id)
        drawQuad()
        bindTarget(global)
        GLES30.glUseProgram(progGlobalPick)
        setTexel(progGlobalPick, b[1])
        setHalfFloat(progGlobalPick)
        bindTex2D(0, gCost.id)
        drawQuad()

        // 2) Sabit yazı/logo katmanı ve ondan arındırılmış analiz görüntüleri
        bindTarget(overlay)
        GLES30.glUseProgram(progOverlay)
        setTexel(progOverlay, b[0])
        setHalfFloat(progOverlay)
        GLES30.glUniform1i(loc(progOverlay, "uHasState"), if (prevOverlay != null) 1 else 0)
        bindTex2D(0, a[0].id)
        bindTex2D(1, b[0].id)
        bindTex2D(2, prevOverlay?.id ?: 0)
        bindTex2D(3, global.id)
        drawQuad()

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, curr.maskedFbo)
        GLES30.glViewport(0, 0, maskedPrev.w, maskedPrev.h)
        GLES30.glUseProgram(progOverlayApply)
        setTexel(progOverlayApply, b[0])
        bindTex2D(0, a[0].id)
        bindTex2D(1, b[0].id)
        bindTex2D(2, overlay.id)
        drawQuad()

        val pm = arrayOf(maskedPrev, pmLevels[0], pmLevels[1])
        val cm = arrayOf(maskedCurr, cmLevels[0], cmLevels[1])
        for (levels in arrayOf(pm, cm)) {
            downsample(levels[0], levels[1], fromRgb = false, taps = 1)
            downsample(levels[1], levels[2], fromRgb = false, taps = 1)
        }
        for (l in 0 until LEVELS) {
            gradient(pm[l], gPrev[l])
            gradient(cm[l], gCurr[l])
        }

        // 3) İki yönlü yoğun alan, kabadan inceye (d = 0: Fc, d = 1: Fp)
        for (d in 0..1) {
            val anchor = if (d == 0) cm else pm
            val reference = if (d == 0) pm else cm
            val grad = if (d == 0) gCurr else gPrev
            val temporal = if (!hasPrevMotion) null else if (d == 0) prev.fc else prev.fp
            estimateFlow(anchor, grad, reference, temporal, global, if (d == 0) 1f else -1f, fill[0].first)
            regularize(fill[0].first, raw[d], anchor[0], 1f)
        }

        // 4) İleri-geri tutarlılık: kapanan/açılan alanlar
        bindTarget(rel)
        GLES30.glUseProgram(progCheck)
        setTexel(progCheck, b[0])
        setHalfFloat(progCheck)
        bindTex2D(0, maskedPrev.id)
        bindTex2D(1, maskedCurr.id)
        bindTex2D(2, raw[0].id)
        bindTex2D(3, raw[1].id)
        drawQuad()

        // 5) Güvenilmez vektörleri aynı renkteki komşulardan doldur (geniş adımdan dara)
        for (d in 0..1) {
            val guide = if (d == 0) maskedCurr else maskedPrev
            val channelX = if (d == 0) 1f else 0f
            val sign = if (d == 0) 1f else -1f
            var mv = raw[d]
            var conf = rel
            for ((i, step) in FILL_STEPS.withIndex()) {
                if (i == FILL_STEPS.lastIndex) {
                    bindTarget(if (d == 0) outFc else outFp)
                } else {
                    val target = fill[i % 2]
                    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, target.fbo)
                    GLES30.glViewport(0, 0, target.first.w, target.first.h)
                }
                fillPass(mv, conf, guide, global, step, channelX, sign, b[0])
                if (i < FILL_STEPS.lastIndex) {
                    mv = fill[i % 2].first
                    conf = fill[i % 2].second
                }
            }
        }

        // 6) Sahne kesmesi ve sabit yazı istatistiği
        bindTarget(stat)
        GLES30.glUseProgram(progStat)
        setTexel(progStat, b[1])
        setHalfFloat(progStat)
        bindTex2D(0, pm[1].id)
        bindTex2D(1, cm[1].id)
        bindTex2D(2, outFc.id)
        bindTex2D(3, maskedCurr.id)
        drawQuad()
        bindTex2D(0, stat.id)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)

        curr.motionFromSeq = prev.seq
    }

    private fun gradient(src: Tex, dst: Tex) {
        bindTarget(dst)
        GLES30.glUseProgram(progGradient)
        setTexel(progGradient, src)
        bindTex2D(0, src.id)
        drawQuad()
    }

    /** Tek yönlü yoğun hareket alanı: her seviyede yama araması, yayılım ve yoğunlaştırma. */
    private fun estimateFlow(
        anchor: Array<Tex>,
        grad: Array<Tex>,
        reference: Array<Tex>,
        temporal: Tex?,
        global: Tex,
        globalSign: Float,
        out: Tex
    ) {
        val seed = patchSeed ?: return
        val flow = patchFlow ?: return
        val dense = denseCoarse ?: return

        fun search(target: Tex, level: Int, stage: Int, init: Tex?) {
            bindTarget(target)
            GLES30.glUseProgram(progSearch)
            setTexel(progSearch, anchor[level])
            setHalfFloat(progSearch)
            GLES30.glUniform2f(loc(progSearch, "uPatchTexel"), 1f / target.w, 1f / target.h)
            GLES30.glUniform1f(loc(progSearch, "uGlobalSign"), globalSign)
            GLES30.glUniform1i(loc(progSearch, "uStage"), stage)
            // Kurtarma araması yalnız en küçük analiz boyunda: orada hızlı küçük nesne kaba seviyede kaybolur
            val rescue = stage == 1 && level == 1 && maxOf(meW, meH) <= RESCUE_MAX_SIZE
            GLES30.glUniform1i(loc(progSearch, "uRescue"), if (rescue) 1 else 0)
            GLES30.glUniform1i(loc(progSearch, "uHasTemporal"), if (temporal != null) 1 else 0)
            GLES30.glUniform1i(loc(progSearch, "uIters"), if (stage == 2) SEARCH_ITERS_REFINE else SEARCH_ITERS)
            bindTex2D(0, anchor[level].id)
            bindTex2D(1, grad[level].id)
            bindTex2D(2, reference[level].id)
            bindTex2D(3, init?.id ?: 0)
            bindTex2D(4, temporal?.id ?: 0)
            bindTex2D(5, global.id)
            drawQuad()
        }

        for (level in LEVELS - 1 downTo 0) {
            val coarser = if (level == LEVELS - 1) null else dense[level]
            search(seed[level], level, if (coarser == null) 0 else 1, coarser)
            search(flow[level], level, 2, seed[level])
            bindTarget(if (level == 0) out else dense[level - 1])
            GLES30.glUseProgram(progDensify)
            setTexel(progDensify, anchor[level])
            setHalfFloat(progDensify)
            bindTex2D(0, flow[level].id)
            bindTex2D(1, anchor[level].id)
            bindTex2D(2, reference[level].id)
            drawQuad()
        }
    }

    private fun regularize(src: Tex, dst: Tex, guide: Tex, step: Float) {
        bindTarget(dst)
        GLES30.glUseProgram(progRegularize)
        setTexel(progRegularize, guide)
        setHalfFloat(progRegularize)
        GLES30.glUniform1f(loc(progRegularize, "uStep"), step)
        bindTex2D(0, src.id)
        bindTex2D(1, guide.id)
        drawQuad()
    }

    private fun fillPass(
        mv: Tex, conf: Tex, guide: Tex, global: Tex, step: Float, channelX: Float, globalSign: Float, texelLevel: Tex
    ) {
        GLES30.glUseProgram(progFill)
        setTexel(progFill, texelLevel)
        setHalfFloat(progFill)
        GLES30.glUniform1f(loc(progFill, "uStep"), step)
        GLES30.glUniform4f(loc(progFill, "uChannel"), channelX, 1f - channelX, 0f, 0f)
        GLES30.glUniform1f(loc(progFill, "uGlobalSign"), globalSign)
        bindTex2D(0, mv.id)
        bindTex2D(1, conf.id)
        bindTex2D(2, guide.id)
        bindTex2D(3, global.id)
        drawQuad()
    }

    /**
     * Bir alanı t anına sıçratır: yarı sıklıkta ızgara, satır başına bir üçgen şeridi olarak
     * (köşe tamponu olmadan, gl_VertexID ile) derinlik testli çizilir.
     */
    private fun splat(target: DualTarget, flow: Tex, rel: Tex, fromCurr: Boolean, t: Float) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, target.fbo)
        GLES30.glViewport(0, 0, target.first.w, target.first.h)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LESS)
        GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glUseProgram(progSplat)
        setHalfFloat(progSplat)
        val gridW = flow.w / 2
        val gridH = flow.h / 2
        GLES30.glUniform2i(loc(progSplat, "uGrid"), gridW, gridH)
        GLES30.glUniform1f(loc(progSplat, "uScale"), if (fromCurr) 1f - t else t)
        GLES30.glUniform1f(loc(progSplat, "uSign"), if (fromCurr) 1f else -1f)
        GLES30.glUniform4f(loc(progSplat, "uChannel"), if (fromCurr) 1f else 0f, if (fromCurr) 0f else 1f, 0f, 0f)
        GLES30.glUniform4f(loc(progSplat, "uErrChannel"), 0f, 0f, if (fromCurr) 1f else 0f, if (fromCurr) 0f else 1f)
        bindTex2D(0, flow.id)
        bindTex2D(1, rel.id)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, gridW * 2, gridH - 1)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
    }

    /** Hareket alanlarını t anına yansıtır ve temizler (küçük çözünürlük, her çıkış karesi). */
    private fun projectMotion(b: Slot, t: Float): DualTarget? {
        val first = projected ?: return null
        val second = smoothed ?: return null
        val targets = splats ?: return null
        val maskedPrev = b.maskedPrev ?: return null
        val maskedCurr = b.maskedCurr ?: return null
        val fc = b.fc ?: return null
        val fp = b.fp ?: return null
        val rel = b.rel ?: return null
        val global = b.globalMv ?: return null
        val stat = b.stat ?: return null

        splat(targets[0], fc, rel, fromCurr = true, t = t)
        splat(targets[1], fp, rel, fromCurr = false, t = t)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, first.fbo)
        GLES30.glViewport(0, 0, first.first.w, first.first.h)
        GLES30.glUseProgram(progProject)
        GLES30.glUniform2f(loc(progProject, "uTexel"), 1f / meW, 1f / meH)
        GLES30.glUniform1f(loc(progProject, "uT"), t)
        setHalfFloat(progProject)
        bindTex2D(0, maskedPrev.id)
        bindTex2D(1, maskedCurr.id)
        bindTex2D(2, fc.id)
        bindTex2D(3, fp.id)
        bindTex2D(4, global.id)
        bindTex2D(5, stat.id)
        bindTex2D(6, targets[0].first.id)
        bindTex2D(7, targets[0].second.id)
        bindTex2D(8, targets[1].first.id)
        bindTex2D(9, targets[1].second.id)
        drawQuad()

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, second.fbo)
        GLES30.glViewport(0, 0, second.first.w, second.first.h)
        GLES30.glUseProgram(progSmooth)
        GLES30.glUniform2f(loc(progSmooth, "uTexel"), 1f / meW, 1f / meH)
        setHalfFloat(progSmooth)
        bindTex2D(0, first.first.id)
        bindTex2D(1, first.second.id)
        drawQuad()
        return second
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
        val overlayLuma = b.maskedCurr ?: return
        if (alreadyShown(a.seq, b.seq, t)) return
        val field = projectMotion(b, t) ?: return
        bindScreen()
        GLES30.glUseProgram(progInterpolate)
        GLES30.glUniform1f(loc(progInterpolate, "uT"), t)
        GLES30.glUniform2f(loc(progInterpolate, "uFullSize"), b.full.w.toFloat(), b.full.h.toFloat())
        GLES30.glUniform1i(loc(progInterpolate, "uSharp"), if (currentProfile().sharpSampling) 1 else 0)
        setHalfFloat(progInterpolate)
        uploadColorFilterUniforms(loc(progInterpolate, "uColorA"), loc(progInterpolate, "uColorB"))
        bindTex2D(0, a.full.id)
        bindTex2D(1, b.full.id)
        bindTex2D(2, field.first.id)
        bindTex2D(3, field.second.id)
        bindTex2D(4, overlayLuma.id)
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

    private fun createTex(w: Int, h: Int, halfFloat: Boolean = false, mipmap: Boolean = false): Tex {
        val arr = IntArray(1)
        GLES30.glGenTextures(1, arr, 0)
        val id = arr[0]
        bindTex2D(0, id)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0,
            if (halfFloat) GLES30.GL_RGBA16F else GLES30.GL_RGBA8,
            w, h, 0, GLES30.GL_RGBA,
            if (halfFloat) GLES30.GL_HALF_FLOAT else GLES30.GL_UNSIGNED_BYTE,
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

    /** İki dokuyu aynı çerçeve arabelleğine bağlar (ES 3.0 çoklu render hedefi). */
    private fun createDualFbo(first: Tex, second: Tex): Int {
        val arr = IntArray(1)
        GLES30.glGenFramebuffers(1, arr, 0)
        val fbo = arr[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, first.id, 0
        )
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT1, GLES30.GL_TEXTURE_2D, second.id, 0
        )
        GLES30.glDrawBuffers(2, intArrayOf(GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_COLOR_ATTACHMENT1), 0)
        if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            GLES30.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
            throw IllegalStateException("Çift hedefli FBO tamamlanamadı")
        }
        return fbo
    }

    /** Sıçratma hedeflerinin paylaştığı derinlik arabelleği. */
    private fun createDepth(w: Int, h: Int, targets: Array<DualTarget>): Int {
        val arr = IntArray(1)
        GLES30.glGenRenderbuffers(1, arr, 0)
        val id = arr[0]
        GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, id)
        GLES30.glRenderbufferStorage(GLES30.GL_RENDERBUFFER, GLES30.GL_DEPTH_COMPONENT16, w, h)
        for (t in targets) {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, t.fbo)
            GLES30.glFramebufferRenderbuffer(
                GLES30.GL_FRAMEBUFFER, GLES30.GL_DEPTH_ATTACHMENT, GLES30.GL_RENDERBUFFER, id
            )
            if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) {
                GLES30.glDeleteRenderbuffers(1, intArrayOf(id), 0)
                throw IllegalStateException("Derinlikli FBO tamamlanamadı")
            }
        }
        return id
    }

    private fun createDualTarget(w: Int, h: Int): DualTarget {
        val first = createMvTex(w, h)
        val second = createTex(w, h)
        return DualTarget(createDualFbo(first, second), first, second)
    }

    private fun ensureResources(w: Int, h: Int, ringSize: Int, profile: MemcTierProfile): Boolean {
        return try {
            val old = slots.firstOrNull()?.full
            if (old == null || old.w != w || old.h != h) {
                deleteFrameResources()
            }
            while (slots.size < ringSize) slots.add(Slot(createTex(w, h)))

            // Kademeler 2'şer küçüldüğü için kenarlar 8'in katı olmalı
            val long = profile.motionLongSide
            val mw = ((if (w >= h) long else long * w / h) / 8 * 8).coerceAtLeast(64)
            val mh = ((if (w >= h) long * h / w else long) / 8 * 8).coerceAtLeast(64)
            if (mw != meW || mh != meH) {
                deleteMotionResources()
                meW = mw
                meH = mh
            }
            activeMvDivisor = (max(w, h).toFloat() / max(mw, mh)).roundToInt().coerceAtLeast(1)

            // İlk MV dokusu yarım-float desteğini de sınar; bu yüzden en başta oluşturulur
            if (rawFlow == null) rawFlow = arrayOf(createMvTex(meW, meH), createMvTex(meW, meH))
            if (patchSeed == null) patchSeed = Array(LEVELS) { createMvTex(patchCount(meW, it), patchCount(meH, it)) }
            if (patchFlow == null) patchFlow = Array(LEVELS) { createMvTex(patchCount(meW, it), patchCount(meH, it)) }
            if (denseCoarse == null) denseCoarse = arrayOf(createMvTex(meW / 2, meH / 2), createMvTex(meW / 4, meH / 4))
            if (gradPrev == null) gradPrev = Array(LEVELS) { createTex(meW shr it, meH shr it) }
            if (gradCurr == null) gradCurr = Array(LEVELS) { createTex(meW shr it, meH shr it) }
            if (fillTargets == null) fillTargets = arrayOf(createDualTarget(meW, meH), createDualTarget(meW, meH))
            if (splats == null) {
                splats = arrayOf(createDualTarget(meW, meH), createDualTarget(meW, meH))
                splatDepth = createDepth(meW, meH, splats!!)
            }
            if (projected == null) projected = createDualTarget(meW, meH)
            if (smoothed == null) smoothed = createDualTarget(meW, meH)
            if (maskedPrevLevels == null) {
                maskedPrevLevels = arrayOf(createTex(meW / 2, meH / 2), createTex(meW / 4, meH / 4))
            }
            if (maskedCurrLevels == null) {
                maskedCurrLevels = arrayOf(createTex(meW / 2, meH / 2), createTex(meW / 4, meH / 4))
            }
            if (globalCost == null) globalCost = createTex(GLOBAL_GRID, GLOBAL_GRID)
            for (s in slots) {
                if (s.fc == null) {
                    s.fc = createMvTex(meW, meH)
                    s.fp = createMvTex(meW, meH)
                    s.luma = arrayOf(createTex(meW, meH), createTex(meW / 2, meH / 2), createTex(meW / 4, meH / 4))
                    s.overlay = createTex(meW, meH)
                    s.rel = createTex(meW, meH)
                    val maskedPrev = createTex(meW, meH)
                    val maskedCurr = createTex(meW, meH)
                    s.maskedPrev = maskedPrev
                    s.maskedCurr = maskedCurr
                    s.maskedFbo = createDualFbo(maskedPrev, maskedCurr)
                    s.globalMv = createMvTex(1, 1)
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

    private fun deleteDualTarget(t: DualTarget?) {
        if (t == null) return
        GLES30.glDeleteFramebuffers(1, intArrayOf(t.fbo), 0)
        deleteTex(t.first)
        deleteTex(t.second)
    }

    private fun deleteMotionResources() {
        rawFlow?.forEach { deleteTex(it) }; rawFlow = null
        patchSeed?.forEach { deleteTex(it) }; patchSeed = null
        patchFlow?.forEach { deleteTex(it) }; patchFlow = null
        denseCoarse?.forEach { deleteTex(it) }; denseCoarse = null
        gradPrev?.forEach { deleteTex(it) }; gradPrev = null
        gradCurr?.forEach { deleteTex(it) }; gradCurr = null
        fillTargets?.forEach { deleteDualTarget(it) }; fillTargets = null
        splats?.forEach { deleteDualTarget(it) }; splats = null
        if (splatDepth != 0) GLES30.glDeleteRenderbuffers(1, intArrayOf(splatDepth), 0)
        splatDepth = 0
        deleteDualTarget(projected); projected = null
        deleteDualTarget(smoothed); smoothed = null
        maskedPrevLevels?.forEach { deleteTex(it) }; maskedPrevLevels = null
        maskedCurrLevels?.forEach { deleteTex(it) }; maskedCurrLevels = null
        deleteTex(globalCost); globalCost = null
        for (s in slots) {
            deleteTex(s.fc); s.fc = null
            deleteTex(s.fp); s.fp = null
            deleteTex(s.overlay); s.overlay = null
            deleteTex(s.rel); s.rel = null
            if (s.maskedFbo != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(s.maskedFbo), 0)
            s.maskedFbo = 0
            deleteTex(s.maskedPrev); s.maskedPrev = null
            deleteTex(s.maskedCurr); s.maskedCurr = null
            deleteTex(s.globalMv); s.globalMv = null
            deleteTex(s.stat); s.stat = null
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
            (listOf(progCopyOes, progBlit) + motionPrograms())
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

    /** Enterpolasyon için gereken tüm programlar (biri derlenmezse pass-through). */
    private fun motionPrograms(): List<Int> = listOf(
        progLuma, progGradient, progSearch, progDensify, progRegularize, progCheck, progFill, progOverlay, progOverlayApply,
        progSplat, progProject, progSmooth, progStat, progInterpolate, progGlobalCost, progGlobalPick
    )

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
        const val GLOBAL_GRID = 33 // MemcShaders.GLOBAL_COST / GLOBAL_PICK ile aynı olmalı
        const val LEVELS = 3         // hareket analizi piramidi
        const val RESCUE_MAX_SIZE = 336
        const val SEARCH_ITERS = 4   // yama başına gradyan inişi adımı
        const val SEARCH_ITERS_REFINE = 3
        val FILL_STEPS = floatArrayOf(14f, 6f, 2f)

        /** Bir seviyedeki yama sayısı: 4 pikselde bir, 8x8'lik yama. */
        fun patchCount(size: Int, level: Int): Int = ((size shr level) + 3) / 4
    }
}
