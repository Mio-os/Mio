package com.mine.minechat.feature.pets.overlay

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.feature.pets.PetInteraction
import com.mine.minechat.feature.pets.component.PetInputCard
import com.mine.minechat.feature.pets.component.PetShortcutButton
import com.mine.minechat.feature.pets.component.PetStatusDot
import com.mine.minechat.feature.pets.component.PetTaskCard
import com.mine.minechat.feature.pets.component.PetTheme
import com.mine.minechat.feature.pets.component.petRunStatus
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

internal class PetOverlayControls(
    private val service: Context,
    private val display: PetOverlayDisplay,
    private val owners: PetOverlayOwners,
    private val controller: PetOverlayController,
    private val interaction: PetInteraction,
    private val settings: SettingsRepository,
) {
    private enum class Panel { Closed, Menu, Input, Tasks, Hosted }

    private var panel = Panel.Closed
    private var card: PetOverlayCardWindow? = null
    private val shortcuts = mutableListOf<Pair<ComposeView, WindowManager.LayoutParams>>()
    private val anchor get() = controller.anchor.value

    fun statusView() = ComposeView(display.context).apply {
        id = View.generateViewId()
        setContent {
            val state by interaction.state.collectAsStateWithLifecycle()
            PetTheme(settings) {
                PetStatusDot(if (state.hasUnreadReply) "有新回复" else petRunStatus(state.tasks))
            }
        }
    }

    fun onPetClick() {
        if (panel == Panel.Hosted || controller.activityVisible.value) return
        if (panel != Panel.Closed) dismiss() else openMenu()
    }

    fun onOutsideTouch() {
        if (panel != Panel.Hosted) dismiss(keepKeyboard = true)
    }

    fun onAnchor(at: PetAnchor) {
        controller.anchor.value = at
        card?.reposition(at)
        if (panel == Panel.Menu) {
            shortcuts.zip(shortcutPositions(at).asIterable()).forEach { (window, next) ->
                val (view, params) = window
                if (params.x == next.left && params.y == next.top && params.width == next.width && params.height == next.height) {
                    return@forEach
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
            PetShortcut.entries.zip(shortcutPositions(at)).forEach { (shortcut, rect) ->
                val view = ComposeView(display.context).apply {
                    id = View.generateViewId()
                    alpha = 0f
                    owners.attach(this)
                    setContent { PetTheme(settings) { PetShortcutButton(shortcut) { choose(shortcut) } } }
                }
                val params = overlayLayout(rect.width, rect.height, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE).apply {
                    x = rect.left
                    y = rect.top
                    setTitle("桌宠快捷操作")
                }
                display.manager.addView(view, params)
                shortcuts.add(view to params)
                view.fadePetWindowIn()
            }
        }
    }

    private fun shortcutPositions(at: PetAnchor) = petShortcutPositions(
        at.pet, at.safe,
        with(display) {
            val extra = (context.resources.configuration.fontScale - 1f).coerceAtLeast(0f)
            IntSize(px(ShortcutWidthDp + (ShortcutLabelDp * extra).roundToInt()),
                px(ShortcutHeightDp + (ShortcutTextHeightDp * extra).roundToInt()))
        },
        display.px(ShortcutGapDp), display.px(ShortcutBowDp),
    )

    private fun choose(item: PetShortcut) {
        if (panel != Panel.Menu || !controller.state.value.active) return
        when (item) {
            PetShortcut.Input -> openInput()
            PetShortcut.Voice -> openActivity(voice = true)
            PetShortcut.Tasks -> openTasks()
            PetShortcut.Stop -> controller.stop()
        }
    }

    private fun openInput() = showCard(Panel.Input) { imeVisible ->
        val state by interaction.state.collectAsStateWithLifecycle()
        var showFallback by remember { mutableStateOf(false) }
        var imeWorked by remember { mutableStateOf(false) }
        LaunchedEffect(imeVisible) {
            if (imeVisible) {
                imeWorked = true
                showFallback = false
            } else if (!imeWorked) {
                delay(ImeFallbackMillis)
                showFallback = true
            }
        }
        PetInputCard(state, { dismiss() }, interaction::onDraft, interaction::onSend,
            onVoice = { openActivity(voice = true, resumeInput = true) },
            fallback = if (showFallback) ({ openActivity(voice = false) }) else null)
    }

    private fun openTasks() {
        interaction.markTasksRead()
        showCard(Panel.Tasks) {
            val state by interaction.state.collectAsStateWithLifecycle()
            PetTaskCard(state, { dismiss() }, {
                state.taskSession?.id?.let { id ->
                    dismiss()
                    safely { service.startActivity(petSessionIntent(service, id)) }
                }
            }, interaction::onListen, interaction::stopSpeaking)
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

    private fun openActivity(voice: Boolean, resumeInput: Boolean = false) {
        dismiss()
        safely {
            panel = Panel.Hosted
            val receiver = object : ResultReceiver(Handler(Looper.getMainLooper())) {
                override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                    if (panel != Panel.Hosted) return
                    panel = Panel.Closed
                    if (controller.state.value.active && (resumeInput || resultCode == PetReturnToInput)) openInput()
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
        shortcuts.asReversed().forEach { (view, _) ->
            view.animate().cancel()
            display.manager.removeViewImmediate(view)
        }
        shortcuts.clear()
        card?.close(keepKeyboard)
        card = null
    }
}

internal fun petSessionIntent(context: Context, id: String) = Intent(
    Intent.ACTION_VIEW, Uri.Builder().scheme("minechat").authority("chat").appendPath(id).build(),
).setPackage(context.packageName).addFlags(
    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
)

private const val ShortcutWidthDp = 112
private const val ShortcutHeightDp = 48
private const val ShortcutLabelDp = 56
private const val ShortcutTextHeightDp = 20
private const val ShortcutGapDp = 6
private const val ShortcutBowDp = 24
private const val ImeFallbackMillis = 800L
