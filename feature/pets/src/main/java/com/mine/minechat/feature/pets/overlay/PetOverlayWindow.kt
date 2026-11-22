package com.mine.minechat.feature.pets.overlay

import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.IntRect
import androidx.core.view.ViewCompat
import com.mine.minechat.feature.pets.model.PetModel
import com.mine.minechat.feature.pets.model.PetTextureView
import kotlin.math.roundToInt

internal class PetOverlayWindow(
    private val display: PetOverlayDisplay,
    private val volume: () -> Float,
    owners: PetOverlayOwners,
    status: ComposeView,
    onClick: () -> Unit,
    private val onDismiss: () -> Unit,
    private val onAnchor: (PetAnchor) -> Unit,
) : View.OnTouchListener {
    private val frame = object : FrameLayout(display.context) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked != MotionEvent.ACTION_OUTSIDE) return super.dispatchTouchEvent(event)
            onDismiss()
            return true
        }
    }.apply {
        owners.attach(this)
        contentDescription = "桌宠快捷菜单"
        setOnClickListener { onClick() }
        setOnTouchListener(this@PetOverlayWindow)
        val size = this@PetOverlayWindow.display.px(StatusDp)
        val inset = this@PetOverlayWindow.display.px(StatusInsetDp)
        addView(status, FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.END).apply {
            setMargins(inset, inset, inset, 0)
        })
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            post { reposition() }
            insets
        }
    }
    // This is the only outside-touch observer. Action windows sit above this pet window.
    private val params = overlayLayout(display.px(PetSizeDp), display.px(PetSizeDp),
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH)
    private var attached = false
    private var texture: PetTextureView? = null
    private var movementBounds = IntRect.Zero
    private var displayBottom = 0
    private var lastAnchor: PetAnchor? = null
    private val touchSlop = ViewConfiguration.get(display.context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var startX = 0
    private var startY = 0
    private var dragging = false

    fun show(model: PetModel, resolution: Int?, ready: () -> Unit, failed: () -> Unit) {
        val view = PetTextureView(display.context, model, volume, resolution, onReady = ready, onError = failed)
        texture?.let(frame::removeView)
        texture = view
        frame.addView(view, 0, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        if (!attached) {
            readBounds()
            val margin = display.px(PetEdgeDp)
            params.x = movementBounds.left + margin
            params.y = movementBounds.top + margin
            resizeAndClamp()
            display.manager.addView(frame, params)
            attached = true
            publishAnchor()
        }
    }

    fun reposition() {
        if (!attached) return
        val x = params.x
        val y = params.y
        val width = params.width
        val height = params.height
        readBounds()
        resizeAndClamp()
        if (x != params.x || y != params.y || width != params.width || height != params.height) {
            display.manager.updateViewLayout(frame, params)
        }
        publishAnchor()
    }

    private fun publishAnchor() {
        val bounds = IntRect(params.x, params.y, params.x + params.width, params.y + params.height)
        val anchor = PetAnchor(bounds, movementBounds, displayBottom)
        if (lastAnchor == anchor) return
        lastAnchor = anchor
        onAnchor(anchor)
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
        if (!dragging && dx * dx + dy * dy >= touchSlop * touchSlop) {
            dragging = true
            onDismiss()
        }
        if (!dragging || !attached) return
        params.x = startX + dx.roundToInt()
        params.y = startY + dy.roundToInt()
        clampPosition()
        display.manager.updateViewLayout(frame, params)
        publishAnchor()
    }

    private fun resizeAndClamp() {
        val available = display.px(PetSizeDp)
        params.width = available.coerceAtMost(movementBounds.width.coerceAtLeast(1))
        params.height = available.coerceAtMost(movementBounds.height.coerceAtLeast(1))
        clampPosition()
    }

    private fun clampPosition() {
        val bounds = movementBounds
        params.x = params.x.coerceIn(bounds.left, (bounds.right - params.width).coerceAtLeast(bounds.left))
        params.y = params.y.coerceIn(bounds.top, (bounds.bottom - params.height).coerceAtLeast(bounds.top))
    }

    private fun readBounds() {
        val (area, bottom) = display.area(frame)
        movementBounds = area
        displayBottom = bottom
    }

    fun close() {
        if (attached) display.manager.removeViewImmediate(frame)
        attached = false
        frame.removeAllViews()
        texture = null
    }
}

private const val PetSizeDp = 152
private const val PetEdgeDp = 12
private const val StatusDp = 12
private const val StatusInsetDp = 9
