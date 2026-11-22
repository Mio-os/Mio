package com.mine.minechat.feature.pets.model

import android.content.Context
import android.graphics.SurfaceTexture
import android.view.TextureView

/**
 * 供应用内顶层 Box 与后台系统悬浮窗共用的轻量 Live2D 表面视图。
 * 自身不持有模型或 EGL 上下文，只负责把 SurfaceTexture 挂接到进程唯一的 [PetGlSession]。
 */
internal class PetHostTextureView(
    context: Context,
    private val session: PetGlSession,
    private val onFirstFrame: () -> Unit,
    private val onError: (Throwable) -> Unit,
) : TextureView(context), TextureView.SurfaceTextureListener {
    private val hostToken = Any()
    private var attachedSurface: SurfaceTexture? = null

    init {
        isOpaque = false
        surfaceTextureListener = this
    }

    fun isPointOnPet(x: Float, y: Float, slopPx: Float): Boolean =
        session.isPointOnPet(x, y, slopPx)

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        attachedSurface = texture
        session.attachHost(
            token = hostToken,
            texture = texture,
            viewWidth = width,
            viewHeight = height,
            onFirstFrame = { if (isAttachedToWindow) onFirstFrame() },
            onError = { if (isAttachedToWindow) onError(it) },
        )
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
        session.resizeHost(hostToken, texture, width, height)
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        attachedSurface = null
        session.detachHost(hostToken, texture)
        return false
    }

    fun ensureAttached() {
        val texture = surfaceTexture ?: return
        if (isAvailable && width > 0 && height > 0) {
            session.attachHost(
                token = hostToken,
                texture = texture,
                viewWidth = width,
                viewHeight = height,
                onFirstFrame = { if (isAttachedToWindow) onFirstFrame() },
                onError = { if (isAttachedToWindow) onError(it) },
            )
        }
    }

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit

    fun detachIfStillCurrent() {
        if (attachedSurface != null) {
            session.detachHost(hostToken, textureToRelease = null)
        }
    }
}
