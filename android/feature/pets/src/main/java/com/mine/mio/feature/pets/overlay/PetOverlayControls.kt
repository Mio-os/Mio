package com.mine.mio.feature.pets.overlay

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.pets.pack.PetClipId
import com.mine.mio.feature.pets.PetInteraction
import com.mine.mio.feature.pets.PetTaskTraceReader
import com.mine.mio.feature.pets.component.PetActionBar
import com.mine.mio.feature.pets.component.PetActionBarGapDp
import com.mine.mio.feature.pets.component.PetActionBarHeightDp
import com.mine.mio.feature.pets.component.PetActionBarWidthDp
import com.mine.mio.feature.pets.component.PetClipStrip
import com.mine.mio.feature.pets.component.PetInputCard
import com.mine.mio.feature.pets.component.PetTaskPanel
import com.mine.mio.feature.pets.component.PetTheme

internal class PetOverlayControls(
    private val service: Context,
    private val display: PetOverlayDisplay,
    private val owners: PetOverlayOwners,
    private val controller: PetOverlayController,
    private val interaction: PetInteraction,
    private val settings: SettingsRepository,
    private val traces: PetTaskTraceReader,
    private val onRandomInteract: () -> Unit = {},
    private val availableClips: () -> List<PetClipId> = { listOf(PetClipId.Idle) },
    private val onPlayClip: (PetClipId) -> Unit = {},
    private val onDismissBubble: () -> Unit = {},
) {
    private enum class Panel { Closed, Menu, Actions, Input, Tasks, Hosted }

    private var panel = Panel.Closed
    private var card: PetOverlayCardWindow? = null
    private var menuWindow: Pair<ComposeView, WindowManager.LayoutParams>? = null
    private val anchor get() = controller.anchor.value
    private val badge = PetOverlayBadge(display, owners, settings) {
        onDismissBubble()
        openTasks()
    }

    fun showStatus(state: PetBadgeState) {
        try {
            badge.show(state)
        } catch (error: RuntimeException) {
            MineLog.w("Pets", "无法显示桌宠任务进度", error)
        }
    }

    fun onPetTap() {
        if (panel == Panel.Hosted || controller.activityVisible.value) return
        if (panel != Panel.Closed) dismiss()
        onRandomInteract()
    }

    fun onPetLongPress() {
        if (panel == Panel.Hosted || controller.activityVisible.value) return
        if (panel == Panel.Menu) dismiss() else {
            dismiss()
            openMenu()
        }
    }

    fun onOutsideTouch() {
        if (panel != Panel.Hosted) dismiss(keepKeyboard = true)
    }

    fun onAnchor(at: PetAnchor) {
        controller.anchor.value = at
        badge.move(at)
        card?.reposition(at)
        if (panel == Panel.Menu) {
            menuWindow?.let { (view, params) ->
                val next = actionBarRect(at)
                if (params.x == next.left && params.y == next.top &&
                    params.width == next.width && params.height == next.height
                ) {
                    return
                }
                params.x = next.left
                params.y = next.top
                params.width = next.width
                params.height = next.height
                display.manager.updateViewLayout(view, params)
            }
        }
    }

    fun onActivityVisible() {
        if (panel != Panel.Hosted) dismiss(keepKeyboard = true)
    }

    private fun openMenu() {
        val at = anchor ?: return
        safely {
            panel = Panel.Menu
            val rect = actionBarRect(at)
            val view = ComposeView(display.context).apply {
                id = View.generateViewId()
                alpha = 0f
                owners.attach(this)
                setContent {
                    PetTheme(settings) {
                        PetActionBar(actionsExpanded = false, onSelect = ::choose)
                    }
                }
            }
            val params = overlayLayout(rect.width, rect.height, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE).apply {
                x = rect.left
                y = rect.top
                setTitle("桌宠快捷操作")
            }
            display.manager.addView(view, params)
            menuWindow = view to params
            view.fadePetWindowIn()
        }
    }

    private fun actionBarRect(at: PetAnchor) = petActionBarPosition(
        anchor = at.pet,
        area = at.safe,
        size = IntSize(display.px(PetActionBarWidthDp), display.px(PetActionBarHeightDp)),
        gap = display.px(PetActionBarGapDp),
    )

    private fun choose(item: PetShortcut) {
        if (panel != Panel.Menu || !controller.state.value.active) return
        when (item) {
            PetShortcut.Input -> openInput()
            PetShortcut.Voice -> openActivity(voice = true)
            PetShortcut.Actions -> openActions()
            PetShortcut.Stop -> controller.stop()
        }
    }

    private fun openActions() = showCard(Panel.Actions) {
        val clips = availableClips()
        PetClipStrip(clips = clips, onSelectClip = onPlayClip)
    }

    private fun openInput() = showCard(Panel.Input) { showFallback ->
        val state by interaction.state.collectAsStateWithLifecycle()
        PetInputCard(state, interaction::onDraft, { interaction.onSend { dismiss() } },
            onVoice = { openActivity(voice = true) },
            fallback = if (showFallback) ({ openActivity(voice = false) }) else null)
    }

    private fun openTasks() {
        interaction.markTasksRead()
        showCard(Panel.Tasks) {
            val state by interaction.state.collectAsStateWithLifecycle()
            PetTaskPanel(state, traces) { dismiss() }
        }
    }

    private fun showCard(mode: Panel, content: @Composable (Boolean) -> Unit) {
        val at = anchor ?: return
        dismiss()
        safely {
            panel = mode
            val window = PetOverlayCardWindow(display, owners, settings, mode == Panel.Input, { dismiss() }, content)
            card = window
            window.show(at)
        }
    }

    private fun openActivity(voice: Boolean) {
        dismiss()
        safely {
            panel = Panel.Hosted
            val receiver = object : ResultReceiver(Handler(Looper.getMainLooper())) {
                override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                    if (panel == Panel.Hosted) panel = Panel.Closed
                }
            }
            service.startActivity(petPanelIntent(service, voice).putExtra(PetPanelReceiver, receiver))
        }
    }

    private inline fun safely(action: () -> Unit) {
        try {
            action()
        } catch (error: RuntimeException) {
            dismiss()
            MineLog.w("Pets", "无法打开桌宠操作", error)
            interaction.onError("无法打开桌宠操作")
        }
    }

    fun dismiss(keepKeyboard: Boolean = false) {
        panel = Panel.Closed
        menuWindow?.let { (view, _) ->
            view.animate().cancel()
            display.manager.removeViewImmediate(view)
        }
        menuWindow = null
        card?.close(keepKeyboard)
        card = null
    }

    fun hideBadge() {
        badge.close()
    }

    fun dispose() {
        dismiss()
        badge.close()
    }
}
