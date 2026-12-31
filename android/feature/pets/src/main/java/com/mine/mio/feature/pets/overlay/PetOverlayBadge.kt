package com.mine.mio.feature.pets.overlay

import android.hardware.input.InputManager
import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.IntSize
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.feature.pets.PetsUiState
import com.mine.mio.feature.pets.component.PetRunBadge
import com.mine.mio.feature.pets.component.PetTheme
import com.mine.mio.core.pets.engine.PetBubbleMessage
import kotlin.math.roundToInt

internal data class PetBadgeState(
    val label: String? = null,
    val unread: Boolean = false,
    val bubbleText: String? = null,
    val bubbleClickable: Boolean = false,
)

internal fun PetsUiState.badge(bubble: PetBubbleMessage? = null) = PetBadgeState(
    label = tasks.active?.progress?.label ?: "排队中".takeIf { tasks.queued > 0 },
    unread = hasUnreadResult,
    bubbleText = bubble?.text,
    bubbleClickable = bubble?.clickable == true,
)

internal class PetOverlayBadge(
    private val display: PetOverlayDisplay,
    owners: PetOverlayOwners,
    settings: SettingsRepository,
    private val onClickBubble: () -> Unit,
) {
    private var state by mutableStateOf(PetBadgeState())
    private var anchor: PetAnchor? = null
    private var attached = false
    private val view = ComposeView(display.context).apply {
        id = View.generateViewId()
        owners.attach(this)
        setContent { PetTheme(settings) { PetRunBadge(state, onClickBubble) } }
    }
    private val passThroughAlpha = if (Build.VERSION.SDK_INT >= 31) {
        display.context.getSystemService(InputManager::class.java)?.maximumObscuringOpacityForTouch
            ?: StatusPassThroughAlpha
    } else {
        1f
    }
    private val params = overlayLayout(1, 1, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE).apply {
        if (Build.VERSION.SDK_INT >= 31) alpha = passThroughAlpha
        if (Build.VERSION.SDK_INT >= 34) setCanPlayMoveAnimation(false)
        setTitle("桌宠状态气泡")
    }

    fun show(next: PetBadgeState) {
        state = next
        position()
    }

    fun move(at: PetAnchor) {
        anchor = at
        position()
    }

    private fun position() {
        val at = anchor ?: return
        if (state.bubbleText == null && state.label == null && !state.unread) {
            close()
            return
        }
        val fontScale = display.context.resources.configuration.fontScale.coerceAtLeast(1f)
        val isBubble = state.bubbleText != null
        val wDp = if (isBubble) BubbleWidthDp else StatusWidthDp
        val hDp = if (isBubble) BubbleHeightDp else StatusHeightDp
        val size = IntSize(display.px((wDp * fontScale).roundToInt()), display.px((hDp * fontScale).roundToInt()))
        val box = petStatusPosition(at, size, display.px(StatusGapDp))
        val clickable = state.bubbleText != null && state.bubbleClickable
        val nextFlags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            if (clickable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val nextAlpha = if (clickable) 1f else passThroughAlpha
        val changed = params.x != box.left || params.y != box.top ||
            params.width != box.width || params.height != box.height ||
            params.flags != nextFlags || params.alpha != nextAlpha
        params.x = box.left
        params.y = box.top
        params.width = box.width
        params.height = box.height
        params.flags = nextFlags
        params.alpha = nextAlpha
        if (!attached) {
            display.manager.addView(view, params)
            attached = true
        } else if (changed) {
            display.manager.updateViewLayout(view, params)
        }
    }

    fun close() {
        if (!attached) return
        display.manager.removeViewImmediate(view)
        attached = false
    }
}

private const val StatusWidthDp = 96
private const val StatusHeightDp = 32
private const val BubbleWidthDp = 216
private const val BubbleHeightDp = 64
private const val StatusGapDp = 6
private const val StatusPassThroughAlpha = 0.8f
