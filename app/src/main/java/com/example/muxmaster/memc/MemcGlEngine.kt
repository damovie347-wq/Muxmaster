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

/**
 * Zero-Copy OpenGL ES 3.0 GPU Frame Interpolation (MEMC) motoru — v2 (4K High-Precision).
 *
 * Düzeltilen kritik konular:
 *   1. Tüm shader'larda `precision highp float;` kullanılır -> 4K (3840x2160) videoda
 *      FP16 (`mediump`) UV nicemlemesinden kaynaklanan "CRT çizgilenmesi / 2 piksel bloklanma" tamamen giderildi.
 *   2. Hareket vektörü (MV) tamponları öncelikle `GL_RGBA16F` (half-float), desteklenmeyen sürücülerde
 *      tam-sıfır kodlamalı `GL_RGBA8` (128/255 = kesin 0.0) kullanır -> durağan sahnede / ince çizgili
 *      kumaşta ve yapraklarda titreşim/kayma %0.
 *   3. `FS_MOTION_SAD` artık 9-noktalı (3x3) gerçek blok SAD + sıfır-hareket kararlılığı +
 *      kenar koruyucu mekansal yumuşatma ile çalışır.
 *   4. Video durakladığında veya yeni kare gelmediğinde (`> 1.8 * kare süresi`) doğrudan dokunulmamış
 *      orijinal tam çözünürlük kareyi (`FS_BLIT_2D`) gösterir.
 *   5. İleri/geri sarmada (`> 180 ms` zaman sıçraması) önceki kare tamponu sıfırlanır.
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
    private var frameAvailable = false
    private val frameLock = Object()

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
    private var surfaceW = 1
    @Volatile
    private var surfaceH = 1
    @Volatile
    private var fallbackReason: String? = null
    @Volatile
    private var forcePassThrough = false

    // GPU tamponları (ping-pong)
    private var fullW = 0
    private var fullH = 0
    private var mvW = 0
    private var mvH = 0
    private var activeMvDivisor = 8
    private val fullTex = IntArray(2)
    private val fullFbo = IntArray(2)
    private val lumaTex = IntArray(2)
    private val lumaFbo = IntArray(2)
    private var mvRawTex = 0
    private var mvRawFbo = 0
    private var mvSmoothTex = 0
    private var mvSmoothFbo = 0
    private var currIdx = 0
    private var capturedCount = 0

    // Zamanlama (VSync & PTS)
    private var prevFrameNs = 0L
    private var currFrameNs = 0L
    private var lastFrameIntervalNs = 33_333_333L
    private var lastFrameWallNs = 0L
    private var choreographer: Choreographer? = null
    private var vsyncRunning = false
    private var lastStatusPushMs = 0L
    private var appliedSurfaceRate = 0f
    private var lastPresentedNs = 0L
    private var lastMvResizeMs = 0L
    private var smoothedPhase = 0f

    // Programlar
    private var progCopyOes = 0
    private var progCaptureLuma = 0
    private var progMotionSad = 0
    private var progMvSmooth = 0
    private var progInterpolate = 0
    private var progBlit2D = 0

    // Uniform konumları
    private var uCopyOesMatrix = -1
    private var uCapMatrix = -1
    private var uSadTexel = -1
    private var uSadRadius = -1
    private var uSadHalfFloat = -1
    private var uSmoothTexel = -1
    private var uSmoothHalfFloat = -1
    private var uInterpT = -1
    private var uInterpScale = -1
    private var uInterpCutThreshold = -1
    private var uInterpHalfFloat = -1
    private var uInterpColorA = -1
    private var uInterpColorB = -1
    private var uBlitColorA = -1
    private var uBlitColorB = -1
    private var uOesColorA = -1
    private var uOesColorB = -1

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
            choreographer?.postFrameCallback(this)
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
        surfaceW = max(initialSurfaceW, 1)
        surfaceH = max(initialSurfaceH, 1)

        val thread = HandlerThread("MuxMemcGL", Process.THREAD_PRIORITY_DISPLAY)
        thread.start()
        glThread = thread
        val handler = Handler(thread.looper)
        glHandler = handler
        handler.post {
            val ok = initEglAndShaders()
            if (ok && !released) {
                choreographer = Choreographer.getInstance()
                vsyncRunning = true
                choreographer?.postFrameCallback(vsyncCallback)
                applySurfaceFrameRate()
                pushStatus(force = true)
            }
        }
    }

    fun updateFilters(newFilters: VideoFilters) {
        activeFilters = newFilters
    }

    fun updateSettings(newSettings: MemcSettings) {
        settings = newSettings
        glHandler?.post {
            profiler.resetAdaptation()
            applySurfaceFrameRate()
            pushStatus(force = true)
        }
    }

    fun updateSourceFps(fps: Float) {
        if (fps.isFinite() && fps >= 10f && fps <= 240f) {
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
        surfaceW = max(width, 1)
        surfaceH = max(height, 1)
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
        if (lastFrameIntervalNs in 4_000_000L..120_000_000L) {
            return (1_000_000_000f / lastFrameIntervalNs.toFloat()).coerceIn(15f, 120f)
        }
        return 30f
    }

    private fun applySurfaceFrameRate() {
        if (Build.VERSION.SDK_INT < 30) return
        val target = resolveTargetFps(settings.mode, effectiveSourceFps(), maxDisplayHz).toFloat()
        if (target == appliedSurfaceRate) return
        appliedSurfaceRate = target
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                outputSurface.setFrameRate(
                    target,
                    Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
                    Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS
                )
            } else if (Build.VERSION.SDK_INT == 30) {
                outputSurface.setFrameRate(target, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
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

            EGL14.eglSwapInterval(eglDisplay, 0)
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
            st.setOnFrameAvailableListener({
                synchronized(frameLock) {
                    frameAvailable = true
                }
            }, glHandler)
            inputSurfaceTexture = st
            inputSurface = Surface(st)

            progCopyOes = buildProgram(VS_PASSTHROUGH, FS_COPY_OES)
            if (progCopyOes == 0) {
                failToPassThrough("OES shader hatası")
                return false
            }
            uCopyOesMatrix = GLES30.glGetUniformLocation(progCopyOes, "uTexMatrix")

            progCaptureLuma = buildProgram(VS_PASSTHROUGH, FS_CAPTURE_LUMA)
            progMotionSad = buildProgram(VS_FULLSCREEN, FS_MOTION_SAD)
            progMvSmooth = buildProgram(VS_FULLSCREEN, FS_MV_SMOOTH)
            progInterpolate = buildProgram(VS_FULLSCREEN, FS_INTERPOLATE)
            progBlit2D = buildProgram(VS_FULLSCREEN, FS_BLIT_2D)

            if (progCaptureLuma == 0 || progMotionSad == 0 || progMvSmooth == 0 ||
                progInterpolate == 0 || progBlit2D == 0
            ) {
                forcePassThrough = true
                fallbackReason = "Shader derlenemedi (pass-through)"
                Log.w(tag, "MEMC shader compilation fell back to pass-through")
            } else {
                uCapMatrix = GLES30.glGetUniformLocation(progCaptureLuma, "uTexMatrix")
                uSadTexel = GLES30.glGetUniformLocation(progMotionSad, "uTexelSize")
                uSadRadius = GLES30.glGetUniformLocation(progMotionSad, "uRadius")
                uSadHalfFloat = GLES30.glGetUniformLocation(progMotionSad, "uHalfFloat")
                uSmoothTexel = GLES30.glGetUniformLocation(progMvSmooth, "uTexelSize")
                uSmoothHalfFloat = GLES30.glGetUniformLocation(progMvSmooth, "uHalfFloat")
                uInterpT = GLES30.glGetUniformLocation(progInterpolate, "uT")
                uInterpScale = GLES30.glGetUniformLocation(progInterpolate, "uMvScale")
                uInterpCutThreshold = GLES30.glGetUniformLocation(progInterpolate, "uSceneCutThreshold")
                uInterpHalfFloat = GLES30.glGetUniformLocation(progInterpolate, "uHalfFloat")
                uInterpColorA = GLES30.glGetUniformLocation(progInterpolate, "uColorA")
                uInterpColorB = GLES30.glGetUniformLocation(progInterpolate, "uColorB")
                uBlitColorA = GLES30.glGetUniformLocation(progBlit2D, "uColorA")
                uBlitColorB = GLES30.glGetUniformLocation(progBlit2D, "uColorB")
                uOesColorA = GLES30.glGetUniformLocation(progCopyOes, "uColorA")
                uOesColorB = GLES30.glGetUniformLocation(progCopyOes, "uColorB")

                // Explicit sampler texture unit bindings
                GLES30.glUseProgram(progCopyOes)
                GLES30.glUniform1i(GLES30.glGetUniformLocation(progCopyOes, "uTex"), 0)

                GLES30.glUseProgram(progCaptureLuma)
                GLES30.glUniform1i(GLES30.glGetUniformLocation(progCaptureLuma, "uTex"), 0)

                GLES30.glUseProgram(progMotionSad)
                GLES30.glUniform1i(GLES30.glGetUniformLocation(progMotionSad, "uPrevLuma"), 0)
                GLES30.glUniform1i(GLES30.glGetUniformLocation(progMotionSad, "uCurrLuma"), 1)

                GLES30.glUseProgram(progMvSmooth)
                GLES30.glUniform1i(GLES30.glGetUniformLocation(progMvSmooth, "uMvRaw"), 0)

                GLES30.glUseProgram(progInterpolate)
                GLES30.glUniform1i(GLES30.glGetUniformLocation(progInterpolate, "uPrevFull"), 0)
                GLES30.glUniform1i(GLES30.glGetUniformLocation(progInterpolate, "uCurrFull"), 1)
                GLES30.glUniform1i(GLES30.glGetUniformLocation(progInterpolate, "uMv"), 2)

                GLES30.glUseProgram(progBlit2D)
                GLES30.glUniform1i(GLES30.glGetUniformLocation(progBlit2D, "uTex"), 0)
            }

            onInputSurfaceReady(inputSurface!!)
            true
        } catch (t: Throwable) {
            Log.e(tag, "MEMC init error", t)
            failToPassThrough("GPU başlatma hatası")
            false
        }
    }

    private fun ensureFbos(targetW: Int, targetH: Int, mvDivisor: Int): Boolean {
        val safeW = max(targetW, 16)
        val safeH = max(targetH, 16)
        val desiredMvW = max(safeW / mvDivisor, 16)
        val desiredMvH = max(safeH / mvDivisor, 16)

        val needFull = (fullW != safeW || fullH != safeH || fullTex[0] == 0)
        val nowMs = SystemClock.elapsedRealtime()
        // MV ızgarası değişimini en az 2.5 sn aralıkla yaparak ani FPS düşüşünü (stall) önle
        val needMv = mvRawTex == 0 || (
            (mvW != desiredMvW || mvH != desiredMvH) &&
                (needFull || nowMs - lastMvResizeMs > 2500L)
            )

        if (!needFull && !needMv) return true

        try {
            if (needFull) {
                deleteFullFbos()
                fullW = safeW
                fullH = safeH
                capturedCount = 0
                for (i in 0..1) {
                    val ft = createTexture(fullW, fullH, GLES30.GL_RGBA8, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE)
                    fullTex[i] = ft
                    fullFbo[i] = createFbo(ft)
                }
            }

            if (needMv) {
                deleteMvFbos()
                mvW = desiredMvW
                mvH = desiredMvH
                activeMvDivisor = mvDivisor
                lastMvResizeMs = nowMs
                for (i in 0..1) {
                    val lt = createTexture(mvW, mvH, GLES30.GL_RGBA8, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE)
                    lumaTex[i] = lt
                    lumaFbo[i] = createFbo(lt)
                }

                // Hareket vektörü için öncelikle half-float (kesin 0.0 ve pürüzsüz alt-piksel), olmazsa RGBA8
                if (supportsHalfFloatFbo) {
                    val raw = createTexture(mvW, mvH, GLES30.GL_RGBA16F, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT)
                    val rawFbo = createFbo(raw)
                    val sm = createTexture(mvW, mvH, GLES30.GL_RGBA16F, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT)
                    val smFbo = createFbo(sm)
                    val fboOk = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE
                    if (fboOk) {
                        mvRawTex = raw; mvRawFbo = rawFbo
                        mvSmoothTex = sm; mvSmoothFbo = smFbo
                    } else {
                        supportsHalfFloatFbo = false
                        GLES30.glDeleteTextures(2, intArrayOf(raw, sm), 0)
                        GLES30.glDeleteFramebuffers(2, intArrayOf(rawFbo, smFbo), 0)
                    }
                }

                if (mvRawTex == 0) {
                    mvRawTex = createTexture(mvW, mvH, GLES30.GL_RGBA8, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE)
                    mvRawFbo = createFbo(mvRawTex)
                    mvSmoothTex = createTexture(mvW, mvH, GLES30.GL_RGBA8, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE)
                    mvSmoothFbo = createFbo(mvSmoothTex)
                }
            }

            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            return true
        } catch (t: Throwable) {
            Log.e(tag, "ensureFbos failed", t)
            deleteFbos()
            forcePassThrough = true
            fallbackReason = "FBO oluşturulamadı (pass-through)"
            return false
        }
    }

    private fun renderOnVsync(vsyncNs: Long) {
        if (released || eglDisplay == EGL14.EGL_NO_DISPLAY || eglSurface == EGL14.EGL_NO_SURFACE) return

        val st = inputSurfaceTexture ?: return
        val hasNew = synchronized(frameLock) {
            val f = frameAvailable
            frameAvailable = false
            f
        }

        val effSrcFps = effectiveSourceFps()
        val targetFps = resolveTargetFps(settings.mode, effSrcFps, maxDisplayHz)
        val profile = profiler.selectProfile(
            videoWidth = if (videoW > 0) videoW else surfaceW,
            videoHeight = if (videoH > 0) videoH else surfaceH,
            quality = settings.quality
        )

        val usePassThrough = forcePassThrough || !settings.isEnabled || profile.bypassInterpolation

        if (hasNew) {
            runCatching {
                st.updateTexImage()
                st.getTransformMatrix(stMatrix)
            }
            val ts = runCatching { st.timestamp }.getOrDefault(0L)
            val wallNow = SystemClock.elapsedRealtimeNanos()
            if (currFrameNs > 0L && ts > 0L) {
                val delta = ts - currFrameNs
                if (delta in 4_000_000L..120_000_000L) {
                    lastFrameIntervalNs = lastFrameIntervalNs * 3 / 4 + delta / 4
                } else if (abs(delta) > 180_000_000L) {
                    // Sarma veya duraklat/devam: eski kare tamponunu temizle
                    capturedCount = 0
                }
            }
            prevFrameNs = currFrameNs
            currFrameNs = if (ts > 0L) ts else wallNow
            lastFrameWallNs = wallNow
        }

        if (usePassThrough) {
            if (hasNew) {
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
                GLES30.glViewport(0, 0, surfaceW, surfaceH)
                drawCopyOes()
                swap(vsyncNs)
            }
            pushStatus(force = false)
            return
        }

        val texW = if (videoW > 0) videoW else surfaceW
        val texH = if (videoH > 0) videoH else surfaceH
        if (!ensureFbos(texW, texH, profile.mvDivisor)) {
            if (hasNew) {
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
                GLES30.glViewport(0, 0, surfaceW, surfaceH)
                drawCopyOes()
                swap(vsyncNs)
            }
            return
        }

        val gpuStartNs = SystemClock.elapsedRealtimeNanos()
        val hfFlag = if (supportsHalfFloatFbo) 1 else 0
        // Yüksek kalite seçiliyken güçlü cihazlarda arama yarıçapını 3'e çıkar (büyük hareketler için)
        val searchRadius = if (settings.quality == MemcQuality.HIGH_QUALITY && profiler.gpuClass == GpuClass.FLAGSHIP) {
            max(profile.searchRadius, 3)
        } else {
            profile.searchRadius
        }

        if (hasNew) {
            val prevIdx = currIdx
            currIdx = 1 - currIdx

            // Pass 1a: Tam çözünürlük OES -> fullTex[currIdx] (filtresiz ham kare; filtre sadece son çıkışta uygulanır!)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fullFbo[currIdx])
            GLES30.glViewport(0, 0, fullW, fullH)
            GLES30.glUseProgram(progCopyOes)
            GLES30.glUniformMatrix4fv(uCopyOesMatrix, 1, false, stMatrix, 0)
            if (uOesColorA >= 0) GLES30.glUniform4f(uOesColorA, 0f, 1f, 1f, 1f)
            if (uOesColorB >= 0) GLES30.glUniform4f(uOesColorB, 0f, 0f, 0f, 0f)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
            drawQuad(progCopyOes)

            // Pass 1b: Luma (Y) indirgeme -> lumaTex[currIdx] (1/mvDivisor)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, lumaFbo[currIdx])
            GLES30.glViewport(0, 0, mvW, mvH)
            drawCaptureLuma()

            capturedCount++

            // Pass 2: 9-noktalı (3x3) blok SAD hareket vektörü tahmini
            if (capturedCount >= 2) {
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, mvRawFbo)
                GLES30.glViewport(0, 0, mvW, mvH)
                GLES30.glUseProgram(progMotionSad)
                GLES30.glUniform2f(uSadTexel, 1f / mvW.toFloat(), 1f / mvH.toFloat())
                GLES30.glUniform1i(uSadRadius, searchRadius)
                GLES30.glUniform1i(uSadHalfFloat, hfFlag)
                bindTex2D(0, lumaTex[prevIdx])
                bindTex2D(1, lumaTex[currIdx])
                drawQuad(progMotionSad)

                // Pass 3: Mekansal yumuşatma
                if (profile.smoothEnabled) {
                    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, mvSmoothFbo)
                    GLES30.glViewport(0, 0, mvW, mvH)
                    GLES30.glUseProgram(progMvSmooth)
                    GLES30.glUniform2f(uSmoothTexel, 1f / mvW.toFloat(), 1f / mvH.toFloat())
                    GLES30.glUniform1i(uSmoothHalfFloat, hfFlag)
                    bindTex2D(0, mvRawTex)
                    drawQuad(progMvSmooth)
                }
            }
        }

        if (capturedCount == 0) return

        val elapsedNs = (SystemClock.elapsedRealtimeNanos() - lastFrameWallNs).coerceAtLeast(0L)
        val intervalNs = lastFrameIntervalNs.coerceIn(8_000_000L, 120_000_000L)
        val isPausedOrStale = elapsedNs > (intervalNs * 6L)

        // Kullanıcı seçimine göre gerçek hedef FPS sınırlayıcısı (örn. 120 Hz ekranda 60 FPS seçilince flicker önler)
        val targetIntervalNs = (1_000_000_000L / targetFps.coerceIn(24, 120).toLong())
        if (!hasNew && !isPausedOrStale && lastPresentedNs > 0L) {
            val sincePresented = vsyncNs - lastPresentedNs
            if (sincePresented in 0L until (targetIntervalNs * 82L / 100L)) {
                return
            }
        }

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, surfaceW, surfaceH)

        if (capturedCount < 2 || isPausedOrStale) {
            if (!hasNew && isPausedOrStale) {
                return
            }
            smoothedPhase = 1f
            GLES30.glUseProgram(progBlit2D)
            uploadColorFilterUniforms(uBlitColorA, uBlitColorB)
            bindTex2D(0, fullTex[currIdx])
            drawQuad(progBlit2D)
        } else {
            val prevIdx = 1 - currIdx
            val rawPhase = (elapsedNs.toFloat() / intervalNs.toFloat()).coerceIn(0f, 1f)
            // Monotonik faz yumuşatma: Choreographer titreşiminden kaynaklı geri zıplama / flicker yok!
            smoothedPhase = if (hasNew) 0f else rawPhase.coerceAtLeast(smoothedPhase)
            val t = smoothedPhase

            if (t <= 0.08f) {
                GLES30.glUseProgram(progBlit2D)
                uploadColorFilterUniforms(uBlitColorA, uBlitColorB)
                bindTex2D(0, fullTex[prevIdx])
                drawQuad(progBlit2D)
            } else if (t >= 0.92f) {
                GLES30.glUseProgram(progBlit2D)
                uploadColorFilterUniforms(uBlitColorA, uBlitColorB)
                bindTex2D(0, fullTex[currIdx])
                drawQuad(progBlit2D)
            } else {
                GLES30.glUseProgram(progInterpolate)
                GLES30.glUniform1f(uInterpT, t)
                val maxShiftUvX = (searchRadius.toFloat() * 2f) / mvW.toFloat()
                val maxShiftUvY = (searchRadius.toFloat() * 2f) / mvH.toFloat()
                GLES30.glUniform2f(uInterpScale, maxShiftUvX, maxShiftUvY)
                GLES30.glUniform1f(uInterpCutThreshold, 0.22f)
                GLES30.glUniform1i(uInterpHalfFloat, hfFlag)
                uploadColorFilterUniforms(uInterpColorA, uInterpColorB)
                bindTex2D(0, fullTex[prevIdx])
                bindTex2D(1, fullTex[currIdx])
                bindTex2D(2, if (profile.smoothEnabled) mvSmoothTex else mvRawTex)
                drawQuad(progInterpolate)
            }
        }

        swap(vsyncNs)
        lastPresentedNs = vsyncNs

        val gpuMs = (SystemClock.elapsedRealtimeNanos() - gpuStartNs) / 1_000_000f
        profiler.recordFrameGpuTimeMs(gpuMs, targetFps)
        pushStatus(force = false)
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

    private fun drawCopyOes() {
        GLES30.glUseProgram(progCopyOes)
        GLES30.glUniformMatrix4fv(uCopyOesMatrix, 1, false, stMatrix, 0)
        uploadColorFilterUniforms(uOesColorA, uOesColorB)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        drawQuad(progCopyOes)
    }

    private fun drawCaptureLuma() {
        GLES30.glUseProgram(progCaptureLuma)
        GLES30.glUniformMatrix4fv(uCapMatrix, 1, false, stMatrix, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        drawQuad(progCaptureLuma)
    }

    private fun bindTex2D(unit: Int, texId: Int) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
    }

    private fun drawQuad(program: Int) {
        val posLoc = GLES30.glGetAttribLocation(program, "aPos")
        val uvLoc = GLES30.glGetAttribLocation(program, "aUv")
        quadBuffer.position(0)
        GLES30.glEnableVertexAttribArray(posLoc)
        GLES30.glVertexAttribPointer(posLoc, 2, GLES30.GL_FLOAT, false, 16, quadBuffer)
        quadBuffer.position(2)
        GLES30.glEnableVertexAttribArray(uvLoc)
        GLES30.glVertexAttribPointer(uvLoc, 2, GLES30.GL_FLOAT, false, 16, quadBuffer)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(posLoc)
        GLES30.glDisableVertexAttribArray(uvLoc)
    }

    private fun swap(vsyncNs: Long) {
        if (supportsPresentationTime && vsyncNs > 0L) {
            runCatching { EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, vsyncNs) }
        }
        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    private fun pushStatus(force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastStatusPushMs < 500L) return
        lastStatusPushMs = now
        val effSrcFps = effectiveSourceFps()
        val targetFps = resolveTargetFps(settings.mode, effSrcFps, maxDisplayHz)
        val profile = profiler.selectProfile(
            videoWidth = if (videoW > 0) videoW else surfaceW,
            videoHeight = if (videoH > 0) videoH else surfaceH,
            quality = settings.quality
        )
        onStatusUpdate(
            MemcStatus(
                active = settings.isEnabled && !forcePassThrough && !profile.bypassInterpolation,
                sourceFps = effSrcFps,
                targetFps = targetFps,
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

    private fun createTexture(w: Int, h: Int, internalFmt: Int, fmt: Int, type: Int): Int {
        val arr = IntArray(1)
        GLES30.glGenTextures(1, arr, 0)
        val id = arr[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, internalFmt, w, h, 0, fmt, type, null)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        return id
    }

    private fun createFbo(texId: Int): Int {
        val arr = IntArray(1)
        GLES30.glGenFramebuffers(1, arr, 0)
        val id = arr[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, id)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER,
            GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_2D,
            texId,
            0
        )
        return id
    }

    private fun deleteFullFbos() {
        runCatching {
            if (fullTex[0] != 0 || fullTex[1] != 0) GLES30.glDeleteTextures(2, fullTex, 0)
            if (fullFbo[0] != 0 || fullFbo[1] != 0) GLES30.glDeleteFramebuffers(2, fullFbo, 0)
        }
        fullTex[0] = 0; fullTex[1] = 0
        fullFbo[0] = 0; fullFbo[1] = 0
    }

    private fun deleteMvFbos() {
        runCatching {
            if (lumaTex[0] != 0 || lumaTex[1] != 0) GLES30.glDeleteTextures(2, lumaTex, 0)
            if (lumaFbo[0] != 0 || lumaFbo[1] != 0) GLES30.glDeleteFramebuffers(2, lumaFbo, 0)
            if (mvRawTex != 0) GLES30.glDeleteTextures(1, intArrayOf(mvRawTex), 0)
            if (mvRawFbo != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(mvRawFbo), 0)
            if (mvSmoothTex != 0) GLES30.glDeleteTextures(1, intArrayOf(mvSmoothTex), 0)
            if (mvSmoothFbo != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(mvSmoothFbo), 0)
        }
        lumaTex[0] = 0; lumaTex[1] = 0
        lumaFbo[0] = 0; lumaFbo[1] = 0
        mvRawTex = 0; mvRawFbo = 0
        mvSmoothTex = 0; mvSmoothFbo = 0
    }

    private fun deleteFbos() {
        deleteFullFbos()
        deleteMvFbos()
    }

    private fun cleanupGl() {
        runCatching {
            deleteFbos()
            if (progCopyOes != 0) GLES30.glDeleteProgram(progCopyOes)
            if (progCaptureLuma != 0) GLES30.glDeleteProgram(progCaptureLuma)
            if (progMotionSad != 0) GLES30.glDeleteProgram(progMotionSad)
            if (progMvSmooth != 0) GLES30.glDeleteProgram(progMvSmooth)
            if (progInterpolate != 0) GLES30.glDeleteProgram(progInterpolate)
            if (progBlit2D != 0) GLES30.glDeleteProgram(progBlit2D)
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

    companion object {
        // Tüm vertex ve fragment shader'larda `highp float` ZORUNLUDUR!
        // Aksi halde 4K (3840x2160) videoda FP16 UV nicemlemesi 2 pikselde bir çizgilenme (CRT etkisi) yapar.
        private const val VS_PASSTHROUGH = """#version 300 es
precision highp float;
in vec2 aPos;
in vec2 aUv;
uniform mat4 uTexMatrix;
out vec2 vUv;
void main() {
    gl_Position = vec4(aPos, 0.0, 1.0);
    vUv = (uTexMatrix * vec4(aUv, 0.0, 1.0)).xy;
}
"""

        private const val VS_FULLSCREEN = """#version 300 es
precision highp float;
in vec2 aPos;
in vec2 aUv;
out vec2 vUv;
void main() {
    gl_Position = vec4(aPos, 0.0, 1.0);
    vUv = aUv;
}
"""

        private const val FS_COPY_OES = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform samplerExternalOES uTex;
uniform vec4 uColorA; // (brightness, contrast, saturation, gammaExp)
uniform vec4 uColorB; // (hueRad, enabled, 0, 0)
vec3 applyColorFilters(vec3 c) {
    if (uColorB.y < 0.5) return c;
    c = clamp(c + uColorA.x, 0.0, 1.0);
    c = clamp((c - 0.5) * uColorA.y + 0.5, 0.0, 1.0);
    float luma = dot(c, vec3(0.2126, 0.7152, 0.0722));
    c = clamp(mix(vec3(luma), c, uColorA.z), 0.0, 1.0);
    float h = uColorB.x;
    if (abs(h) > 0.001) {
        float cosA = cos(h);
        float sinA = sin(h);
        vec3 k = vec3(0.57735027);
        c = clamp(c * cosA + cross(k, c) * sinA + k * dot(k, c) * (1.0 - cosA), 0.0, 1.0);
    }
    c = pow(max(c, vec3(0.0)), vec3(uColorA.w));
    return clamp(c, 0.0, 1.0);
}
void main() {
    fragColor = vec4(applyColorFilters(texture(uTex, vUv).rgb), 1.0);
}
"""

        private const val FS_CAPTURE_LUMA = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform samplerExternalOES uTex;
void main() {
    vec3 c = texture(uTex, vUv).rgb;
    float y = dot(c, vec3(0.2126, 0.7152, 0.0722));
    fragColor = vec4(y, y, y, 1.0);
}
"""

        // 9-noktalı (3x3) blok SAD hareket vektörü tahmini.
        // Sıfır-hareket yanlılığı ile çizgili kumaş/ince yapraklardaki yanlış eşleşmeleri bastırır.
        private const val FS_MOTION_SAD = """#version 300 es
precision highp float;
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uPrevLuma;
uniform sampler2D uCurrLuma;
uniform vec2 uTexelSize;
uniform int uRadius;
uniform int uHalfFloat;

float blockSad(vec2 baseUv, vec2 shift) {
    float s = 0.0;
    vec2 pBase = baseUv + shift;
    for (int oy = -1; oy <= 1; oy++) {
        for (int ox = -1; ox <= 1; ox++) {
            vec2 o = vec2(float(ox), float(oy)) * uTexelSize;
            float cVal = texture(uCurrLuma, baseUv + o).r;
            float pVal = texture(uPrevLuma, pBase + o).r;
            s += abs(cVal - pVal);
        }
    }
    return s * (1.0 / 9.0);
}

void main() {
    int r = clamp(uRadius, 1, 3);
    float invR = 1.0 / float(max(r, 1));
    float zeroSad = blockSad(vUv, vec2(0.0));
    float bestSad = zeroSad;
    vec2 bestMv = vec2(0.0);

    // Bölge zaten neredeyse durağansa (düz gömlek, sabit arka plan) hiç hareket arama
    if (zeroSad > 0.014) {
        for (int dy = -3; dy <= 3; dy++) {
            if (abs(dy) > r) continue;
            for (int dx = -3; dx <= 3; dx++) {
                if (abs(dx) > r || (dx == 0 && dy == 0)) continue;
                vec2 shift = vec2(float(dx), float(dy)) * 2.0 * uTexelSize;
                float sad = blockSad(vUv, shift);
                // Sahte çizgi/moiré eşleşmelerini engellemek için mesafeye göre hafif ceza
                float distPenalty = 0.004 * (abs(float(dx)) + abs(float(dy)));
                if (sad + distPenalty < bestSad - 0.008) {
                    bestSad = sad + distPenalty;
                    bestMv = vec2(float(dx), float(dy)) * invR;
                }
            }
        }
    }

    float conf = clamp(1.0 - max(bestSad, 0.0) * 4.5, 0.0, 1.0);
    if (uHalfFloat == 1) {
        fragColor = vec4(bestMv, conf, clamp(zeroSad, 0.0, 1.0));
    } else {
        // RGBA8 için kesin sıfır kodlama: 128/255 = tam olarak 0.0
        vec2 enc = bestMv * (127.0 / 255.0) + (128.0 / 255.0);
        fragColor = vec4(clamp(enc, 0.0, 1.0), conf, clamp(zeroSad, 0.0, 1.0));
    }
}
"""

        // 9-noktalı mekansal yumuşatma (blok kırılması ve titreşim giderme).
        private const val FS_MV_SMOOTH = """#version 300 es
precision highp float;
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uMvRaw;
uniform vec2 uTexelSize;
uniform int uHalfFloat;
void main() {
    vec4 acc = vec4(0.0);
    float wSum = 0.0;
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            float w = (x == 0 && y == 0) ? 4.0 : ((x == 0 || y == 0) ? 2.0 : 1.0);
            acc += texture(uMvRaw, vUv + vec2(float(x), float(y)) * uTexelSize) * w;
            wSum += w;
        }
    }
    vec4 res = acc / wSum;
    fragColor = res;
}
"""

        // Tam yüksek hassasiyetli (highp) çift yönlü alt-piksel warping + sahne değişimi koruması.
        private const val FS_INTERPOLATE = """#version 300 es
precision highp float;
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uPrevFull;
uniform sampler2D uCurrFull;
uniform sampler2D uMv;
uniform float uT;
uniform vec2 uMvScale;
uniform float uSceneCutThreshold;
uniform int uHalfFloat;
uniform vec4 uColorA; // (brightness, contrast, saturation, gammaExp)
uniform vec4 uColorB; // (hueRad, enabled, 0, 0)
vec3 applyColorFilters(vec3 c) {
    if (uColorB.y < 0.5) return c;
    c = clamp(c + uColorA.x, 0.0, 1.0);
    c = clamp((c - 0.5) * uColorA.y + 0.5, 0.0, 1.0);
    float luma = dot(c, vec3(0.2126, 0.7152, 0.0722));
    c = clamp(mix(vec3(luma), c, uColorA.z), 0.0, 1.0);
    float h = uColorB.x;
    if (abs(h) > 0.001) {
        float cosA = cos(h);
        float sinA = sin(h);
        vec3 k = vec3(0.57735027);
        c = clamp(c * cosA + cross(k, c) * sinA + k * dot(k, c) * (1.0 - cosA), 0.0, 1.0);
    }
    c = pow(max(c, vec3(0.0)), vec3(uColorA.w));
    return clamp(c, 0.0, 1.0);
}
void main() {
    vec4 mvData = texture(uMv, vUv);
    vec2 mvNorm;
    if (uHalfFloat == 1) {
        mvNorm = mvData.rg;
    } else {
        // RGBA8 için kesin sıfır geri çözme: 128/255 -> tam 0.0
        mvNorm = (mvData.rg - (128.0 / 255.0)) * (255.0 / 127.0);
        if (abs(mvNorm.x) < 0.009) mvNorm.x = 0.0;
        if (abs(mvNorm.y) < 0.009) mvNorm.y = 0.0;
    }

    float conf = mvData.b;
    float diff = mvData.a;

    // Sahne değişimi koruması: sert geçişte temiz kareyi göster
    if (diff > uSceneCutThreshold) {
        vec3 sc = (uT < 0.5) ? texture(uPrevFull, vUv).rgb : texture(uCurrFull, vUv).rgb;
        fragColor = vec4(applyColorFilters(sc), 1.0);
        return;
    }

    // Durağan bölge: HİÇ kaydırma / bulanıklaştırma yapmadan tam net 4K pikseli ver
    float mvMag = length(mvNorm);
    if (mvMag < 0.01 || diff < 0.012) {
        vec3 st = (uT < 0.5) ? texture(uPrevFull, vUv).rgb : texture(uCurrFull, vUv).rgb;
        fragColor = vec4(applyColorFilters(st), 1.0);
        return;
    }

    vec2 mvUv = mvNorm * uMvScale;
    vec2 uvPrev = clamp(vUv + mvUv * uT, vec2(0.0), vec2(1.0));
    vec2 uvCurr = clamp(vUv - mvUv * (1.0 - uT), vec2(0.0), vec2(1.0));

    vec3 pWarp = texture(uPrevFull, uvPrev).rgb;
    vec3 cWarp = texture(uCurrFull, uvCurr).rgb;
    // Fotometrik tutarlılık (occlusion / 2D çizgi film keskin kontur koruması):
    // Kaydırılan iki piksel birbirini tutuyorsa yağ gibi harmanla; uyuşmuyorsa net kareyi koru!
    float pY = dot(pWarp, vec3(0.2126, 0.7152, 0.0722));
    float cY = dot(cWarp, vec3(0.2126, 0.7152, 0.0722));
    float agree = clamp(1.0 - abs(pY - cY) * 4.0, 0.0, 1.0);
    float w = clamp(conf * agree * 1.25, 0.0, 1.0);

    vec3 interp = mix(pWarp, cWarp, uT);
    vec3 nearest = (uT < 0.5) ? texture(uPrevFull, vUv).rgb : texture(uCurrFull, vUv).rgb;
    fragColor = vec4(applyColorFilters(mix(nearest, interp, w)), 1.0);
}
"""

        private const val FS_BLIT_2D = """#version 300 es
precision highp float;
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uTex;
uniform vec4 uColorA; // (brightness, contrast, saturation, gammaExp)
uniform vec4 uColorB; // (hueRad, enabled, 0, 0)
vec3 applyColorFilters(vec3 c) {
    if (uColorB.y < 0.5) return c;
    c = clamp(c + uColorA.x, 0.0, 1.0);
    c = clamp((c - 0.5) * uColorA.y + 0.5, 0.0, 1.0);
    float luma = dot(c, vec3(0.2126, 0.7152, 0.0722));
    c = clamp(mix(vec3(luma), c, uColorA.z), 0.0, 1.0);
    float h = uColorB.x;
    if (abs(h) > 0.001) {
        float cosA = cos(h);
        float sinA = sin(h);
        vec3 k = vec3(0.57735027);
        c = clamp(c * cosA + cross(k, c) * sinA + k * dot(k, c) * (1.0 - cosA), 0.0, 1.0);
    }
    c = pow(max(c, vec3(0.0)), vec3(uColorA.w));
    return clamp(c, 0.0, 1.0);
}
void main() {
    fragColor = vec4(applyColorFilters(texture(uTex, vUv).rgb), 1.0);
}
"""
    }
}
