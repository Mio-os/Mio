package com.mine.minechat.feature.pets.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import com.mine.minechat.feature.pets.model.PetModel
import com.mine.minechat.feature.pets.model.PetTextureView
import kotlin.math.roundToInt

@SuppressLint("RtlHardcoded") // 悬浮窗按物理屏幕坐标拖动。
internal class PetOverlayWindow(
    service: Context,
    private val volume: () -> Float,
    onClick: () -> Unit,
) : View.OnTouchListener {
    private val context = if (Build.VERSION.SDK_INT >= 30) {
        val displays = requireNotNull(service.getSystemService(DisplayManager::class.java))
        val display = requireNotNull(displays.getDisplay(Display.DEFAULT_DISPLAY))
        service.createDisplayContext(display).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
    } else service
    private val manager = requireNotNull(context.getSystemService(WindowManager::class.java))
    private val frame = FrameLayout(context).apply {
        contentDescription = "桌宠小窗"
        setOnClickListener { onClick() }
        setOnTouchListener(this@PetOverlayWindow)
        setOnApplyWindowInsetsListener { _, insets -> insets.also { post { reposition() } } }
    }
    private val params = WindowManager.LayoutParams(
        size(), size(), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
    }
    private var attached = false
    private var texture: PetTextureView? = null
    private var movementBounds = Rect()
    private var restingPosition: Pair<Int, Int>? = null
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var startX = 0
    private var startY = 0
    private var dragging = false

    fun show(model: PetModel, resolution: Int?, ready: () -> Unit, failed: () -> Unit) {
        val view = PetTextureView(context, model, volume, resolution, onReady = ready, onError = failed)
        texture?.let(frame::removeView)
        texture = view
        frame.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        if (!attached) {
            movementBounds = bounds()
            val margin = (PetEdgeDp * context.resources.displayMetrics.density).roundToInt()
            params.x = movementBounds.left + margin
            params.y = movementBounds.top + margin
            resizeAndClamp()
            manager.addView(frame, params)
            attached = true
        }
    }

    fun reposition() {
        if (!attached) return
        val x = params.x
        val y = params.y
        val width = params.width
        val height = params.height
        movementBounds = bounds()
        if (restingPosition != null) params.y = movementBounds.top
        resizeAndClamp()
        if (x != params.x || y != params.y || width != params.width || height != params.height) {
            manager.updateViewLayout(frame, params)
        }
    }

    fun showEditingState(visible: Boolean) {
        if (!attached || visible == (restingPosition != null)) return
        if (visible) {
            restingPosition = params.x to params.y
            params.y = movementBounds.top
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            restingPosition?.let { (x, y) ->
                params.x = x
                params.y = y
            }
            restingPosition = null
            params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        clampPosition()
        manager.updateViewLayout(frame, params)
    }

    override fun onTouch(view: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                startX = params.x
                startY = params.y
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> move(event)
            MotionEvent.ACTION_UP -> if (!dragging) view.performClick()
            MotionEvent.ACTION_CANCEL -> Unit
            else -> return false
        }
        return true
    }

    private fun move(event: MotionEvent) {
        val dx = event.rawX - downX
        val dy = event.rawY - downY
        dragging = dragging || dx * dx + dy * dy >= touchSlop * touchSlop
        if (!dragging || !attached) return
        params.x = startX + dx.roundToInt()
        params.y = startY + dy.roundToInt()
        clampPosition()
        manager.updateViewLayout(frame, params)
    }

    private fun resizeAndClamp() {
        val available = size()
        params.width = available.coerceAtMost(movementBounds.width().coerceAtLeast(1))
        params.height = available.coerceAtMost(movementBounds.height().coerceAtLeast(1))
        clampPosition()
    }

    private fun clampPosition() {
        val bounds = movementBounds
        params.x = params.x.coerceIn(bounds.left, (bounds.right - params.width).coerceAtLeast(bounds.left))
        params.y = params.y.coerceIn(bounds.top, (bounds.bottom - params.height).coerceAtLeast(bounds.top))
    }

    private fun size() = (PetSizeDp * context.resources.displayMetrics.density).roundToInt()

    private fun bounds(): Rect {
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = manager.currentWindowMetrics
            val bars = metrics.windowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val keyboard = frame.rootWindowInsets?.getInsets(WindowInsets.Type.ime())?.bottom ?: 0
            return Rect(bars.left, bars.top, metrics.bounds.width() - bars.right, metrics.bounds.height() - maxOf(bars.bottom, keyboard))
        }
        val visible = Rect().also(frame::getWindowVisibleDisplayFrame)
        return visible.takeUnless(Rect::isEmpty)
            ?: context.resources.displayMetrics.let { Rect(0, 0, it.widthPixels, it.heightPixels) }
    }

    fun close() {
        if (attached) manager.removeViewImmediate(frame)
        attached = false
        frame.removeAllViews()
        texture = null
    }
}

private const val PetSizeDp = 152
private const val PetEdgeDp = 12
