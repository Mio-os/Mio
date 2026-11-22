package com.mine.minechat.feature.pets.inapp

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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.feature.pets.PetInteraction
import com.mine.minechat.feature.pets.PetTaskTraceReader
import com.mine.minechat.feature.pets.model.PetEnvelope
import com.mine.minechat.feature.pets.model.PetHostTextureView
import com.mine.minechat.feature.pets.overlay.PetOverlayController
import com.mine.minechat.feature.pets.overlay.PetShortcut
import com.mine.minechat.feature.pets.overlay.badge
import com.mine.minechat.feature.pets.runtime.PetHostMode
import com.mine.minechat.feature.pets.runtime.PetHostRenderState
import com.mine.minechat.feature.pets.runtime.PetRuntime
import org.koin.compose.koinInject

/**
 * 应用内最高级图层桌宠容器：
 * - 包裹应用导航壳 [content]，以父层 PointerEventPass.Initial 无感采集注视坐标，不拦截下层触摸；
 * - 桌宠绘制在 [content] 之上，透明留白通过轮廓命中同步放行给下层页面。
 */
@Composable
fun InAppPetHost(content: @Composable () -> Unit) {
    val runtime = koinInject<PetRuntime>()
    val renderState by runtime.renderState.collectAsStateWithLifecycle()
    val fit = renderState.windowFit
    val visible = renderState.inAppMounted && fit != null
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
            }
            .pointerInput(visible, rootOrigin) {
                if (!visible) return@pointerInput
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type == PointerEventType.Press || event.type == PointerEventType.Move) {
                            event.changes.firstOrNull()?.position?.let { pos ->
                                runtime.lookAtScreenPoint(rootOrigin.x + pos.x, rootOrigin.y + pos.y)
                            }
                        }
                    }
                }
            },
    ) {
        content()
        if (visible && fit != null) {
            InAppPetLayer(runtime, renderState, fit, rootOrigin)
        }
    }
}

@Composable
private fun InAppPetLayer(
    runtime: PetRuntime,
    renderState: PetHostRenderState,
    fit: PetEnvelope.WindowFit,
    rootOrigin: IntOffset,
) {
    val controller = koinInject<PetOverlayController>()
    val interaction = koinInject<PetInteraction>()
    val traces = koinInject<PetTaskTraceReader>()
    val uiState by interaction.state.collectAsStateWithLifecycle()
    val anchor by controller.anchor.collectAsStateWithLifecycle()
    val configuration = LocalConfiguration.current

    var panel by remember { mutableStateOf(InAppPetPanel.Closed) }
    var textureRef by remember { mutableStateOf<PetHostTextureView?>(null) }

    LaunchedEffect(configuration.orientation, configuration.screenWidthDp, configuration.screenHeightDp) {
        runtime.refreshDisplayMetrics()
    }
    LaunchedEffect(renderState.targetHost) {
        if (renderState.targetHost == PetHostMode.InApp) textureRef?.ensureAttached()
        else panel = InAppPetPanel.Closed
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
        widthPx = fit.width,
        heightPx = fit.height,
        origin = rootOrigin,
        onViewBound = { textureRef = it },
        onDragStart = { panel = InAppPetPanel.Closed },
        onTapPet = { panel = if (panel == InAppPetPanel.Closed) InAppPetPanel.Menu else InAppPetPanel.Closed },
    )
    anchor?.let { at ->
        InAppStatusBadge(at, rootOrigin, uiState.badge())
        InAppPetControls(
            panel = panel,
            anchor = at,
            origin = rootOrigin,
            uiState = uiState,
            interaction = interaction,
            traces = traces,
            onSelectShortcut = { panel = handleShortcut(it, interaction, controller) },
            onOpenVoice = { panel = InAppPetPanel.Voice },
            onDismiss = { panel = InAppPetPanel.Closed },
        )
    }
}

private fun handleShortcut(
    shortcut: PetShortcut,
    interaction: PetInteraction,
    controller: PetOverlayController,
): InAppPetPanel = when (shortcut) {
    PetShortcut.Input -> InAppPetPanel.Input
    PetShortcut.Voice -> InAppPetPanel.Voice
    PetShortcut.Tasks -> {
        interaction.markTasksRead()
        InAppPetPanel.Tasks
    }
    PetShortcut.Stop -> {
        controller.stop()
        InAppPetPanel.Closed
    }
}
