package com.mine.minechat.feature.pets.model

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.TextureView
import com.arkueid.alive2d.Live2D
import com.arkueid.alive2d.Live2DModel
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

internal class PetTextureView(
    context: Context,
    private val model: PetModel,
    private val volume: () -> Float,
    private val resolution: Int?,
    private val onReady: () -> Unit,
    private val onError: () -> Unit,
) : TextureView(context), TextureView.SurfaceTextureListener {
    private var renderer: PetRenderer? = null

    init {
        isOpaque = false
        surfaceTextureListener = this
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        resolution?.let { texture.setDefaultBufferSize(it, it) }
        renderer = PetRenderer(
            model, volume,
            onReady = { post { if (isAttachedToWindow) onReady() } },
            onError = { post { if (isAttachedToWindow) onError() } },
        ).also { it.start(texture, resolution ?: width, resolution ?: height) }
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
        if (resolution == null) renderer?.resize(width, height)
        else texture.setDefaultBufferSize(resolution, resolution)
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        val current = renderer ?: return true
        renderer = null
        current.release(texture)
        return false
    }

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
}

// alive2d 的 Cubism framework 和 shader 缓存是进程全局的，所有 surface 交接在一个线程上串行。
private object PetGl {
    val handler = Handler(HandlerThread("MineChat Live2D").apply { start() }.looper)
    var active: PetRenderer? = null
}

internal suspend fun awaitPetGl() = suspendCancellableCoroutine<Unit> { continuation ->
    PetGl.handler.post { continuation.resume(Unit) }
}

private class PetRenderer(
    private val asset: PetModel,
    private val volume: () -> Float,
    private val onReady: () -> Unit,
    private val onError: () -> Unit,
) {
    private val egl = PetEgl()
    private var initialized = false
    private var model: Live2DModel? = null
    private var lips = emptyList<MouthParameter>()
    private var mouth = 0f
    private var previousMillis = 0L
    private val frame = Runnable { renderFrame() }

    fun start(texture: SurfaceTexture, width: Int, height: Int) {
        PetGl.handler.post {
            PetGl.active?.close()
            PetGl.active = this
            try {
                egl.open(texture)
                Live2D.init()
                initialized = true
                Live2D.setLogEnable(false)
                val loaded = Live2DModel().also { model = it }
                check(loaded.loadModelJson(asset.manifest.absolutePath)) { "Live2D 模型无效" }
                loaded.createRenderer(MaskBuffers)
                loaded.setScale(ModelScale)
                lips = resolveMouthParameters(loaded)
                resizeNow(width, height)
                previousMillis = SystemClock.uptimeMillis()
                renderFrame()
                if (model != null) onReady()
            } catch (e: Exception) {
                failed(e)
            } catch (e: LinkageError) {
                failed(e)
            }
        }
    }

    fun resize(width: Int, height: Int) {
        PetGl.handler.post { if (PetGl.active === this) resizeNow(width, height) }
    }

    private fun resizeNow(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        GLES20.glViewport(0, 0, width, height)
        model?.resize(width, height)
    }

    fun release(texture: SurfaceTexture) {
        PetGl.handler.post {
            if (PetGl.active === this) close()
            texture.release()
        }
    }

    private fun renderFrame() {
        val current = model ?: return
        val now = SystemClock.uptimeMillis()
        val delta = ((now - previousMillis) / 1000f).coerceIn(0f, MaxDeltaSeconds)
        previousMillis = now
        Live2D.clearBuffer()
        current.loadParameters()
        val motion = current.updateMotion(delta)
        current.saveParameters()
        if (!motion) current.updateBlink(delta)
        current.updateBreath(delta)
        current.updateExpression(delta)
        current.updatePhysics(delta)
        current.updatePose(delta)
        applyMouth(current)
        current.draw()
        if (egl.swap()) PetGl.handler.postAtTime(frame, now + FrameIntervalMillis)
        else failed(IllegalStateException("Live2D 绘制表面失效"))
    }

    private fun applyMouth(current: Live2DModel) {
        if (lips.isEmpty()) return
        mouth += (volume().coerceIn(0f, 1f) - mouth) * MouthResponse
        if (mouth <= MouthSilence) return
        lips.forEach { parameter ->
            current.setParameterValue(parameter.index, parameter.rest + parameter.travel * mouth)
        }
    }

    private fun resolveMouthParameters(current: Live2DModel): List<MouthParameter> {
        val ids = current.parameterIds
        val indexes = mouthParameterIndexes(ids.asList(), asset.mouthParameters)
        return indexes.map { index ->
            val rest = current.getParameterDefaultValue(index)
            MouthParameter(index, rest, current.getParameterMaximumValue(index) - rest)
        }
    }

    private fun failed(error: Throwable) {
        MineLog.w("Pets", "Live2D 模型无法显示", error)
        close()
        onError()
    }

    private fun close() {
        PetGl.handler.removeCallbacks(frame)
        model?.destroy()
        model = null
        if (initialized) {
            Live2D.glRelease()
            Live2D.dispose()
            initialized = false
        }
        egl.close()
        if (PetGl.active === this) PetGl.active = null
    }
}

internal fun mouthParameterIndexes(available: List<String>, declared: List<String>): List<Int> {
    val valid = declared.map(available::indexOf).filter { it >= 0 }.distinct()
    return valid.ifEmpty { listOf(available.indexOf("ParamMouthOpenY")).filter { it >= 0 } }
}

private data class MouthParameter(val index: Int, val rest: Float, val travel: Float)
private const val MaskBuffers = 2
private const val ModelScale = 0.94f
private const val FrameIntervalMillis = 32L
private const val MaxDeltaSeconds = 0.1f
private const val MouthResponse = 0.48f
private const val MouthSilence = 0.002f
