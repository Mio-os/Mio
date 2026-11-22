package com.mine.minechat.feature.pets.model

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface

/**
 * 持久化 EGL 上下文：
 * - 以 1×1 Pbuffer 作为常驻停泊面，Live2D 模型与贴图长期存活在同一 EGLContext 中；
 * - 宿主在应用内 TextureView 与系统悬浮窗 TextureView 间切换时，仅热替换 WindowSurface，零重载模型。
 */
internal class PetEgl {
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var config: EGLConfig? = null
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var pbuffer: EGLSurface = EGL14.EGL_NO_SURFACE
    private var windowSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    val isContextReady: Boolean get() = context != EGL14.EGL_NO_CONTEXT
    val hasWindowSurface: Boolean get() = windowSurface != EGL14.EGL_NO_SURFACE

    fun ensureContext() {
        if (isContextReady) {
            makeCurrent(if (hasWindowSurface) windowSurface else pbuffer)
            return
        }
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val major = IntArray(1)
        val minor = IntArray(1)
        check(display != EGL14.EGL_NO_DISPLAY && EGL14.eglInitialize(display, major, 0, minor, 0)) {
            "EGL 初始化失败"
        }
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        val spec = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_DEPTH_SIZE, 16,
            EGL14.EGL_NONE,
        )
        check(EGL14.eglChooseConfig(display, spec, 0, configs, 0, 1, count, 0) && count[0] > 0) {
            "无法选择带透明通道的 EGL 配置"
        }
        val chosen = checkNotNull(configs[0]).also { config = it }
        val contextAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        context = EGL14.eglCreateContext(display, chosen, EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
        check(context != EGL14.EGL_NO_CONTEXT) { "创建 EGL 上下文失败" }

        val pbufferAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
        pbuffer = EGL14.eglCreatePbufferSurface(display, chosen, pbufferAttribs, 0)
        check(pbuffer != EGL14.EGL_NO_SURFACE) { "创建 EGL 停泊表面失败" }
        makeCurrent(pbuffer)
    }

    fun attachWindow(texture: SurfaceTexture) {
        ensureContext()
        detachWindow()
        val chosen = checkNotNull(config)
        val surface = EGL14.eglCreateWindowSurface(display, chosen, texture, intArrayOf(EGL14.EGL_NONE), 0)
        check(surface != EGL14.EGL_NO_SURFACE) { "绑定渲染表面失败" }
        windowSurface = surface
        makeCurrent(surface)
    }

    fun detachWindow() {
        if (windowSurface == EGL14.EGL_NO_SURFACE) return
        if (pbuffer != EGL14.EGL_NO_SURFACE && context != EGL14.EGL_NO_CONTEXT) {
            EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context)
        } else {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        }
        EGL14.eglDestroySurface(display, windowSurface)
        windowSurface = EGL14.EGL_NO_SURFACE
    }

    fun swap(): Boolean = hasWindowSurface && EGL14.eglSwapBuffers(display, windowSurface)

    fun releaseAll() {
        if (display == EGL14.EGL_NO_DISPLAY) return
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (windowSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, windowSurface)
        if (pbuffer != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, pbuffer)
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
        EGL14.eglTerminate(display)
        EGL14.eglReleaseThread()
        display = EGL14.EGL_NO_DISPLAY
        config = null
        context = EGL14.EGL_NO_CONTEXT
        pbuffer = EGL14.EGL_NO_SURFACE
        windowSurface = EGL14.EGL_NO_SURFACE
    }

    private fun makeCurrent(surface: EGLSurface) {
        check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "切换 EGL 上下文失败" }
    }
}
