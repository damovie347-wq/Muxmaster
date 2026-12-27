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
 * Zero-Copy OpenGL ES 3.0 GPU Frame Interpolation (MEMC) motoru — v6 (Triple-Buffer + Coarse-to-Fine).
 *
 * v6 ile çözülen kök nedenler:
 *   1. "HOP ATLIYOR" KARE SIÇRAMALARI (25->60 / 30->60):
 *      Önceki 2-tamponlu yapıda yeni kare hafif erken geldiğinde aktif enterpolasyon
 *      çiftinin ortasından kesilip faz 0.0'a zıplıyordu. v6'da 3'lü halka kuyruk (A, B, C)
 *      ve sabit zaman adımlı (remainder-preserving) faz sayacı kullanılır -> pürüzsüz pan!
 *   2. GENİŞ KAMERA PANLARINDA FLICKER & TAKILMA:
 *      1080p MV 1/4'te ±16 px olan arama aralığı, 2-aşamalı Kaba->İnce (Coarse-to-Fine)
 *      SAD aramasıyla ±48 px @ 1080p (±96 px @ 4K) seviyesine çıkarıldı (3x geniş menzil).
 *   3. SERT KESME (POPPING) VE KALİTE KAYBI:
 *      `if (mvMag < 0.01)` ikili kesmesi `smoothstep` rampasıyla değiştirildi; dokulu
 *      yüzeylerde (halı, yaprak, kumaş) piksel titremesi ve bulanıklık giderildi.
 *   4. Tüm 5 renk filtresi (Parlaklık, Doygunluk, Kontrast, Gama, Renk Tonu) son çıkış
 *      shader'ında 0 ms ek bellek maliyetiyle çalışır.
 *   5. `highp float` + `GL_RGBA16F` kesin 0.0 kodlaması korunur.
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

    // Ayarlar ve durum
    @Volatile
    private var settings = MemcSettings(mode = MemcMode.AUTO, quality = MemcQuality.AUTO)
    @Volatile
    private var activeFilters = VideoFilters()
    @Volatile
    private var sourceFps = 0f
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

    // 3'lü halka tampon (Triple Buffer: A = gösterilen önceki, B = gösterilen sonraki, C = en yeni yakalanan)
    private var fullW = 0
    private var fullH = 0
    private var mvW = 0
    private var mvH = 0
    private var activeMvDivisor = 8
    private val fullTex = IntArray(3)
    private val fullFbo = IntArray(3)
    private val lumaTex = IntArray(3)
    private val lumaFbo = IntArray(3)
    private val slotTsNs = LongArray(3)

    private var mvRawTex = 0
    private var mvRawFbo = 0
    private var mvSmoothTex = 0
    private var mvSmoothFbo = 0

    // Kuyruk indeksleri (0, 1, 2)
    private var idxA = 0
    private var idxB = 1
    private var idxWrite = 2
    private var queuedCount = 0
    private var mvComputedForPair = false
    private var lastMvPairA = -1
    private var lastMvPairB = -1

    // Zamanlama (Monotonik faz sayacı — sıfır "hop atlıyor" sıçraması!)
    private var lastCaptureTsNs = 0L
    private var videoIntervalNs = 33_333_333L
    private var displayPhase = 0f
    private var lastVsyncNs = 0L
    private var lastPresentedNs = 0L
    private var lastNewFrameWallNs = 0L
    private var lastMvResizeMs = 0L
    private var lastStatusPushMs = 0L
    private var appliedSurfaceRate = 0f
    private var choreographer: Choreographer? = null
    private var vsyncRunning = false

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
        if (videoIntervalNs in 4_000_000L..120_000_000L) {
            return (1_000_000_000f / videoIntervalNs.toFloat()).coerceIn(15f, 120f)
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
            Log.d(tag, "MEMC v6 ready: gpu=$renderer class=${profiler.gpuClass} halfFloat=$supportsHalfFloatFbo")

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
        val needMv = mvRawTex == 0 || (
            (mvW != desiredMvW || mvH != desiredMvH) &&
                (needFull || nowMs - lastMvResizeMs > 3000L)
            )

        if (!needFull && !needMv) return true

        try {
            if (needFull) {
                deleteFullFbos()
                fullW = safeW
                fullH = safeH
                resetQueue()
                for (i in 0..2) {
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
                lastMvPairA = -1
                lastMvPairB = -1
                mvComputedForPair = false
                for (i in 0..2) {
                    val lt = createTexture(mvW, mvH, GLES30.GL_RGBA8, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE)
                    lumaTex[i] = lt
                    lumaFbo[i] = createFbo(lt)
                }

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

    private fun resetQueue() {
        idxA = 0
        idxB = 1
        idxWrite = 2
        queuedCount = 0
        displayPhase = 0f
        lastMvPairA = -1
        lastMvPairB = -1
        mvComputedForPair = false
    }

    private fun captureNewFrameIntoSlot(slot: Int, tsNs: Long) {
        // Pass 1a: Tam çözünürlük OES -> fullTex[slot] (filtresiz ham 1:1 kare!)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fullFbo[slot])
        GLES30.glViewport(0, 0, fullW, fullH)
        GLES30.glUseProgram(progCopyOes)
        GLES30.glUniformMatrix4fv(uCopyOesMatrix, 1, false, stMatrix, 0)
        if (uOesColorA >= 0) GLES30.glUniform4f(uOesColorA, 0f, 1f, 1f, 1f)
        if (uOesColorB >= 0) GLES30.glUniform4f(uOesColorB, 0f, 0f, 0f, 0f)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        drawQuad(progCopyOes)

        // Pass 1b: Luma (Y) indirgeme -> lumaTex[slot]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, lumaFbo[slot])
        GLES30.glViewport(0, 0, mvW, mvH)
        drawCaptureLuma()

        slotTsNs[slot] = tsNs
    }

    private fun computeMotionVectors(slotA: Int, slotB: Int, smoothEnabled: Boolean) {
        if (mvComputedForPair && lastMvPairA == slotA && lastMvPairB == slotB) return
        val hfFlag = if (supportsHalfFloatFbo) 1 else 0

        // Pass 2: 2-aşamalı Kaba->İnce SAD (±48 px @ 1080p, ±96 px @ 4K)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, mvRawFbo)
        GLES30.glViewport(0, 0, mvW, mvH)
        GLES30.glUseProgram(progMotionSad)
        GLES30.glUniform2f(uSadTexel, 1f / mvW.toFloat(), 1f / mvH.toFloat())
        GLES30.glUniform1i(uSadHalfFloat, hfFlag)
        bindTex2D(0, lumaTex[slotA])
        bindTex2D(1, lumaTex[slotB])
        drawQuad(progMotionSad)

        // Pass 3: Mekansal yumuşatma
        if (smoothEnabled) {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, mvSmoothFbo)
            GLES30.glViewport(0, 0, mvW, mvH)
            GLES30.glUseProgram(progMvSmooth)
            GLES30.glUniform2f(uSmoothTexel, 1f / mvW.toFloat(), 1f / mvH.toFloat())
            GLES30.glUniform1i(uSmoothHalfFloat, hfFlag)
            bindTex2D(0, mvRawTex)
            drawQuad(progMvSmooth)
        }

        lastMvPairA = slotA
        lastMvPairB = slotB
        mvComputedForPair = true
    }

    private fun renderOnVsync(vsyncNs: Long) {
        if (released || eglDisplay == EGL14.EGL_NO_DISPLAY || eglSurface == EGL14.EGL_NO_SURFACE) return

        val st = inputSurfaceTexture ?: return
        val dtVsyncNs = if (lastVsyncNs > 0L) (vsyncNs - lastVsyncNs).coerceIn(1_000_000L, 50_000_000L) else 16_666_667L
        lastVsyncNs = vsyncNs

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
        val wallNow = SystemClock.elapsedRealtimeNanos()

        if (hasNew) {
            runCatching {
                st.updateTexImage()
                st.getTransformMatrix(stMatrix)
            }
            val ts = runCatching { st.timestamp }.getOrDefault(0L)
            if (lastCaptureTsNs > 0L && ts > 0L) {
                val delta = ts - lastCaptureTsNs
                if (delta in 4_000_000L..120_000_000L) {
                    // Yumuşak EMA ile gerçek kare süresini sabitle (25fps = 40ms, 24fps = 41.67ms, 30fps = 33.33ms)
                    videoIntervalNs = (videoIntervalNs * 7L + delta) / 8L
                } else if (abs(delta) > 200_000_000L) {
                    // Sarma veya duraklat/devam: kuyruğu temiz sıfırla
                    resetQueue()
                }
            }
            lastCaptureTsNs = if (ts > 0L) ts else wallNow
            lastNewFrameWallNs = wallNow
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

        // Yeni kare geldiyse kuyruktaki boş slota al — ASLA mevcut (A, B) çiftini ortasından bozma!
        if (hasNew) {
            when (queuedCount) {
                0 -> {
                    captureNewFrameIntoSlot(idxA, lastCaptureTsNs)
                    queuedCount = 1
                    displayPhase = 0f
                }
                1 -> {
                    captureNewFrameIntoSlot(idxB, lastCaptureTsNs)
                    queuedCount = 2
                    displayPhase = 0f
                }
                2 -> {
                    captureNewFrameIntoSlot(idxWrite, lastCaptureTsNs)
                    queuedCount = 3
                }
                else -> {
                    // Kuyruk doluysa en eski A'yı kaydır (audio clock ile senkron kal)
                    val oldA = idxA
                    idxA = idxB
                    idxB = idxWrite
                    idxWrite = oldA
                    captureNewFrameIntoSlot(idxWrite, lastCaptureTsNs)
                    displayPhase = (displayPhase - 1f).coerceIn(0f, 0.35f)
                }
            }
        }

        if (queuedCount == 0) return

        val timeSinceNewNs = (wallNow - lastNewFrameWallNs).coerceAtLeast(0L)
        val intervalNs = videoIntervalNs.coerceIn(8_000_000L, 120_000_000L)
        val isPausedOrStale = timeSinceNewNs > (intervalNs * 6L)

        // Sabit hedef FPS ritmi (örn. 120 Hz ekranda 60 FPS seçilince tam 16.67 ms adım!)
        val targetIntervalNs = 1_000_000_000L / targetFps.coerceIn(24, 120).toLong()
        if (!hasNew && !isPausedOrStale && lastPresentedNs > 0L) {
            val sincePresented = vsyncNs - lastPresentedNs
            if (sincePresented in 0L until (targetIntervalNs * 82L / 100L)) {
                return
            }
        }

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, surfaceW, surfaceH)

        if (queuedCount < 2 || isPausedOrStale) {
            if (!hasNew && isPausedOrStale) return
            val showSlot = if (queuedCount >= 2) idxB else idxA
            GLES30.glUseProgram(progBlit2D)
            uploadColorFilterUniforms(uBlitColorA, uBlitColorB)
            bindTex2D(0, fullTex[showSlot])
            drawQuad(progBlit2D)
            swap(vsyncNs)
            lastPresentedNs = vsyncNs
            return
        }

        // Gerçek sabit zaman adımıyla fazı ilerlet — KESİN "hop atlıyor" yok!
        displayPhase += dtVsyncNs.toFloat() / intervalNs.toFloat()
        if (displayPhase >= 1f) {
            if (queuedCount >= 3) {
                val oldA = idxA
                idxA = idxB
                idxB = idxWrite
                idxWrite = oldA
                queuedCount = 2
                displayPhase = (displayPhase - 1f).coerceIn(0f, 0.99f)
            } else {
                displayPhase = 1f
            }
        }

        val t = displayPhase.coerceIn(0f, 1f)
        val hfFlag = if (supportsHalfFloatFbo) 1 else 0

        if (t <= 0.01f) {
            GLES30.glUseProgram(progBlit2D)
            uploadColorFilterUniforms(uBlitColorA, uBlitColorB)
            bindTex2D(0, fullTex[idxA])
            drawQuad(progBlit2D)
        } else if (t >= 0.99f) {
            GLES30.glUseProgram(progBlit2D)
            uploadColorFilterUniforms(uBlitColorA, uBlitColorB)
            bindTex2D(0, fullTex[idxB])
            drawQuad(progBlit2D)
        } else {
            computeMotionVectors(idxA, idxB, profile.smoothEnabled)
            GLES30.glUseProgram(progInterpolate)
            GLES30.glUniform1f(uInterpT, t)
            // Kaba+İnce maksimum menzil: 4.0 * 3 + 1.0 * 1 = 13 MV texel (1080p 1/4'te ±52 px!)
            val maxShiftUvX = 12.0f / mvW.toFloat()
            val maxShiftUvY = 12.0f / mvH.toFloat()
            GLES30.glUniform2f(uInterpScale, maxShiftUvX, maxShiftUvY)
            GLES30.glUniform1f(uInterpCutThreshold, 0.28f)
            GLES30.glUniform1i(uInterpHalfFloat, hfFlag)
            uploadColorFilterUniforms(uInterpColorA, uInterpColorB)
            bindTex2D(0, fullTex[idxA])
            bindTex2D(1, fullTex[idxB])
            bindTex2D(2, if (profile.smoothEnabled) mvSmoothTex else mvRawTex)
            drawQuad(progInterpolate)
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
            val br = f.brightness / 200f
            val ct = 1f + f.contrast / 100f
            val sat = 1f + f.saturation / 100f
            val gam = Math.pow(2.0, (-f.gamma / 100.0)).toFloat()
            GLES30.glUniform4f(locA, br, ct, sat, gam)
        }
        if (locB >= 0) {
            val hueRad = (f.hue / 100f) * Math.PI.toFloat()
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
            if (fullTex[0] != 0 || fullTex[1] != 0 || fullTex[2] != 0) GLES30.glDeleteTextures(3, fullTex, 0)
            if (fullFbo[0] != 0 || fullFbo[1] != 0 || fullFbo[2] != 0) GLES30.glDeleteFramebuffers(3, fullFbo, 0)
        }
        fullTex[0] = 0; fullTex[1] = 0; fullTex[2] = 0
        fullFbo[0] = 0; fullFbo[1] = 0; fullFbo[2] = 0
    }

    private fun deleteMvFbos() {
        runCatching {
            if (lumaTex[0] != 0 || lumaTex[1] != 0 || lumaTex[2] != 0) GLES30.glDeleteTextures(3, lumaTex, 0)
            if (lumaFbo[0] != 0 || lumaFbo[1] != 0 || lumaFbo[2] != 0) GLES30.glDeleteFramebuffers(3, lumaFbo, 0)
            if (mvRawTex != 0) GLES30.glDeleteTextures(1, intArrayOf(mvRawTex), 0)
            if (mvRawFbo != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(mvRawFbo), 0)
            if (mvSmoothTex != 0) GLES30.glDeleteTextures(1, intArrayOf(mvSmoothTex), 0)
            if (mvSmoothFbo != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(mvSmoothFbo), 0)
        }
        lumaTex[0] = 0; lumaTex[1] = 0; lumaTex[2] = 0
        lumaFbo[0] = 0; lumaFbo[1] = 0; lumaFbo[2] = 0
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
        private const val COLOR_FILTER_GLSL = """uniform vec4 uColorA; // (brightness, contrast, saturation, gammaExp)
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
"""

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
$COLOR_FILTER_GLSL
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

        // 2-aşamalı Kaba->İnce (Coarse-to-Fine) blok SAD hareket tahmini.
        // Kaba aşama ±12 MV texel (±48 px @ 1080p, ±96 px @ 4K) tarar; ince aşama 1-texel kilitler!
        private const val FS_MOTION_SAD = """#version 300 es
precision highp float;
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uPrevLuma;
uniform sampler2D uCurrLuma;
uniform vec2 uTexelSize;
uniform int uHalfFloat;

float blockSad(vec2 baseUv, vec2 shiftUv) {
    float s = 0.0;
    vec2 pBase = baseUv + shiftUv;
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
    float zeroSad = blockSad(vUv, vec2(0.0));
    float bestSad = zeroSad;
    vec2 bestTexels = vec2(0.0);

    if (zeroSad > 0.010) {
        // Aşama 1: Kaba arama (step = 4.0 texel, aralık = -12..+12 texel)
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                if (dx == 0 && dy == 0) continue;
                vec2 cand = vec2(float(dx), float(dy)) * 4.0;
                float sad = blockSad(vUv, cand * uTexelSize);
                float penalty = 0.0022 * (abs(float(dx)) + abs(float(dy)));
                if (sad + penalty < bestSad - 0.004) {
                    bestSad = sad + penalty;
                    bestTexels = cand;
                }
            }
        }

        // Aşama 2: En iyi kaba adayın etrafında ince arama (step = 1.0 texel)
        vec2 coarse = bestTexels;
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dy == 0) continue;
                vec2 cand = clamp(coarse + vec2(float(dx), float(dy)), vec2(-12.0), vec2(12.0));
                float sad = blockSad(vUv, cand * uTexelSize);
                if (sad < bestSad - 0.001) {
                    bestSad = sad;
                    bestTexels = cand;
                }
            }
        }
    }

    vec2 mvNorm = bestTexels / 12.0; // -1.0 .. +1.0
    float conf = clamp(1.0 - max(bestSad, 0.0) * 4.2, 0.0, 1.0);
    if (uHalfFloat == 1) {
        fragColor = vec4(mvNorm, conf, clamp(zeroSad, 0.0, 1.0));
    } else {
        vec2 enc = mvNorm * (127.0 / 255.0) + (128.0 / 255.0);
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
    fragColor = acc / wSum;
}
"""

        // Yumuşak geçişli (smoothstep) çift yönlü alt-piksel warping + fotometrik tutarlılık.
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
$COLOR_FILTER_GLSL
void main() {
    vec4 mvData = texture(uMv, vUv);
    vec2 mvNorm;
    if (uHalfFloat == 1) {
        mvNorm = mvData.rg;
    } else {
        mvNorm = (mvData.rg - (128.0 / 255.0)) * (255.0 / 127.0);
        if (abs(mvNorm.x) < 0.008) mvNorm.x = 0.0;
        if (abs(mvNorm.y) < 0.008) mvNorm.y = 0.0;
    }

    float conf = mvData.b;
    float diff = mvData.a;

    // Sahne değişimi koruması
    if (diff > uSceneCutThreshold) {
        vec3 sc = (uT < 0.5) ? texture(uPrevFull, vUv).rgb : texture(uCurrFull, vUv).rgb;
        fragColor = vec4(applyColorFilters(sc), 1.0);
        return;
    }

    // Ikili kesme (popping/flicker) yerine smoothstep rampa: durağan bölgeler %100 net kalır
    float motionFade = smoothstep(0.008, 0.045, length(mvNorm) + diff * 0.6);

    vec2 mvUv = mvNorm * uMvScale;
    vec2 uvPrev = clamp(vUv + mvUv * uT, vec2(0.0), vec2(1.0));
    vec2 uvCurr = clamp(vUv - mvUv * (1.0 - uT), vec2(0.0), vec2(1.0));

    vec3 pWarp = texture(uPrevFull, uvPrev).rgb;
    vec3 cWarp = texture(uCurrFull, uvCurr).rgb;
    vec3 interp = mix(pWarp, cWarp, uT);

    // Fotometrik tutarlılık (occlusion / 2D keskin kontur koruması)
    float pY = dot(pWarp, vec3(0.2126, 0.7152, 0.0722));
    float cY = dot(cWarp, vec3(0.2126, 0.7152, 0.0722));
    float agree = clamp(1.0 - abs(pY - cY) * 3.5, 0.0, 1.0);
    float w = clamp(conf * agree * motionFade * 1.25, 0.0, 1.0);

    vec3 nearest = (uT < 0.5) ? texture(uPrevFull, vUv).rgb : texture(uCurrFull, vUv).rgb;
    fragColor = vec4(applyColorFilters(mix(nearest, interp, w)), 1.0);
}
"""

        private const val FS_BLIT_2D = """#version 300 es
precision highp float;
in vec2 vUv;
layout(location = 0) out vec4 fragColor;
uniform sampler2D uTex;
$COLOR_FILTER_GLSL
void main() {
    fragColor = vec4(applyColorFilters(texture(uTex, vUv).rgb), 1.0);
}
"""
    }
}
