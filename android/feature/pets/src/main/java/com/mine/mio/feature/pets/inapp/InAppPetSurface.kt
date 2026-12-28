package com.mine.mio.feature.pets.inapp

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.feature.pets.component.PetRunBadge
import com.mine.mio.feature.pets.engine.PetSpriteView
import com.mine.mio.feature.pets.overlay.PetAnchor
import com.mine.mio.feature.pets.overlay.PetBadgeState
import com.mine.mio.feature.pets.overlay.petStatusPosition
import com.mine.mio.feature.pets.runtime.PetRuntime
import kotlin.math.abs
import kotlin.math.roundToInt

@SuppressLint("ClickableViewAccessibility")
@Composable
internal fun InAppPetSurface(
    runtime: PetRuntime,
    windowX: Int,
    windowY: Int,
    widthPx: Int,
    heightPx: Int,
    origin: IntOffset,
    onDragStart: () -> Unit,
    onTapPet: () -> Unit,
    onLongPressPet: () -> Unit,
) {
    val density = LocalDensity.current
    val widthDp = with(density) { widthPx.toDp() }
    val heightDp = with(density) { heightPx.toDp() }
    val frameState by runtime.packSession.frameState.collectAsStateWithLifecycle()
    val gesture = remember { PetTouchHandler(runtime) }.apply {
        this.windowX = windowX
        this.windowY = windowY
        this.onDragStart = onDragStart
        this.onTapPet = onTapPet
        this.onLongPressPet = onLongPressPet
    }

    AndroidView(
        modifier = Modifier
            .offset { IntOffset(windowX - origin.x, windowY - origin.y) }
            .size(widthDp, heightDp),
        factory = { context ->
            val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
            PetSpriteView(context).apply {
                contentDescription = "桌宠"
                setOnTouchListener { v, event ->
                    gesture.onTouch(v as PetSpriteView, event, touchSlop)
                }
            }
        },
        update = { view -> view.updateFrame(frameState) },
    )
}

@Composable
internal fun InAppStatusBadge(
    anchor: PetAnchor,
    origin: IntOffset,
    state: PetBadgeState,
    onClickBubble: () -> Unit,
) {
    if (state.bubbleText == null && state.label == null && !state.unread) return
    val density = LocalDensity.current
    val fontScale = LocalConfiguration.current.fontScale.coerceAtLeast(1f)
    val isBubble = state.bubbleText != null
    val widthDp = if (isBubble) BubbleWidth else BadgeWidth
    val heightDp = if (isBubble) BubbleHeight else BadgeHeight
    val sizePx = with(density) {
        IntSize((widthDp * fontScale).roundToPx(), (heightDp * fontScale).roundToPx())
    }
    val gapPx = with(density) { BadgeGap.roundToPx() }
    val rect = remember(anchor, sizePx, gapPx) { petStatusPosition(anchor, sizePx, gapPx) }
    Box(
        modifier = Modifier
            .offset { IntOffset(rect.left - origin.x, rect.top - origin.y) }
            .size(with(density) { rect.width.toDp() }, with(density) { rect.height.toDp() }),
    ) {
        PetRunBadge(state, onClickBubble)
    }
}

internal class PetTouchHandler(private val runtime: PetRuntime) {
    private val mainHandler = Handler(Looper.getMainLooper())
    var windowX = 0
    var windowY = 0
    var onDragStart: () -> Unit = {}
    var onTapPet: () -> Unit = {}
    var onLongPressPet: () -> Unit = {}

    private var activeView: PetSpriteView? = null
    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0
    private var downOnBody = false
    private var dragging = false
    private var longPressed = false
    private var velocityTracker: VelocityTracker? = null
    private val longPressTask = Runnable {
        if (downOnBody && !dragging) {
            longPressed = true
            activeView?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onLongPressPet()
        }
    }

    fun onTouch(view: PetSpriteView, event: MotionEvent, touchSlop: Int): Boolean {
        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!view.isPointOnSprite(event.x, event.y)) return false
                activeView = view
                downOnBody = true
                dragging = false
                longPressed = false
                downRawX = event.rawX
                downRawY = event.rawY
                startX = windowX
                startY = windowY
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().also { it.addMovement(obtainRawEvent(event)) }
                mainHandler.removeCallbacks(longPressTask)
                mainHandler.postDelayed(longPressTask, LongPressMenuMs)
                true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!downOnBody || longPressed) return downOnBody
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                velocityTracker?.addMovement(obtainRawEvent(event))
                if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                    dragging = true
                    mainHandler.removeCallbacks(longPressTask)
                    onDragStart()
                    runtime.onDragStart()
                }
                if (dragging) {
                    velocityTracker?.computeCurrentVelocity(1000)
                    val vx = velocityTracker?.xVelocity ?: 0f
                    runtime.onDragMove((startX + dx).roundToInt(), (startY + dy).roundToInt(), vx)
                }
                true
            }
            MotionEvent.ACTION_UP -> {
                mainHandler.removeCallbacks(longPressTask)
                activeView = null
                if (!downOnBody) return false
                downOnBody = false
                if (dragging) {
                    dragging = false
                    velocityTracker?.addMovement(obtainRawEvent(event))
                    velocityTracker?.computeCurrentVelocity(1000)
                    runtime.onDragEnd(velocityTracker?.xVelocity ?: 0f, velocityTracker?.yVelocity ?: 0f)
                } else if (!longPressed) {
                    if (!runtime.onTapPet()) onTapPet()
                }
                recycleVelocity()
                true
            }
            MotionEvent.ACTION_CANCEL -> {
                mainHandler.removeCallbacks(longPressTask)
                activeView = null
                if (dragging) {
                    dragging = false
                    runtime.onDragEnd(0f, 0f)
                }
                downOnBody = false
                longPressed = false
                recycleVelocity()
                true
            }
            else -> false
        }
    }

    private fun obtainRawEvent(event: MotionEvent): MotionEvent =
        MotionEvent.obtain(event).apply { setLocation(event.rawX, event.rawY) }

    private fun recycleVelocity() {
        velocityTracker?.recycle()
        velocityTracker = null
    }
}

private const val LongPressMenuMs = 350L

private val BadgeWidth = 96.dp
private val BadgeHeight = 32.dp
private val BubbleWidth = 216.dp
private val BubbleHeight = 64.dp
private val BadgeGap = 6.dp
