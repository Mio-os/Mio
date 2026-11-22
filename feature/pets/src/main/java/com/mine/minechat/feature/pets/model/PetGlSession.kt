package com.mine.minechat.feature.pets.model

import android.graphics.SurfaceTexture
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import com.arkueid.alive2d.Live2D
import com.arkueid.alive2d.Live2DModel
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.roundToInt

internal data class PetHitSnapshot(
    val bounds: FloatArray,
    val scaleX: Float,
    val scaleY: Float,
)

/**
 * 进程级单线程 Live2D 渲染会话：
 * - 独立持有 EGLContext、Live2DModel 与动作状态机，不绑定单个 TextureView 生命周期；
 * - 宿主在应用内顶层 Box 与后台系统悬浮窗之间切换时，只热替换 EGL WindowSurface，
 *   无需重新解析模型或上传贴图，保持动作、物理、视线与口型连续不中断。
 */
internal class PetGlSession {
    @Volatile
    var volumeProvider: () -> Float = { 0f }

    private val glHandler = Handler(HandlerThread("MineChat Live2D").apply { start() }.looper)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val egl = PetEgl()
    private val scheduler = PetMotionScheduler { volumeProvider() }

    private var engineReady = false
    private var model: Live2DModel? = null
    private var resolutionCap: Int? = null
    private var activeToken: Any? = null
    private var activeTexture: SurfaceTexture? = null
    private var hostViewW = 0
    private var hostViewH = 0
    private var hostBufW = 0
    private var hostBufH = 0
    private var paused = false
    private var previousMillis = 0L
    private var lastBoundsMillis = 0L

    @Volatile
    private var hitSnapshot: PetHitSnapshot? = null

    private val frameRunnable = Runnable { renderLoop() }

    fun loadModel(
        asset: PetModel,
        resolution: Int?,
        nominalHeightPx: Int,
        onLoaded: (PetEnvelope.WindowFit) -> Unit,
        onError: (Throwable) -> Unit,
    ) {
        glHandler.post {
            try {
                glHandler.removeCallbacks(frameRunnable)
                PetMotionMapper.patchMissingDeclarations(asset.manifest)
                egl.ensureContext()
                if (!engineReady) {
                    Live2D.init()
                    Live2D.setLogEnable(false)
                    engineReady = true
                }
                destroyCurrentModel()
                val loaded = Live2DModel()
                if (!loaded.loadModelJson(asset.manifest.absolutePath)) {
                    loaded.destroy()
                    error("Live2D 模型无效")
                }
                val fit = PetEnvelope.obtain(asset.manifest, loaded)?.solveWindow(nominalHeightPx)
                    ?: PetEnvelope.WindowFit(nominalHeightPx, nominalHeightPx, FallbackScale, 0f, 0f)
                loaded.setScale(fit.scale)
                loaded.setOffset(fit.offsetX, fit.offsetY)
                loaded.createRenderer(MaskBuffers)
                scheduler.reset(loaded, asset.mouthParameters)
                model = loaded
                resolutionCap = resolution
                hitSnapshot = null
                previousMillis = SystemClock.uptimeMillis()
                lastBoundsMillis = 0L

                if (activeToken != null && egl.hasWindowSurface && hostViewW > 0 && hostViewH > 0) {
                    val (bw, bh) = bufferDimensions(hostViewW, hostViewH, resolutionCap)
                    hostBufW = bw
                    hostBufH = bh
                    activeTexture?.setDefaultBufferSize(bw, bh)
                    resizeViewport(bw, bh)
                    if (!paused) {
                        drawSingleFrame(forceBounds = true)
                        scheduleNextFrame(SystemClock.uptimeMillis())
                    }
                }
                mainHandler.post { onLoaded(fit) }
            } catch (e: Throwable) {
                MineLog.w("Pets", "Live2D 模型加载失败", e)
                destroyCurrentModel()
                mainHandler.post { onError(e) }
            }
        }
    }

    fun attachHost(
        token: Any,
        texture: SurfaceTexture,
        viewWidth: Int,
        viewHeight: Int,
        onFirstFrame: () -> Unit,
        onError: (Throwable) -> Unit,
    ) {
        glHandler.post {
            try {
                if (model == null) return@post
                glHandler.removeCallbacks(frameRunnable)
                val (bw, bh) = bufferDimensions(viewWidth, viewHeight, resolutionCap)
                texture.setDefaultBufferSize(bw, bh)
                egl.attachWindow(texture)
                activeToken = token
                activeTexture = texture
                hostViewW = viewWidth
                hostViewH = viewHeight
                hostBufW = bw
                hostBufH = bh
                resizeViewport(bw, bh)
                previousMillis = SystemClock.uptimeMillis()
                if (drawSingleFrame(forceBounds = true)) {
                    mainHandler.post { onFirstFrame() }
                    if (!paused) scheduleNextFrame(SystemClock.uptimeMillis())
                } else {
                    mainHandler.post { onError(IllegalStateException("Live2D 绘制表面失效")) }
                }
            } catch (e: Throwable) {
                MineLog.w("Pets", "Live2D 绑定渲染表面失败", e)
                if (activeToken === token) {
                    activeToken = null
                    activeTexture = null
                    egl.detachWindow()
                }
                mainHandler.post { onError(e) }
            }
        }
    }

    fun resizeHost(token: Any, texture: SurfaceTexture, viewWidth: Int, viewHeight: Int) {
        glHandler.post {
            if (activeToken !== token || !egl.hasWindowSurface || viewWidth <= 0 || viewHeight <= 0) return@post
            val (bw, bh) = bufferDimensions(viewWidth, viewHeight, resolutionCap)
            hostViewW = viewWidth
            hostViewH = viewHeight
            if (bw != hostBufW || bh != hostBufH) {
                hostBufW = bw
                hostBufH = bh
                texture.setDefaultBufferSize(bw, bh)
                resizeViewport(bw, bh)
            }
        }
    }

    fun detachHost(token: Any, textureToRelease: SurfaceTexture?) {
        glHandler.post {
            if (activeToken === token) {
                glHandler.removeCallbacks(frameRunnable)
                activeToken = null
                activeTexture = null
                egl.detachWindow()
            }
            runCatching { textureToRelease?.release() }
        }
    }

    fun setPaused(shouldPause: Boolean) {
        glHandler.post {
            if (paused == shouldPause) return@post
            paused = shouldPause
            glHandler.removeCallbacks(frameRunnable)
            if (!paused && activeToken != null && egl.hasWindowSurface && model != null) {
                previousMillis = SystemClock.uptimeMillis()
                glHandler.post(frameRunnable)
            }
        }
    }

    fun lookAt(direction: PetGaze.Direction) {
        glHandler.post { model?.dragScene(direction.x, direction.y) }
    }

    fun isPointOnPet(viewX: Float, viewY: Float, slopPx: Float): Boolean {
        val snapshot = hitSnapshot ?: return true
        val bounds = snapshot.bounds
        if (bounds.size < 4) return true
        var i = 0
        while (i + 3 < bounds.size) {
            val left = bounds[i] * snapshot.scaleX - slopPx
            val top = bounds[i + 1] * snapshot.scaleY - slopPx
            val right = bounds[i + 2] * snapshot.scaleX + slopPx
            val bottom = bounds[i + 3] * snapshot.scaleY + slopPx
            if (viewX in left..right && viewY in top..bottom) return true
            i += 4
        }
        return false
    }

    fun release() {
        glHandler.post {
            glHandler.removeCallbacks(frameRunnable)
            activeToken = null
            activeTexture = null
            paused = false
            hitSnapshot = null
            destroyCurrentModel()
            if (engineReady) {
                runCatching { Live2D.glRelease() }
                runCatching { Live2D.dispose() }
                engineReady = false
            }
            egl.releaseAll()
        }
    }

    suspend fun awaitIdle() = suspendCancellableCoroutine<Unit> { continuation ->
        glHandler.post { continuation.resume(Unit) }
    }

    private fun renderLoop() {
        if (paused || activeToken == null || !egl.hasWindowSurface || model == null) return
        val now = SystemClock.uptimeMillis()
        if (drawSingleFrame(forceBounds = false)) {
            scheduleNextFrame(now)
        }
    }

    private fun drawSingleFrame(forceBounds: Boolean): Boolean {
        val current = model ?: return false
        val now = SystemClock.uptimeMillis()
        val delta = ((now - previousMillis) / 1000f).coerceAtLeast(0f)
        previousMillis = now
        Live2D.clearBuffer()
        scheduler.step(current, delta)
        current.draw()
        val swapped = egl.swap()
        if (swapped && (forceBounds || now - lastBoundsMillis >= HitBoundsIntervalMillis)) {
            lastBoundsMillis = now
            refreshHitBounds(current)
        }
        return swapped
    }

    private fun refreshHitBounds(current: Live2DModel) {
        if (hostBufW <= 0 || hostBufH <= 0 || hostViewW <= 0 || hostViewH <= 0) return
        val raw = runCatching { current.drawableBounds }.getOrNull() ?: return
        if (raw.size < 4) return
        hitSnapshot = PetHitSnapshot(
            bounds = raw,
            scaleX = hostViewW.toFloat() / hostBufW.toFloat(),
            scaleY = hostViewH.toFloat() / hostBufH.toFloat(),
        )
    }

    private fun resizeViewport(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        GLES20.glViewport(0, 0, width, height)
        model?.resize(width, height)
    }

    private fun scheduleNextFrame(fromMillis: Long) {
        glHandler.postAtTime(frameRunnable, fromMillis + FrameIntervalMillis)
    }

    private fun destroyCurrentModel() {
        val current = model ?: return
        model = null
        runCatching { current.destroyRenderer() }
        runCatching { current.destroy() }
    }
}

internal fun bufferDimensions(viewW: Int, viewH: Int, cap: Int?): Pair<Int, Int> {
    val w = viewW.coerceAtLeast(1)
    val h = viewH.coerceAtLeast(1)
    if (cap == null || cap <= 0) return w to h
    val longest = max(w, h)
    if (longest <= cap) return w to h
    val scale = cap.toFloat() / longest.toFloat()
    return (w * scale).roundToInt().coerceAtLeast(1) to (h * scale).roundToInt().coerceAtLeast(1)
}

private const val MaskBuffers = 2
private const val FallbackScale = 0.9f
private const val FrameIntervalMillis = 32L
private const val HitBoundsIntervalMillis = 250L
