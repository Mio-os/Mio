package com.mine.minechat.feature.pets.inapp

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.pets.component.PetRunBadge
import com.mine.minechat.feature.pets.model.PetHostTextureView
import com.mine.minechat.feature.pets.overlay.PetAnchor
import com.mine.minechat.feature.pets.overlay.PetBadgeState
import com.mine.minechat.feature.pets.overlay.petStatusPosition
import com.mine.minechat.feature.pets.runtime.PetHostMode
import com.mine.minechat.feature.pets.runtime.PetRuntime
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
    onViewBound: (PetHostTextureView) -> Unit,
    onDragStart: () -> Unit,
    onTapPet: () -> Unit,
) {
    val density = LocalDensity.current
    val widthDp = with(density) { widthPx.toDp() }
    val heightDp = with(density) { heightPx.toDp() }
    val hitSlopPx = with(density) { HitSlop.toPx() }
    val dragState = remember { InAppDragState() }.apply {
        this.windowX = windowX
        this.windowY = windowY
        this.onDragStart = onDragStart
        this.onTapPet = onTapPet
    }

    AndroidView(
        modifier = Modifier
            .offset { IntOffset(windowX - origin.x, windowY - origin.y) }
            .size(widthDp, heightDp),
        factory = { context ->
            val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
            PetHostTextureView(
                context = context,
                session = runtime.glSession,
                onFirstFrame = { runtime.onHostFirstFrame(PetHostMode.InApp) },
                onError = { runtime.onHostRenderError() },
            ).apply {
                contentDescription = "桌宠快捷菜单"
                setOnTouchListener { v, event ->
                    handlePetTouch(v as PetHostTextureView, event, hitSlopPx, touchSlop, dragState, runtime)
                }
                onViewBound(this)
            }
        },
        update = { onViewBound(it) },
    )
}

@Composable
internal fun InAppStatusBadge(anchor: PetAnchor, origin: IntOffset, state: PetBadgeState) {
    if (state.label == null && !state.unread) return
    val density = LocalDensity.current
    val fontScale = LocalConfiguration.current.fontScale.coerceAtLeast(1f)
    val sizePx = with(density) {
        IntSize((BadgeWidth * fontScale).roundToPx(), (BadgeHeight * fontScale).roundToPx())
    }
    val gapPx = with(density) { BadgeGap.roundToPx() }
    val rect = remember(anchor, sizePx, gapPx) { petStatusPosition(anchor, sizePx, gapPx) }
    Box(
        modifier = Modifier
            .offset { IntOffset(rect.left - origin.x, rect.top - origin.y) }
            .size(with(density) { rect.width.toDp() }, with(density) { rect.height.toDp() }),
    ) {
        PetRunBadge(state.label, state.unread)
    }
}

private class InAppDragState {
    var windowX = 0
    var windowY = 0
    var downRawX = 0f
    var downRawY = 0f
    var startX = 0
    var startY = 0
    var dragging = false
    var onDragStart: () -> Unit = {}
    var onTapPet: () -> Unit = {}
}

private fun handlePetTouch(
    view: PetHostTextureView,
    event: MotionEvent,
    hitSlopPx: Float,
    touchSlop: Int,
    state: InAppDragState,
    runtime: PetRuntime,
): Boolean = when (event.actionMasked) {
    MotionEvent.ACTION_DOWN -> {
        if (!view.isPointOnPet(event.x, event.y, hitSlopPx)) false
        else {
            state.downRawX = event.rawX
            state.downRawY = event.rawY
            state.startX = state.windowX
            state.startY = state.windowY
            state.dragging = false
            true
        }
    }
    MotionEvent.ACTION_MOVE -> {
        val dx = event.rawX - state.downRawX
        val dy = event.rawY - state.downRawY
        if (!state.dragging && dx * dx + dy * dy >= touchSlop * touchSlop) {
            state.dragging = true
            state.onDragStart()
        }
        if (state.dragging) runtime.moveTo(state.startX + dx.roundToInt(), state.startY + dy.roundToInt(), persist = false)
        true
    }
    MotionEvent.ACTION_UP -> {
        if (state.dragging) {
            val dx = event.rawX - state.downRawX
            val dy = event.rawY - state.downRawY
            runtime.moveTo(state.startX + dx.roundToInt(), state.startY + dy.roundToInt(), persist = true)
        } else {
            state.onTapPet()
        }
        true
    }
    MotionEvent.ACTION_CANCEL -> true
    else -> false
}

private val HitSlop = 8.dp
private val BadgeWidth = 88.dp
private val BadgeHeight = 30.dp
private val BadgeGap = 6.dp

@Preview
@Composable
private fun InAppStatusBadgePreview() {
    val anchor = PetAnchor(IntRect(100, 200, 280, 420), IntRect(0, 0, 1080, 2200), 2400)
    MineChatTheme { InAppStatusBadge(anchor, IntOffset.Zero, PetBadgeState("思考中", false)) }
}
