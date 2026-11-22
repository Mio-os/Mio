package com.mine.minechat.feature.pets.overlay

import android.annotation.SuppressLint
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import com.mine.minechat.feature.pets.model.PetEnvelope
import com.mine.minechat.feature.pets.model.PetHostTextureView
import com.mine.minechat.feature.pets.runtime.PetHostMode
import com.mine.minechat.feature.pets.runtime.PetRuntime
import kotlin.math.roundToInt

/**
 * 后台系统悬浮窗桌宠视图：
 * - 与应用内宿主共享同一个 [PetRuntime] 与 [PetHostTextureView]（零模型重载）；
 * - 使用屏幕物理坐标（FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS），与顶层 Box 像素级对齐。
 */
internal class PetOverlayWindow(
    private val display: PetOverlayDisplay,
    private val runtime: PetRuntime,
    onClick: () -> Unit,
    private val onDismiss: () -> Unit,
) : View.OnTouchListener {
    private val frame = object : FrameLayout(display.context) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked != MotionEvent.ACTION_OUTSIDE) return super.dispatchTouchEvent(event)
            onDismiss()
            if (event.rawX > 0f && event.rawY > 0f) {
                runtime.lookAtScreenPoint(event.rawX, event.rawY)
            }
            return true
        }
    }.apply {
        contentDescription = "桌宠快捷菜单"
        setOnClickListener { onClick() }
        setOnTouchListener(this@PetOverlayWindow)
    }

    private val params = overlayLayout(
        1, 1,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
    ).apply {
        if (Build.VERSION.SDK_INT >= 30) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= 28) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private var attached = false
    private var texture: PetHostTextureView? = null
    private val touchSlop = ViewConfiguration.get(display.context).scaledTouchSlop
    private val hitSlopPx = display.px(HitSlopDp).toFloat()
    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0
    private var downOnBody = false
    private var dragging = false

    fun mount(fit: PetEnvelope.WindowFit, windowX: Int, windowY: Int, reclaimSurface: Boolean) {
        val changed = params.width != fit.width || params.height != fit.height || params.x != windowX || params.y != windowY
        params.width = fit.width
        params.height = fit.height
        params.x = windowX
        params.y = windowY

        if (!attached) {
            val view = PetHostTextureView(
                context = display.context,
                session = runtime.glSession,
                onFirstFrame = { runtime.onHostFirstFrame(PetHostMode.Overlay) },
                onError = { runtime.onHostRenderError() },
            )
            texture = view
            frame.removeAllViews()
            frame.addView(
                view, 0,
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT),
            )
            display.manager.addView(frame, params)
            attached = true
        } else {
            if (changed) display.manager.updateViewLayout(frame, params)
            if (reclaimSurface) texture?.ensureAttached()
        }
    }

    fun unmount() {
        if (!attached) return
        attached = false
        runCatching { display.manager.removeViewImmediate(frame) }
        frame.removeAllViews()
        texture = null
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(view: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                startX = params.x
                startY = params.y
                dragging = false
                downOnBody = texture?.isPointOnPet(event.x, event.y, hitSlopPx) ?: true
                if (!downOnBody && event.rawX > 0f && event.rawY > 0f) {
                    runtime.lookAtScreenPoint(event.rawX, event.rawY)
                }
            }
            MotionEvent.ACTION_MOVE -> move(event)
            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    runtime.moveTo(startX + dx.roundToInt(), startY + dy.roundToInt(), persist = true)
                } else if (downOnBody) {
                    view.performClick()
                }
            }
            MotionEvent.ACTION_CANCEL -> Unit
            else -> return false
        }
        return true
    }

    private fun move(event: MotionEvent) {
        if (!downOnBody || !attached) return
        val dx = event.rawX - downRawX
        val dy = event.rawY - downRawY
        if (!dragging && dx * dx + dy * dy >= touchSlop * touchSlop) {
            dragging = true
            onDismiss()
        }
        if (!dragging) return
        runtime.moveTo(startX + dx.roundToInt(), startY + dy.roundToInt(), persist = false)
        val latest = runtime.renderState.value
        if (params.x != latest.windowX || params.y != latest.windowY) {
            params.x = latest.windowX
            params.y = latest.windowY
            display.manager.updateViewLayout(frame, params)
        }
    }
}

private const val HitSlopDp = 8
