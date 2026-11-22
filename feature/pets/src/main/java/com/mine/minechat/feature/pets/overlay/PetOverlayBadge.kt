package com.mine.minechat.feature.pets.overlay

import android.hardware.input.InputManager
import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.IntSize
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.feature.pets.PetsUiState
import com.mine.minechat.feature.pets.component.PetRunBadge
import com.mine.minechat.feature.pets.component.PetTheme
import kotlin.math.roundToInt

internal data class PetBadgeState(val label: String? = null, val unread: Boolean = false)

internal fun PetsUiState.badge() = PetBadgeState(
    label = tasks.active?.progress?.label ?: "排队中".takeIf { tasks.queued > 0 },
    unread = hasUnreadResult,
)

internal class PetOverlayBadge(
    private val display: PetOverlayDisplay,
    owners: PetOverlayOwners,
    settings: SettingsRepository,
) {
    private var state by mutableStateOf(PetBadgeState())
    private var anchor: PetAnchor? = null
    private var attached = false
    private val view = ComposeView(display.context).apply {
        id = View.generateViewId()
        owners.attach(this)
        setContent { PetTheme(settings) { PetRunBadge(state.label, state.unread) } }
    }
    private val params = overlayLayout(1, 1, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE).apply {
        if (Build.VERSION.SDK_INT >= 31) {
            alpha = display.context.getSystemService(InputManager::class.java)?.maximumObscuringOpacityForTouch
                ?: StatusPassThroughAlpha
        }
        if (Build.VERSION.SDK_INT >= 34) setCanPlayMoveAnimation(false)
        setTitle("桌宠任务进度")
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
        if (state.label == null && !state.unread) {
            close()
            return
        }
        val fontScale = display.context.resources.configuration.fontScale.coerceAtLeast(1f)
        val size = IntSize(display.px((StatusWidthDp * fontScale).roundToInt()),
            display.px((StatusHeightDp * fontScale).roundToInt()))
        val box = petStatusPosition(at, size, display.px(StatusGapDp))
        val changed = params.x != box.left || params.y != box.top || params.width != box.width || params.height != box.height
        params.x = box.left
        params.y = box.top
        params.width = box.width
        params.height = box.height
        if (!attached) {
            display.manager.addView(view, params)
            attached = true
        } else if (changed) display.manager.updateViewLayout(view, params)
    }

    fun close() {
        if (!attached) return
        display.manager.removeViewImmediate(view)
        attached = false
    }
}

private const val StatusWidthDp = 88
private const val StatusHeightDp = 30
private const val StatusGapDp = 6
private const val StatusPassThroughAlpha = 0.8f
