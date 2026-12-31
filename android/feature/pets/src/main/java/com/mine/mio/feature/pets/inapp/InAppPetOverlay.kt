package com.mine.mio.feature.pets.inapp

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.feature.pets.PetInteraction
import com.mine.mio.feature.pets.PetTaskTraceReader
import com.mine.mio.core.pets.engine.PetWindowSize
import com.mine.mio.feature.pets.overlay.PetOverlayController
import com.mine.mio.feature.pets.overlay.PetShortcut
import com.mine.mio.feature.pets.overlay.badge
import com.mine.mio.feature.pets.runtime.PetHostMode
import com.mine.mio.feature.pets.runtime.PetHostRenderState
import com.mine.mio.feature.pets.runtime.PetRuntime
import org.koin.compose.koinInject

/**
 * 应用内最高级图层桌宠容器：
 * - 包裹应用导航壳 [content]，桌宠绘制在顶层；
 * - 透明区域按像素 alpha 实时放行触摸给下层页面。
 */
@Composable
fun InAppPetHost(content: @Composable () -> Unit) {
    val runtime = koinInject<PetRuntime>()
    val renderState by runtime.renderState.collectAsStateWithLifecycle()
    val size = renderState.windowSize
    var rootOrigin by remember { mutableStateOf(IntOffset.Zero) }
    val rootView = LocalView.current
    val screenPos = remember { IntArray(2) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned {
                rootView.getLocationOnScreen(screenPos)
                val next = IntOffset(screenPos[0], screenPos[1])
                if (next != rootOrigin) rootOrigin = next
            },
    ) {
        content()
        if (renderState.inAppMounted && size != null) {
            InAppPetLayer(runtime, renderState, size, rootOrigin)
        }
    }
}

@Composable
private fun InAppPetLayer(
    runtime: PetRuntime,
    renderState: PetHostRenderState,
    windowSize: PetWindowSize,
    rootOrigin: IntOffset,
) {
    val controller = koinInject<PetOverlayController>()
    val interaction = koinInject<PetInteraction>()
    val traces = koinInject<PetTaskTraceReader>()
    val uiState by interaction.state.collectAsStateWithLifecycle()
    val anchor by controller.anchor.collectAsStateWithLifecycle()
    val configuration = LocalConfiguration.current

    var panel by remember { mutableStateOf(InAppPetPanel.Closed) }

    LaunchedEffect(configuration.orientation, configuration.screenWidthDp, configuration.screenHeightDp) {
        runtime.refreshDisplayMetrics()
    }
    LaunchedEffect(renderState.targetHost) {
        if (renderState.targetHost != PetHostMode.InApp) panel = InAppPetPanel.Closed
    }
    BackHandler(enabled = panel != InAppPetPanel.Closed) { panel = InAppPetPanel.Closed }

    if (panel != InAppPetPanel.Closed) {
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(panel) { detectTapGestures { panel = InAppPetPanel.Closed } },
        )
    }
    InAppPetSurface(
        runtime = runtime,
        windowX = renderState.windowX,
        windowY = renderState.windowY,
        widthPx = windowSize.width,
        heightPx = windowSize.height,
        origin = rootOrigin,
        onDragStart = { panel = InAppPetPanel.Closed },
        onTapPet = {
            if (panel != InAppPetPanel.Closed) panel = InAppPetPanel.Closed
            runtime.triggerRandomInteraction()
        },
        onLongPressPet = {
            panel = if (panel == InAppPetPanel.Menu) InAppPetPanel.Closed else InAppPetPanel.Menu
        },
    )
    anchor?.let { currentAnchor ->
        val badgeState = uiState.badge(renderState.bubble)
        InAppStatusBadge(currentAnchor, rootOrigin, badgeState) {
            runtime.dismissBubble()
            if (badgeState.bubbleClickable) {
                interaction.markTasksRead()
                panel = InAppPetPanel.Tasks
            }
        }
        val availableClips = remember(renderState.revision) { runtime.availableClips() }
        InAppPetControls(
            panel = panel,
            anchor = currentAnchor,
            origin = rootOrigin,
            uiState = uiState,
            interaction = interaction,
            traces = traces,
            availableClips = availableClips,
            onSelectShortcut = { shortcut ->
                when (shortcut) {
                    PetShortcut.Input -> panel = InAppPetPanel.Input
                    PetShortcut.Voice -> panel = InAppPetPanel.Voice
                    PetShortcut.Actions -> {
                        panel = if (panel == InAppPetPanel.Actions) InAppPetPanel.Menu else InAppPetPanel.Actions
                    }
                    PetShortcut.Stop -> {
                        panel = InAppPetPanel.Closed
                        controller.stop()
                    }
                }
            },
            onPlayClip = runtime::playAction,
            onOpenVoice = { panel = InAppPetPanel.Voice },
            onDismiss = { panel = InAppPetPanel.Closed },
        )
    }
}
