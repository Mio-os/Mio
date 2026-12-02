package com.mine.mio.feature.pets.overlay

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Build
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import com.mine.mio.core.pets.engine.PetSpriteFrameState
import com.mine.mio.core.pets.engine.PetWindowSize
import com.mine.mio.feature.pets.engine.PetSpriteView
import com.mine.mio.feature.pets.inapp.PetTouchHandler
import com.mine.mio.feature.pets.runtime.PetRuntime

/**
 * 后台系统悬浮窗桌宠视图：
 * - 与应用内宿主共享同一个 [PetRuntime] 与纯 2D 帧会话；
 * - 使用屏幕物理坐标（FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS），支持拖出屏边半身探头。
 */
@SuppressLint("ClickableViewAccessibility")
internal class PetOverlayWindow(
    private val display: PetOverlayDisplay,
    private val runtime: PetRuntime,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    private val onDismiss: () -> Unit,
) {
    private val touchSlop = ViewConfiguration.get(display.context).scaledTouchSlop
    private val gesture = PetTouchHandler(runtime).apply {
        onDragStart = onDismiss
        onTapPet = onTap
        onLongPressPet = onLongPress
    }

    private val frame = object : FrameLayout(display.context) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                onDismiss()
                return true
            }
            return super.dispatchTouchEvent(event)
        }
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
        setTitle("Mio 桌宠")
    }

    private var attached = false
    private var spriteView: PetSpriteView? = null

    fun mount(size: PetWindowSize, windowX: Int, windowY: Int, frameState: PetSpriteFrameState<Bitmap>) {
        gesture.windowX = windowX
        gesture.windowY = windowY
        val changed = params.width != size.width || params.height != size.height ||
            params.x != windowX || params.y != windowY
        params.width = size.width
        params.height = size.height
        params.x = windowX
        params.y = windowY

        if (!attached) {
            val view = PetSpriteView(display.context).apply {
                contentDescription = "桌宠"
                updateFrame(frameState)
                setOnTouchListener { v, event ->
                    gesture.onTouch(v as PetSpriteView, event, touchSlop)
                }
            }
            spriteView = view
            frame.removeAllViews()
            frame.addView(
                view,
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT),
            )
            display.manager.addView(frame, params)
            attached = true
        } else {
            spriteView?.updateFrame(frameState)
            if (changed) display.manager.updateViewLayout(frame, params)
        }
    }

    fun updateFrame(frameState: PetSpriteFrameState<Bitmap>) {
        spriteView?.updateFrame(frameState)
    }

    fun unmount() {
        if (!attached) return
        attached = false
        runCatching { display.manager.removeViewImmediate(frame) }
        frame.removeAllViews()
        spriteView = null
    }
}
