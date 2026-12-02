package com.hypr.obsync.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.opengl.GLUtils
import android.os.Process
import android.util.Log
import android.view.MotionEvent
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import android.graphics.Color as AndroidColor
import androidx.compose.ui.geometry.Rect as ComposeRect

@Composable
fun AsciiStreamHeroBackground(
    mode: AsciiStreamMode,
    modifier: Modifier = Modifier,
    blurRect: ComposeRect? = null,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val config = remember(mode) { AsciiStreamConfig.forMode(mode) }
    var hostOffset by remember { mutableStateOf(Offset.Zero) }

    val streamView = remember {
        AsciiStreamTextureView(context).apply {
            updateConfig(config)
        }
    }

    LaunchedEffect(config) {
        streamView.updateConfig(config)
    }

    LaunchedEffect(blurRect, hostOffset, streamView) {
        val rect = blurRect
        if (rect == null) {
            streamView.updateBlurRect(0f, 0f, 0f, 0f)
        } else {
            streamView.updateBlurRect(
                left = rect.left - hostOffset.x,
                top = rect.top - hostOffset.y,
                right = rect.right - hostOffset.x,
                bottom = rect.bottom - hostOffset.y,
            )
        }
    }

    DisposableEffect(lifecycleOwner, streamView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> streamView.onResume()
                Lifecycle.Event.ON_PAUSE -> streamView.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            streamView.onPause()
        }
    }

    AndroidView(
        factory = { streamView },
        modifier = modifier.onGloballyPositioned { coords ->
            val pos = coords.positionInRoot()
            val offset = Offset(pos.x, pos.y)
            if (offset != hostOffset) {
                hostOffset = offset
            }
        },
    )
}

/**
 * TextureView-backed OpenGL ES 3.0 renderer with adaptive resolution and frame pacing.
 * Avoids SurfaceView/SurfaceSyncGroup timeouts and keeps software/emulator GPUs responsive
 * so Compose UI gestures and window transitions never starve.
 */
private class AsciiStreamTextureView(context: Context) :
    TextureView(context),
    TextureView.SurfaceTextureListener {

    private val renderer = AsciiStreamRenderer(context)
    private val eventQueue = ConcurrentLinkedQueue<Runnable>()
    private var renderThread: RenderThread? = null

    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L

    @Volatile
    private var isPaused = false

    init {
        isOpaque = true
        surfaceTextureListener = this
    }

    fun updateConfig(config: AsciiStreamConfig) {
        queueEvent {
            renderer.setTargetConfig(config)
        }
    }

    fun updateBlurRect(left: Float, top: Float, right: Float, bottom: Float) {
        queueEvent {
            renderer.setBlurRect(left, top, right, bottom)
        }
    }

    fun onResume() {
        isPaused = false
        renderThread?.setPaused(false)
    }

    fun onPause() {
        isPaused = true
        renderThread?.setPaused(true)
    }

    private fun queueEvent(task: Runnable) {
        eventQueue.offer(task)
        renderThread?.wakeUp(markDirty = true)
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        stopRenderThread()
        renderThread = RenderThread(
            surfaceTexture = surface,
            initialWidth = width,
            initialHeight = height,
            renderer = renderer,
            eventQueue = eventQueue,
            initiallyPaused = isPaused,
        ).also { it.start() }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        renderThread?.onResize(width, height)
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        stopRenderThread()
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    override fun onDetachedFromWindow() {
        stopRenderThread()
        super.onDetachedFromWindow()
    }

    private fun stopRenderThread() {
        val thread = renderThread ?: return
        renderThread = null
        thread.requestExitAndWait()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                downTime = System.currentTimeMillis()
                val x = event.x
                val y = event.y
                queueEvent {
                    renderer.resetTrail()
                    renderer.brushAt(x, y)
                }
            }

            MotionEvent.ACTION_MOVE -> {
                val x = event.x
                val y = event.y
                queueEvent {
                    renderer.brushAt(x, y)
                }
            }

            MotionEvent.ACTION_UP -> {
                val dist = hypot(event.x - downX, event.y - downY)
                val elapsed = System.currentTimeMillis() - downTime
                queueEvent {
                    renderer.resetTrail()
                    if (dist < 24f && elapsed < 450L) {
                        renderer.fireBurst(1f)
                    }
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                queueEvent { renderer.resetTrail() }
            }
        }
        return true
    }

    private class RenderThread(
        private val surfaceTexture: SurfaceTexture,
        initialWidth: Int,
        initialHeight: Int,
        private val renderer: AsciiStreamRenderer,
        private val eventQueue: ConcurrentLinkedQueue<Runnable>,
        initiallyPaused: Boolean,
    ) : Thread("AsciiStreamGL") {

        private val lock = Object()
        private var shouldExit = false
        private var paused = initiallyPaused
        private var width = max(1, initialWidth)
        private var height = max(1, initialHeight)
        private var sizeChanged = true
        private var needsRedraw = true

        private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

        fun setPaused(value: Boolean) {
            synchronized(lock) {
                paused = value
                if (!value) needsRedraw = true
                lock.notifyAll()
            }
        }

        fun onResize(newWidth: Int, newHeight: Int) {
            synchronized(lock) {
                width = max(1, newWidth)
                height = max(1, newHeight)
                sizeChanged = true
                needsRedraw = true
                lock.notifyAll()
            }
        }

        fun wakeUp(markDirty: Boolean = false) {
            synchronized(lock) {
                if (markDirty) needsRedraw = true
                lock.notifyAll()
            }
        }

        fun requestExitAndWait() {
            synchronized(lock) {
                shouldExit = true
                paused = false
                lock.notifyAll()
            }
            runCatching { join(1000L) }
        }

        override fun run() {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY) }
            if (!initEgl()) {
                cleanupEgl()
                return
            }

            // Immediately post a valid #0A0A0A frame so the window/SurfaceSyncGroup completes in <5ms
            GLES30.glViewport(0, 0, width, height)
            GLES30.glClearColor(10f / 255f, 10f / 255f, 10f / 255f, 1f)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
            EGL14.eglSwapBuffers(eglDisplay, eglSurface)

            // Let initial MainActivity UI / RenderThread finish its first frame cleanly
            synchronized(lock) {
                if (!shouldExit) lock.wait(120L)
            }
            if (shouldExit) {
                cleanupEgl()
                return
            }

            val initialized = runCatching {
                renderer.onSurfaceCreated()
            }.onFailure { err ->
                Log.e("AsciiStreamGL", "Failed initializing shaders", err)
            }.isSuccess

            if (!initialized) {
                cleanupEgl()
                return
            }

            var emaFrameMs = 12f
            var frameCount = 0
            try {
                while (true) {
                    var currentW: Int
                    var currentH: Int
                    var needsResize: Boolean

                    var wasSleeping = false
                    synchronized(lock) {
                        while (!shouldExit && (paused || (!needsRedraw && !sizeChanged && renderer.isStaticSettled()))) {
                            wasSleeping = true
                            lock.wait()
                        }
                        if (shouldExit) return
                        currentW = width
                        currentH = height
                        needsResize = sizeChanged
                        sizeChanged = false
                        needsRedraw = false
                    }

                    if (wasSleeping) {
                        renderer.onResumeFromIdle()
                    }

                    while (true) {
                        val task = eventQueue.poll() ?: break
                        task.run()
                    }

                    if (needsResize) {
                        renderer.onSurfaceChanged(currentW, currentH)
                    }

                    val frameStartNs = System.nanoTime()
                    renderer.onDrawFrame()
                    EGL14.eglSwapBuffers(eglDisplay, eglSurface)

                    val frameMs = (System.nanoTime() - frameStartNs) / 1_000_000f
                    frameCount++
                    emaFrameMs = emaFrameMs * 0.85f + frameMs * 0.15f
                    val stepThreshold = if (renderer.isSoftwareGl) 85f else 48f
                    if (frameCount > 12 && emaFrameMs > stepThreshold) {
                        renderer.stepDownQualityIfNeeded()
                        emaFrameMs = 16f
                    }

                    // Yield cleanly so Compose HWUI and SurfaceFlinger never starve while
                    // still pacing hardware frames to a smooth 60 Hz.
                    if (!renderer.isStaticSettled()) {
                        val sleepMs = if (renderer.isSoftwareGl) {
                            max(36f, frameMs * 2f).coerceAtMost(180f)
                        } else {
                            (16.6f - frameMs).coerceIn(0.5f, 16f)
                        }
                        val waitMillis = sleepMs.toLong()
                        val waitNanos = ((sleepMs - waitMillis) * 1_000_000f).toInt().coerceIn(0, 999_999)
                        synchronized(lock) {
                            if (!shouldExit && !sizeChanged && !needsRedraw) {
                                lock.wait(waitMillis, waitNanos)
                            }
                        }
                    }
                }
            } catch (_: InterruptedException) {
                // Exit cleanly
            } finally {
                renderer.releaseGlResources()
                cleanupEgl()
            }
        }

        private fun initEgl(): Boolean {
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (eglDisplay == EGL14.EGL_NO_DISPLAY) return false

            val version = IntArray(2)
            if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
                return false
            }

            val configAttribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, 0,
                EGL14.EGL_STENCIL_SIZE, 0,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!EGL14.eglChooseConfig(eglDisplay, configAttribs, 0, configs, 0, 1, numConfigs, 0) ||
                numConfigs[0] <= 0 || configs[0] == null
            ) {
                return false
            }
            val config = configs[0]!!

            val contextAttribs = intArrayOf(
                EGL14.EGL_CONTEXT_CLIENT_VERSION,
                3,
                EGL14.EGL_NONE,
            )
            eglContext = EGL14.eglCreateContext(eglDisplay, config, EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
            if (eglContext == EGL14.EGL_NO_CONTEXT) {
                return false
            }

            val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
            eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, config, surfaceTexture, surfaceAttribs, 0)
            if (eglSurface == EGL14.EGL_NO_SURFACE) {
                return false
            }

            if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
                return false
            }
            return true
        }

        private fun cleanupEgl() {
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(
                    eglDisplay,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT,
                )
                if (eglSurface != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglDestroySurface(eglDisplay, eglSurface)
                    eglSurface = EGL14.EGL_NO_SURFACE
                }
                if (eglContext != EGL14.EGL_NO_CONTEXT) {
                    EGL14.eglDestroyContext(eglDisplay, eglContext)
                    eglContext = EGL14.EGL_NO_CONTEXT
                }
                EGL14.eglTerminate(eglDisplay)
                eglDisplay = EGL14.EGL_NO_DISPLAY
            }
        }
    }
}

private class RenderTarget(
    val width: Int,
    val height: Int,
    val fbo: Int,
    val texture: Int,
) {
    fun destroy() {
        GLES30.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
        GLES30.glDeleteTextures(1, intArrayOf(texture), 0)
    }
}

private class ShaderProgram(
    vertexSource: String,
    fragmentSource: String,
) {
    val id: Int
    private val uniformLocations = mutableMapOf<String, Int>()

    init {
        val vs = compile(GLES30.GL_VERTEX_SHADER, vertexSource)
        val fs = compile(GLES30.GL_FRAGMENT_SHADER, fragmentSource)
        id = GLES30.glCreateProgram()
        GLES30.glAttachShader(id, vs)
        GLES30.glAttachShader(id, fs)
        GLES30.glLinkProgram(id)
        val status = IntArray(1)
        GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES30.glGetProgramInfoLog(id)
            GLES30.glDeleteProgram(id)
            throw IllegalStateException("Shader link error: $log")
        }
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
    }

    fun destroy() {
        if (id != 0) GLES30.glDeleteProgram(id)
    }

    fun loc(name: String): Int = uniformLocations.getOrPut(name) {
        GLES30.glGetUniformLocation(id, name)
    }

    fun set1f(name: String, v: Float) = GLES30.glUniform1f(loc(name), v)
    fun set1i(name: String, v: Int) = GLES30.glUniform1i(loc(name), v)
    fun set2f(name: String, x: Float, y: Float) = GLES30.glUniform2f(loc(name), x, y)
    fun set3f(name: String, x: Float, y: Float, z: Float) = GLES30.glUniform3f(loc(name), x, y, z)
    fun set4f(name: String, x: Float, y: Float, z: Float, w: Float) = GLES30.glUniform4f(loc(name), x, y, z, w)

    private fun compile(type: Int, src: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, src)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES30.glGetShaderInfoLog(shader)
            GLES30.glDeleteShader(shader)
            throw IllegalStateException("Shader compile error: $log")
        }
        return shader
    }
}

private class AsciiStreamRenderer(private val context: Context) {
    @Volatile
    private var targetConfig = AsciiStreamConfig.forMode(AsciiStreamMode.STOP)

    var isSoftwareGl: Boolean = false
        private set

    private var maxInternalDim = 1440
    private var maxRenderScale = 0.78f
    private var bloomLevels = 3

    private var curSpeed = 0f
    private var curBeam = 1.6f
    private var curSheen = 1f
    private var curIntensity = 0.25f
    private var curGrain = 0.8f
    private var curPulseSpeed = 0f
    private var curBurstEvery = 0f
    private var curLabA = FloatArray(3)
    private var curLabB = FloatArray(3)
    private var initializedSmooth = false

    private var streamProg: ShaderProgram? = null
    private var downProg: ShaderProgram? = null
    private var upProg: ShaderProgram? = null
    private var compositeProg: ShaderProgram? = null

    private var quadVao = 0
    private var quadVbo = 0
    private var atlasTex = 0
    private var textTex = 0
    private var textLength = 0
    private var gridCols = AsciiStreamMath.COLUMNS
    private var gridRows = 1
    private var poolCount = 1

    private val lineALocs = IntArray(AsciiStreamMath.MAX_LINES)
    private val lineBLocs = IntArray(AsciiStreamMath.MAX_LINES)
    private val lineCLocs = IntArray(AsciiStreamMath.MAX_LINES)
    private val glintALocs = IntArray(AsciiStreamMath.MAX_LINES)
    private val glintBLocs = IntArray(AsciiStreamMath.MAX_LINES)
    private val bandALocs = IntArray(AsciiStreamMath.MAX_BANDS)
    private val bandBLocs = IntArray(AsciiStreamMath.MAX_BANDS)
    private val burstLocs = IntArray(AsciiStreamMath.BURSTS)

    private val geomBends = FloatArray(2)
    private val geomReach = FloatArray(2)
    private val hotRgb = FloatArray(3)
    private val azureRgb = FloatArray(3)
    private val warmRgb = FloatArray(3)
    private val creamRgb = FloatArray(3)
    private val labScratchA = FloatArray(3)
    private val labScratchB = FloatArray(3)
    private val rgbScratch = FloatArray(3)

    private var blurLeftPx = 0f
    private var blurTopPx = 0f
    private var blurRightPx = 0f
    private var blurBottomPx = 0f

    private var sceneTarget: RenderTarget? = null
    private val downTargets = mutableListOf<RenderTarget>()
    private val upTargets = mutableListOf<RenderTarget>()
    private var supportsHalfFloatFbo = false

    private var surfaceWidth = 1
    private var surfaceHeight = 1
    private var renderScale = 0.45f
    private var pixelDensity = 2f

    private var lastFrameNs = 0L
    private var clock = 0f
    private var flow = 0f
    private var drift = 0f
    private var grainSeed = 0f
    private var film = 0f
    private var filmClock = 0f
    private var swell = 0f
    private var sinceBurst = 0f
    private var intro = 0f

    private data class Burst(val born: Float, val power: Float)
    private val bursts = mutableListOf<Burst>()

    private var strands = AsciiStreamMath.arrange(5, 0.5f, 0)
    private val touchAge = FloatArray(AsciiStreamMath.MAX_LINES) { -1f }
    private val touchAt = FloatArray(AsciiStreamMath.MAX_LINES)
    private val touchWay = FloatArray(AsciiStreamMath.MAX_LINES)

    private var geomOriginX = 0f
    private var geomOriginY = 0f
    private var geomAxisX = 0f
    private var geomAxisY = -1f
    private var geomLength = 1f
    private val geomKappas = floatArrayOf(0f, 0f)
    private val geomWidest = floatArrayOf(1f, 1f)
    private var geomFrom = -0.2f

    private data class TrailSample(val side: Int, val w: Float, val lt: Float, val way: Float, val t: Float)
    private var trail: TrailSample? = null

    fun onResumeFromIdle() {
        lastFrameNs = System.nanoTime() - 16_666_666L
    }

    fun setTargetConfig(config: AsciiStreamConfig) {
        val oldMode = targetConfig.mode
        targetConfig = config
        if (oldMode == AsciiStreamMode.STOP && config.mode != AsciiStreamMode.STOP) {
            sinceBurst = 0f
            // Let speed, beam, and color ramp smoothly out of STOP without an abrupt burst jump.
            if (config.mode == AsciiStreamMode.ACTIVE_PULL || config.mode == AsciiStreamMode.ACTIVE_PUSH) {
                fireBurst(0.45f)
            }
        } else if (oldMode != config.mode &&
            (config.mode == AsciiStreamMode.ACTIVE_PULL || config.mode == AsciiStreamMode.ACTIVE_PUSH)
        ) {
            fireBurst(0.9f)
        }
    }

    fun setBlurRect(left: Float, top: Float, right: Float, bottom: Float) {
        blurLeftPx = left
        blurTopPx = top
        blurRightPx = right
        blurBottomPx = bottom
    }

    fun isStaticSettled(): Boolean {
        val cfg = targetConfig
        val speedSettled = abs(curSpeed) < 0.05f && abs(cfg.speed) < 0.05f
        val pulseSettled = curPulseSpeed < 0.05f && cfg.pulseSpeed < 0.05f
        val intensitySettled = abs(curIntensity - cfg.intensity) < 0.01f
        val beamSettled = abs(curBeam - cfg.beam) < 0.015f
        val sheenSettled = abs(curSheen - cfg.sheen) < 0.015f
        val grainSettled = abs(curGrain - cfg.grain) < 0.015f
        AsciiStreamMath.colorIntToLinearRgb(cfg.colorA, rgbScratch)
        AsciiStreamMath.toLab(rgbScratch, labScratchA)
        AsciiStreamMath.colorIntToLinearRgb(cfg.colorB, rgbScratch)
        AsciiStreamMath.toLab(rgbScratch, labScratchB)
        val colorSettled = abs(curLabA[0] - labScratchA[0]) < 0.006f &&
            abs(curLabA[1] - labScratchA[1]) < 0.006f &&
            abs(curLabA[2] - labScratchA[2]) < 0.006f &&
            abs(curLabB[0] - labScratchB[0]) < 0.006f &&
            abs(curLabB[1] - labScratchB[1]) < 0.006f &&
            abs(curLabB[2] - labScratchB[2]) < 0.006f
        val touchActive = touchAge.any { it >= 0f }
        return speedSettled &&
            pulseSettled &&
            intensitySettled &&
            beamSettled &&
            sheenSettled &&
            grainSettled &&
            colorSettled &&
            intro >= 1f &&
            bursts.isEmpty() &&
            !touchActive
    }

    fun stepDownQualityIfNeeded() {
        val floorDim = if (isSoftwareGl) 360 else 760
        if (maxInternalDim > floorDim) {
            maxInternalDim = max(floorDim, (maxInternalDim * 0.72f).toInt())
            maxRenderScale = if (isSoftwareGl) 0.38f else min(maxRenderScale, 0.60f)
            if (maxInternalDim <= 420) {
                bloomLevels = 2
                supportsHalfFloatFbo = false
            }
            if (surfaceWidth > 1 && surfaceHeight > 1) {
                rebuildRenderTargets(surfaceWidth, surfaceHeight)
            }
        }
    }

    fun fireBurst(power: Float = 1f) {
        if (power <= 0f) return
        if (bursts.size >= AsciiStreamMath.BURSTS) bursts.removeAt(0)
        bursts.add(Burst(clock, power))
        sinceBurst = 0f
    }

    fun resetTrail() {
        trail = null
    }

    fun brushAt(viewX: Float, viewY: Float) {
        val sx = (sceneTarget?.width ?: surfaceWidth).toFloat() / max(1, surfaceWidth)
        val sy = (sceneTarget?.height ?: surfaceHeight).toFloat() / max(1, surfaceHeight)
        val px = viewX * sx - geomOriginX
        val py = (surfaceHeight - viewY) * sy - geomOriginY
        val along = (px * geomAxisX + py * geomAxisY) / max(1f, geomLength)
        val across = (py * geomAxisX - px * geomAxisY) / max(1f, geomLength)
        if (along < 0.1f) {
            trail = null
            return
        }
        val side = if (across >= 0f) 0 else 1
        val kappa = geomKappas[side]
        val offset = abs(across)
        var z = offset
        if (kappa > 1e-4f) {
            val a = offset / (2f * kappa)
            val d = kotlin.math.sqrt(a * a + 1f / (27f * kappa * kappa * kappa))
            val c1 = cbrt((a + d).toDouble()).toFloat()
            val c2 = cbrt(max(0f, d - a).toDouble()).toFloat()
            z = (2f * a) / max(1e-5f, c1 * c1 + c1 * c2 + c2 * c2)
        }
        val here = TrailSample(side, z / along, ln(along), if (along < 0f) -1f else 1f, clock)
        val prev = trail
        trail = here
        if (prev == null || prev.way != here.way || here.t - prev.t > 0.25f) return

        if (here.side == prev.side) {
            sweep(here.side, prev.w, here.w, here.lt, here.way)
        } else {
            sweep(prev.side, 0f, prev.w, here.lt, here.way)
            sweep(here.side, 0f, here.w, here.lt, here.way)
        }
    }

    private fun sweep(side: Int, from: Float, to: Float, lt: Float, way: Float) {
        val low = min(from, to)
        val high = max(from, to)
        strands.forEachIndexed { index, item ->
            val s = if (item.side > 0f) 0 else 1
            if (s != side) return@forEachIndexed
            val at = item.at * geomWidest[side]
            if (at > low && at <= high) {
                if (touchAge[index] < 0f) {
                    touchAge[index] = 0f
                    touchAt[index] = lt
                    touchWay[index] = way
                } else if (touchWay[index] == way && touchAge[index] > 0.45f) {
                    touchAge[index] = 0.45f
                }
            }
        }
    }

    fun onSurfaceCreated() {
        pixelDensity = context.resources.displayMetrics.density.coerceIn(1f, 3f)
        val glRenderer = GLES30.glGetString(GLES30.GL_RENDERER).orEmpty()
        isSoftwareGl = glRenderer.contains("SwiftShader", ignoreCase = true) ||
            glRenderer.contains("llvmpipe", ignoreCase = true) ||
            glRenderer.contains("Emulator", ignoreCase = true) ||
            glRenderer.contains("Android Emulator", ignoreCase = true)

        if (isSoftwareGl) {
            maxInternalDim = 540
            maxRenderScale = 0.45f
            bloomLevels = 2
            supportsHalfFloatFbo = false
        } else {
            maxInternalDim = 1440
            maxRenderScale = 0.78f
            bloomLevels = 3
            supportsHalfFloatFbo = testHalfFloatRenderable()
        }

        streamProg = ShaderProgram(AsciiStreamShaders.PASS_VERTEX, AsciiStreamShaders.STREAM_FRAGMENT)
        downProg = ShaderProgram(AsciiStreamShaders.PASS_VERTEX, AsciiStreamShaders.DOWN_FRAGMENT)
        upProg = ShaderProgram(AsciiStreamShaders.PASS_VERTEX, AsciiStreamShaders.UP_FRAGMENT)
        compositeProg = ShaderProgram(AsciiStreamShaders.PASS_VERTEX, AsciiStreamShaders.COMPOSITE_FRAGMENT)
        resolveStreamUniformLocations()

        setupQuad()
        setupGlyphAtlas(targetConfig.characters, targetConfig.text)
        lastFrameNs = System.nanoTime()

        val initial = targetConfig
        curSpeed = initial.speed
        curBeam = initial.beam
        curSheen = initial.sheen
        curIntensity = initial.intensity
        curGrain = initial.grain
        curPulseSpeed = initial.pulseSpeed
        curBurstEvery = initial.burstEvery
        curLabA = AsciiStreamMath.toLab(AsciiStreamMath.colorIntToLinearRgb(initial.colorA))
        curLabB = AsciiStreamMath.toLab(AsciiStreamMath.colorIntToLinearRgb(initial.colorB))
        if (initial.mode == AsciiStreamMode.STOP) {
            intro = 1f
        }
        initializedSmooth = true
    }

    private fun resolveStreamUniformLocations() {
        val prog = streamProg ?: return
        for (i in 0 until AsciiStreamMath.MAX_LINES) {
            lineALocs[i] = prog.loc("uLineA[$i]")
            lineBLocs[i] = prog.loc("uLineB[$i]")
            lineCLocs[i] = prog.loc("uLineC[$i]")
            glintALocs[i] = prog.loc("uGlintA[$i]")
            glintBLocs[i] = prog.loc("uGlintB[$i]")
        }
        for (i in 0 until AsciiStreamMath.MAX_BANDS) {
            bandALocs[i] = prog.loc("uBandA[$i]")
            bandBLocs[i] = prog.loc("uBandB[$i]")
        }
        for (i in 0 until AsciiStreamMath.BURSTS) {
            burstLocs[i] = prog.loc("uBursts[$i]")
        }
    }

    fun onSurfaceChanged(width: Int, height: Int) {
        surfaceWidth = max(1, width)
        surfaceHeight = max(1, height)
        rebuildRenderTargets(surfaceWidth, surfaceHeight)
    }

    fun onDrawFrame() {
        val nowNs = System.nanoTime()
        val rawDt = ((nowNs - lastFrameNs) / 1_000_000_000.0).toFloat()
        lastFrameNs = nowNs
        val dt = rawDt.coerceIn(1f / 120f, 0.05f)

        val cfg = targetConfig
        smoothParameters(cfg, dt)
        advance(dt)

        val sceneOut = sceneTarget ?: return
        if (downTargets.isEmpty()) return

        renderStreamPass(cfg, sceneOut)
        renderBloomPasses(sceneOut)
        renderCompositePass(cfg, sceneOut)
    }

    fun releaseGlResources() {
        sceneTarget?.destroy()
        sceneTarget = null
        downTargets.forEach { it.destroy() }
        upTargets.forEach { it.destroy() }
        downTargets.clear()
        upTargets.clear()

        streamProg?.destroy()
        downProg?.destroy()
        upProg?.destroy()
        compositeProg?.destroy()
        streamProg = null
        downProg = null
        upProg = null
        compositeProg = null

        if (atlasTex != 0 || textTex != 0) {
            GLES30.glDeleteTextures(2, intArrayOf(atlasTex, textTex), 0)
            atlasTex = 0
            textTex = 0
        }
        if (quadVbo != 0) {
            GLES30.glDeleteBuffers(1, intArrayOf(quadVbo), 0)
            quadVbo = 0
        }
        if (quadVao != 0) {
            GLES30.glDeleteVertexArrays(1, intArrayOf(quadVao), 0)
            quadVao = 0
        }
    }

    private fun smoothParameters(cfg: AsciiStreamConfig, dt: Float) {
        val motionAlpha = 1f - exp(-dt * 3.2f)
        val visualAlpha = 1f - exp(-dt * 3.8f)
        if (!initializedSmooth) {
            initializedSmooth = true
            curSpeed = cfg.speed
            curBeam = cfg.beam
            curSheen = cfg.sheen
            curIntensity = cfg.intensity
            curGrain = cfg.grain
            curPulseSpeed = cfg.pulseSpeed
            curBurstEvery = cfg.burstEvery
            AsciiStreamMath.colorIntToLinearRgb(cfg.colorA, rgbScratch)
            curLabA = AsciiStreamMath.toLab(rgbScratch)
            AsciiStreamMath.colorIntToLinearRgb(cfg.colorB, rgbScratch)
            curLabB = AsciiStreamMath.toLab(rgbScratch)
            return
        }
        curSpeed = AsciiStreamMath.lerp(curSpeed, cfg.speed, motionAlpha)
        curBeam = AsciiStreamMath.lerp(curBeam, cfg.beam, visualAlpha)
        curSheen = AsciiStreamMath.lerp(curSheen, cfg.sheen, visualAlpha)
        curIntensity = AsciiStreamMath.lerp(curIntensity, cfg.intensity, visualAlpha)
        curGrain = AsciiStreamMath.lerp(curGrain, cfg.grain, visualAlpha)
        curPulseSpeed = AsciiStreamMath.lerp(curPulseSpeed, cfg.pulseSpeed, motionAlpha)
        curBurstEvery = cfg.burstEvery

        AsciiStreamMath.colorIntToLinearRgb(cfg.colorA, rgbScratch)
        AsciiStreamMath.toLab(rgbScratch, labScratchA)
        AsciiStreamMath.colorIntToLinearRgb(cfg.colorB, rgbScratch)
        AsciiStreamMath.toLab(rgbScratch, labScratchB)
        for (i in 0..2) {
            curLabA[i] = AsciiStreamMath.lerp(curLabA[i], labScratchA[i], visualAlpha)
            curLabB[i] = AsciiStreamMath.lerp(curLabB[i], labScratchB[i], visualAlpha)
        }
    }

    private fun advance(dt: Float) {
        clock += dt
        grainSeed = (grainSeed + 0.618034f) % 1f
        filmClock += dt
        if (filmClock >= 1f / 24f) {
            filmClock = 0f
            film = (film + 1f) % 97f
        }
        flow += dt * curSpeed
        drift += dt * 0.055f * curPulseSpeed

        for (k in 0 until AsciiStreamMath.MAX_LINES) {
            if (touchAge[k] < 0f) continue
            touchAge[k] += dt
            touchAt[k] += dt * 0.5f
            if (touchAge[k] > 1.7f || touchAt[k] > 0.5f) {
                touchAge[k] = -1f
            }
        }
        swell = sin(clock * 0.31f) + 0.5f * sin(clock * 0.53f + 1.7f)
        if (intro < 1f) {
            intro = min(1f, intro + dt / AsciiStreamMath.INTRO_SECONDS)
        }
        while (bursts.isNotEmpty() && geomFrom + (clock - bursts[0].born) * 0.5f > 1.7f) {
            bursts.removeAt(0)
        }
        sinceBurst += dt
        if (curBurstEvery > 0f && sinceBurst >= curBurstEvery) {
            fireBurst(1f)
        } else if (curBurstEvery <= 0f) {
            sinceBurst = 0f
        }
    }

    private fun renderStreamPass(cfg: AsciiStreamConfig, outTarget: RenderTarget) {
        val prog = streamProg ?: return
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, outTarget.fbo)
        GLES30.glViewport(0, 0, outTarget.width, outTarget.height)
        GLES30.glUseProgram(prog.id)

        val w = outTarget.width.toFloat()
        val h = outTarget.height.toFloat()
        val scaledDensity = pixelDensity * renderScale

        // Always rotated 90 degrees vertically and centered horizontally
        val turn = cfg.angle * AsciiStreamMath.RAD + (PI / 2.0).toFloat()
        val ox = cfg.originX.coerceIn(-2f, 2f)
        val oy = cfg.originY.coerceIn(-2f, 2f)
        val originX = w / 2f + (-oy * w) / 2f
        val originY = h / 2f - (ox * h) / 2f
        val axisX = cos(turn)
        val axisY = -sin(turn)

        var fore = 1f
        var back = 0f
        var above = 1f
        var below = 1f
        for (corner in 0 until 4) {
            val cx = if ((corner and 1) != 0) w else 0f
            val cy = if ((corner and 2) != 0) h else 0f
            val dx = cx - originX
            val dy = cy - originY
            val along = dx * axisX + dy * axisY
            val across = dy * axisX - dx * axisY
            fore = max(fore, along)
            back = max(back, -along)
            above = max(above, across)
            below = max(below, -across)
        }
        val length = fore
        val row = cfg.size.coerceIn(6f, 64f) *
            (length / scaledDensity / 1000f).pow(0.6f).coerceIn(0.8f, 1.6f) * scaledDensity
        val aspect = 0.9f * cfg.spacing.coerceIn(0.8f, 3f)
        val spread = cfg.spread.coerceIn(0.1f, 3f) * (1f + 0.012f * swell)
        val curve = cfg.curve.coerceIn(0f, 4f)
        val skew = cfg.skew.coerceIn(-1f, 1f)
        geomBends[0] = curve * (1f + skew)
        geomBends[1] = curve * (1f - skew)
        geomReach[0] = 1.45f * spread * (1f + 0.35f * skew) * above
        geomReach[1] = 1.45f * spread * (1f - 0.35f * skew) * below
        geomWidest[0] = geomReach[0] / (length * (1f + geomBends[0]))
        geomWidest[1] = geomReach[1] / (length * (1f + geomBends[1]))
        geomKappas[0] = geomBends[0] / max(1e-6f, geomWidest[0] * geomWidest[0])
        geomKappas[1] = geomBends[1] / max(1e-6f, geomWidest[1] * geomWidest[1])

        geomOriginX = originX
        geomOriginY = originY
        geomAxisX = axisX
        geomAxisY = axisY
        geomLength = length

        val most = cfg.rows.coerceIn(1, 12)
        val lit = cfg.ignite.coerceIn(0f, 3f)
        var bands = 0

        strands.forEachIndexed { index, item ->
            val k = if (item.side > 0f) 0 else 1
            val at = item.at * geomWidest[k]
            GLES30.glUniform4f(lineALocs[index], item.side * at, item.level, item.thick, item.tone)
            GLES30.glUniform4f(
                lineBLocs[index],
                item.out * geomWidest[k],
                item.outLevel,
                item.inn * geomWidest[k],
                item.innLevel,
            )
            GLES30.glUniform4f(lineCLocs[index], item.drift, item.outTone, index * 2.399f, item.hot)

            val age = touchAge[index]
            val level = if (age < 0f) {
                0f
            } else {
                AsciiStreamMath.smooth(0f, 0.16f, age) *
                    (1f - AsciiStreamMath.smooth(0.45f, 1.7f, age)) *
                    (1f - AsciiStreamMath.smooth(0.2f, 0.5f, touchAt[index]))
            }
            for (n in 0..1) {
                val twin = if (n == 1 && item.glints.size < 2 && item.band != null) item.glints.firstOrNull() else null
                val g = item.glints.getOrNull(n) ?: twin
                val extra = if (n == 0) touchAt[index] else 1.1f * lit * level * touchWay[index]
                val loc = if (n == 0) glintALocs[index] else glintBLocs[index]
                if (g == null) {
                    GLES30.glUniform4f(loc, 0f, 1f, 0f, extra)
                } else {
                    val start = (ln(g.at) - AsciiStreamMath.GLINT_FROM) / AsciiStreamMath.GLINT_SPAN +
                        (if (twin != null) 0.5f else 0f)
                    val phase = (((start + drift * g.pace) % 1f) + 1f) % 1f
                    val where = exp(AsciiStreamMath.GLINT_FROM + phase * AsciiStreamMath.GLINT_SPAN)
                    val limit = if (item.at < 0.4f) 0.85f else 9f
                    val amp = g.amp *
                        (if (twin != null) 0.9f else 1f) *
                        AsciiStreamMath.smooth(0.1f, 0.4f, phase) *
                        (1f - AsciiStreamMath.smooth(0.9f, 1f, phase)) *
                        (1f - AsciiStreamMath.smooth(0.6f * limit, limit, where))
                    GLES30.glUniform4f(
                        loc,
                        AsciiStreamMath.GLINT_FROM + phase * AsciiStreamMath.GLINT_SPAN,
                        g.span,
                        amp,
                        extra,
                    )
                }
            }
            val band = item.band
            if (band != null && bands < AsciiStreamMath.MAX_BANDS) {
                val centre = ((band.first + band.second) / 2f) * geomWidest[k]
                val grow = 1f + 3f * geomKappas[k] * centre * centre
                val scale = (length * grow) / kotlin.math.sqrt(1f + centre * centre * grow * grow)
                val count = min(most, ((band.second - band.first) * geomWidest[k] * scale / row + 0.15f).toInt())
                if (count >= 1) {
                    val half = (count * row) / (2f * scale)
                    GLES30.glUniform4f(
                        bandALocs[bands],
                        item.side * (centre - half),
                        centre + half,
                        count.toFloat(),
                        (40 + index * 16).toFloat(),
                    )
                    GLES30.glUniform4f(
                        bandBLocs[bands],
                        0.9f * item.level,
                        if (item.at < 0.4f) 0.4f else 9f,
                        if (item.at < 0.4f) 0.5f else 1f,
                        index.toFloat(),
                    )
                    bands++
                }
            }
        }

        prog.set1i("uLineCount", strands.size)
        prog.set1i("uBandCount", bands)
        prog.set2f("uResolution", w, h)
        prog.set2f("uOrigin", originX, originY)
        prog.set2f("uAxis", axisX, axisY)
        prog.set1f("uLength", length)
        prog.set1f("uBack", -back / length)
        prog.set1f("uPixel", scaledDensity)
        prog.set1f("uUnit", length / 1750f)
        prog.set1f("uThick", (length / scaledDensity / 1000f).coerceIn(0.7f, 2.2f).pow(0.7f))
        prog.set1f("uFunnel", 0f)
        prog.set2f("uKappa", geomKappas[0], geomKappas[1])
        prog.set2f("uWide", geomWidest[0], geomWidest[1])
        prog.set1f("uRow", row)
        prog.set1f("uAspect", aspect)
        prog.set1f("uScramble", cfg.scramble.coerceIn(0f, 1f))
        prog.set1f("uShuffle", cfg.shuffle.coerceIn(0f, 30f))
        prog.set1f("uTime", clock)
        prog.set1f("uFlow", flow)
        prog.set1f("uVariance", cfg.variance.coerceIn(0f, 1f))
        prog.set1f("uGlyphs", cfg.glyphs.coerceIn(0f, 3f))
        prog.set1f("uPulse", cfg.pulse.coerceIn(0f, 3f))
        prog.set1f("uSheen", curSheen.coerceIn(0f, 3f))
        prog.set1f("uBeam", curBeam.coerceIn(0f, 3f))
        prog.set1f("uFade", cfg.fade.coerceIn(0f, 1f))
        prog.set1f("uSeed", (cfg.seed * 7919).toFloat())
        prog.set1f("uIntro", intro)
        prog.set1f("uWhite", 1f)
        prog.set1f("uFlip", if (axisX < -1e-4f) -1f else 1f)

        prog.set3f("uLabA", curLabA[0], curLabA[1], curLabA[2])
        prog.set3f("uLabB", curLabB[0], curLabB[1], curLabB[2])

        val chromaA = hypot(curLabA[1], curLabA[2])
        val hueA = atan2(curLabA[2], curLabA[1])
        fun toward(targetDeg: Float): Float {
            val t = targetDeg * AsciiStreamMath.RAD
            return atan2(sin(t - hueA), cos(t - hueA))
        }
        val yellow = toward(100f)
        val cyan = toward(200f)
        val lighter = (if (abs(yellow) < abs(cyan)) yellow else cyan) * min(1f, chromaA / 0.1f)
        AsciiStreamMath.shadeInto(
            lightness = curLabA[0] + (1f - curLabA[0]) * 0.62f,
            chroma = chromaA * 0.55f,
            hue = hueA + lighter.coerceIn(-0.5f, 0.5f),
            out = hotRgb,
        )
        prog.set3f("uHot", hotRgb[0], hotRgb[1], hotRgb[2])
        AsciiStreamMath.shadeInto(
            lightness = min(0.78f, curLabA[0] + 0.2f),
            chroma = chromaA * 0.62f,
            hue = hueA + lighter.coerceIn(-0.36f, 0.36f),
            out = azureRgb,
        )
        prog.set3f("uAzure", azureRgb[0], azureRgb[1], azureRgb[2])

        val hueB = atan2(curLabB[2], curLabB[1])
        val turned = (((hueB + 75f * AsciiStreamMath.RAD) % AsciiStreamMath.TAU) + AsciiStreamMath.TAU) % AsciiStreamMath.TAU
        val hueWarm = if (turned > 100f * AsciiStreamMath.RAD && turned < 200f * AsciiStreamMath.RAD) {
            hueB - 50f * AsciiStreamMath.RAD
        } else {
            hueB + 75f * AsciiStreamMath.RAD
        }
        val chromaB = hypot(curLabB[1], curLabB[2])
        val vivid = AsciiStreamMath.smooth(0.015f, 0.07f, max(chromaA, chromaB))
        AsciiStreamMath.shadeInto(0.7f, max(chromaB * 0.9f, 0.18f) * vivid, hueWarm, warmRgb)
        val creamTurn = atan2(
            sin(90f * AsciiStreamMath.RAD - hueWarm),
            cos(90f * AsciiStreamMath.RAD - hueWarm),
        ).coerceIn(-52f * AsciiStreamMath.RAD, 52f * AsciiStreamMath.RAD)
        AsciiStreamMath.shadeInto(0.95f, 0.065f * vivid, hueWarm + creamTurn, creamRgb)
        prog.set3f("uWarm", warmRgb[0], warmRgb[1], warmRgb[2])
        prog.set3f("uCream", creamRgb[0], creamRgb[1], creamRgb[2])

        val strength = cfg.burst.coerceIn(0f, 4f)
        var arrived = 0f
        for (i in 0 until AsciiStreamMath.BURSTS) {
            val item = bursts.getOrNull(i)
            val front = if (item != null) geomFrom + (clock - item.born) * 0.5f else -9f
            val power = if (item != null) {
                item.power * strength *
                    AsciiStreamMath.smooth(geomFrom, geomFrom + 0.25f, front) *
                    (1f - AsciiStreamMath.smooth(0.9f, 1.25f, front))
            } else {
                0f
            }
            GLES30.glUniform3f(
                burstLocs[i],
                front,
                power,
                0.14f + 0.08f * max(0f, front - geomFrom),
            )
            if (item != null) {
                arrived += item.power * strength * exp(-((front - 1.02f) / 0.3f).pow(2f))
            }
        }
        prog.set1f(
            "uFlare",
            cfg.flare.coerceIn(0f, 3f) * (1f + 0.04f * swell + 0.2f * min(arrived, 2f)),
        )

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, atlasTex)
        prog.set1i("uAtlas", 0)
        prog.set4f("uGrid", gridCols.toFloat(), gridRows.toFloat(), poolCount.toFloat(), AsciiStreamMath.CELL_HEIGHT.toFloat())

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textTex)
        prog.set1i("uText", 1)
        prog.set1f("uTextLength", textLength.toFloat())

        drawQuad()
    }

    private fun renderBloomPasses(sceneOut: RenderTarget) {
        val dProg = downProg ?: return
        val uProg = upProg ?: return
        var source = sceneOut
        GLES30.glUseProgram(dProg.id)
        downTargets.forEachIndexed { index, target ->
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, target.fbo)
            GLES30.glViewport(0, 0, target.width, target.height)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, source.texture)
            dProg.set1i("uSource", 0)
            dProg.set2f("uTexel", 1f / source.width, 1f / source.height)
            dProg.set1f("uFirst", if (index == 0) 1f else 0f)
            dProg.set1f("uThreshold", 0.75f)
            drawQuad()
            source = target
        }

        var accumulated = downTargets.last()
        GLES30.glUseProgram(uProg.id)
        for (k in downTargets.size - 2 downTo 0) {
            val out = upTargets[k]
            val base = downTargets[k]
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, out.fbo)
            GLES30.glViewport(0, 0, out.width, out.height)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, accumulated.texture)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, base.texture)
            uProg.set1i("uSource", 0)
            uProg.set1i("uBase", 1)
            uProg.set2f("uTexel", 1f / accumulated.width, 1f / accumulated.height)
            uProg.set1f("uKeep", 0.62f)
            drawQuad()
            accumulated = out
        }
    }

    private fun renderCompositePass(cfg: AsciiStreamConfig, sceneOut: RenderTarget) {
        val cProg = compositeProg ?: return
        val bloomOut = upTargets.firstOrNull() ?: downTargets.first()
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, surfaceWidth, surfaceHeight)
        GLES30.glUseProgram(cProg.id)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, sceneOut.texture)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, bloomOut.texture)

        AsciiStreamMath.colorIntToLinearRgb(cfg.backgroundColor, rgbScratch)
        cProg.set1i("uScene", 0)
        cProg.set1i("uBloom", 1)
        cProg.set3f("uBackdrop", rgbScratch[0], rgbScratch[1], rgbScratch[2])
        cProg.set1f("uGlow", cfg.glow.coerceIn(0f, 4f) * 0.4f)
        cProg.set1f("uExposure", curIntensity.coerceIn(0f, 4f))
        cProg.set1f("uInk", 0f)
        cProg.set1f("uGrain", curGrain.coerceIn(0f, 1f))
        cProg.set1f("uFilm", film)
        cProg.set1f("uSeed", grainSeed)

        val rectWidth = blurRightPx - blurLeftPx
        val rectHeight = blurBottomPx - blurTopPx
        val hasBlurRect = rectWidth > 0.5f && rectHeight > 0.5f
        val bottomLeftY = if (hasBlurRect) surfaceHeight - blurBottomPx else 0f
        cProg.set4f(
            "uBlurRect",
            if (hasBlurRect) blurLeftPx else 0f,
            bottomLeftY,
            if (hasBlurRect) rectWidth else 0f,
            if (hasBlurRect) rectHeight else 0f,
        )
        cProg.set2f("uSurfaceSize", surfaceWidth.toFloat(), surfaceHeight.toFloat())
        cProg.set1f(
            "uBlurRadius",
            if (hasBlurRect) BLUR_RADIUS_DP * pixelDensity else 0f,
        )
        drawQuad()
    }

    private fun setupQuad() {
        val vertices = floatArrayOf(
            -1f,
            -1f,
            1f,
            -1f,
            -1f,
            1f,
            1f,
            1f,
        )
        val buffer: FloatBuffer = ByteBuffer
            .allocateDirect(vertices.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .put(vertices)
        buffer.position(0)

        val vaos = IntArray(1)
        val vbos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        GLES30.glGenBuffers(1, vbos, 0)
        quadVao = vaos[0]
        quadVbo = vbos[0]

        GLES30.glBindVertexArray(quadVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, vertices.size * 4, buffer, GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glBindVertexArray(0)
    }

    private fun drawQuad() {
        GLES30.glBindVertexArray(quadVao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindVertexArray(0)
    }

    private fun setupGlyphAtlas(characters: String, text: String) {
        val pool = characters.map { it.toString() }.filter { it.isNotBlank() }.distinct().take(64).toMutableList()
        if (pool.isEmpty()) {
            pool.add("0")
            pool.add("1")
        }
        val words = text.map { it.toString() }.take(255)
        val all = pool.toMutableList()
        words.forEach { ch ->
            if (ch.isNotBlank() && !all.contains(ch) && all.size < 128) {
                all.add(ch)
            }
        }
        poolCount = pool.size
        gridCols = AsciiStreamMath.COLUMNS
        gridRows = ceil(all.size / gridCols.toDouble()).toInt().coerceAtLeast(1)

        val bitmap = Bitmap.createBitmap(
            gridCols * AsciiStreamMath.CELL_WIDTH,
            gridRows * AsciiStreamMath.CELL_HEIGHT,
            Bitmap.Config.ARGB_8888,
        )
        val canvas = Canvas(bitmap)
        canvas.drawColor(AndroidColor.BLACK)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textSize = 100f
        }
        val bounds = Rect()
        paint.getTextBounds("HX08", 0, 4, bounds)
        val cap = max(1, bounds.height()).toFloat()
        val tall = AsciiStreamMath.CELL_HEIGHT * 0.54f
        paint.textSize = (tall / cap) * 100f

        all.forEachIndexed { index, glyph ->
            val measured = max(1f, paint.measureText(glyph))
            val fit = min(1f, (AsciiStreamMath.CELL_WIDTH * 0.92f) / measured)
            val cx = (index % gridCols) * AsciiStreamMath.CELL_WIDTH + AsciiStreamMath.CELL_WIDTH / 2f
            val cy = (index / gridCols) * AsciiStreamMath.CELL_HEIGHT + (AsciiStreamMath.CELL_HEIGHT + tall) / 2f
            canvas.save()
            canvas.translate(cx, cy)
            canvas.scale(fit, 1f)
            canvas.drawText(glyph, 0f, 0f, paint)
            canvas.restore()
        }

        val texIds = IntArray(2)
        GLES30.glGenTextures(2, texIds, 0)
        atlasTex = texIds[0]
        textTex = texIds[1]

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, atlasTex)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        bitmap.recycle()

        textLength = words.size
        val textData = if (words.isEmpty()) {
            byteArrayOf(255.toByte())
        } else {
            ByteArray(words.size) { i ->
                val ch = words[i]
                val idx = if (ch.isNotBlank()) all.indexOf(ch) else -1
                if (idx < 0) 255.toByte() else idx.toByte()
            }
        }
        val buf = ByteBuffer.allocateDirect(textData.size).order(ByteOrder.nativeOrder()).put(textData)
        buf.position(0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textTex)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D,
            0,
            GLES30.GL_R8,
            textData.size,
            1,
            0,
            GLES30.GL_RED,
            GLES30.GL_UNSIGNED_BYTE,
            buf,
        )
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 4)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
    }

    private fun testHalfFloatRenderable(): Boolean {
        val target = createTarget(4, 4, useHalfFloat = true)
        return if (target != null) {
            target.destroy()
            true
        } else {
            false
        }
    }

    private fun rebuildRenderTargets(w: Int, h: Int) {
        sceneTarget?.destroy()
        downTargets.forEach { it.destroy() }
        upTargets.forEach { it.destroy() }
        downTargets.clear()
        upTargets.clear()

        val longest = max(1, max(w, h))
        renderScale = min(maxRenderScale, maxInternalDim.toFloat() / longest.toFloat()).coerceIn(0.25f, 0.85f)
        val rw = max(1, (w * renderScale).toInt())
        val rh = max(1, (h * renderScale).toInt())

        sceneTarget = createTarget(rw, rh, supportsHalfFloatFbo) ?: createTarget(rw, rh, false)
        // Start bloom pyramid 1/4 res of sceneTarget when sceneTarget is high-res so bloom remains lightweight
        val bloomShift = if (max(rw, rh) > 720) 1 else 0
        for (k in 1..bloomLevels) {
            val lw = max(1, rw shr (k + bloomShift))
            val lh = max(1, rh shr (k + bloomShift))
            val down = createTarget(lw, lh, supportsHalfFloatFbo) ?: createTarget(lw, lh, false)
            val up = createTarget(lw, lh, supportsHalfFloatFbo) ?: createTarget(lw, lh, false)
            if (down != null && up != null) {
                downTargets.add(down)
                upTargets.add(up)
            }
        }
    }

    companion object {
        private const val BLUR_RADIUS_DP = 14f
    }

    private fun createTarget(w: Int, h: Int, useHalfFloat: Boolean): RenderTarget? {
        val fbos = IntArray(1)
        val textures = IntArray(1)
        GLES30.glGenFramebuffers(1, fbos, 0)
        GLES30.glGenTextures(1, textures, 0)

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[0])
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        val internalFormat = if (useHalfFloat) GLES30.GL_RGBA16F else GLES30.GL_RGBA8
        val type = if (useHalfFloat) GLES30.GL_HALF_FLOAT else GLES30.GL_UNSIGNED_BYTE
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, internalFormat, w, h, 0, GLES30.GL_RGBA, type, null)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbos[0])
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, textures[0], 0)
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)

        return if (status == GLES30.GL_FRAMEBUFFER_COMPLETE) {
            RenderTarget(w, h, fbos[0], textures[0])
        } else {
            GLES30.glDeleteFramebuffers(1, fbos, 0)
            GLES30.glDeleteTextures(1, textures, 0)
            null
        }
    }
}
