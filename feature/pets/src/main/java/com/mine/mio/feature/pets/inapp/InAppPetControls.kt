package com.mine.mio.feature.pets.inapp

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.pets.pack.PetClipId
import com.mine.mio.feature.pets.PetInteraction
import com.mine.mio.feature.pets.PetTaskTraceReader
import com.mine.mio.feature.pets.PetVoiceDraft
import com.mine.mio.feature.pets.PetsUiState
import com.mine.mio.feature.pets.component.PetActionBar
import com.mine.mio.feature.pets.component.PetActionBarGapDp
import com.mine.mio.feature.pets.component.PetActionBarHeightDp
import com.mine.mio.feature.pets.component.PetActionBarWidthDp
import com.mine.mio.feature.pets.component.PetClipStrip
import com.mine.mio.feature.pets.component.PetInputCard
import com.mine.mio.feature.pets.component.PetTaskPanel
import com.mine.mio.feature.pets.component.PetVoiceCard
import com.mine.mio.feature.pets.overlay.CardGapDp
import com.mine.mio.feature.pets.overlay.CardMarginDp
import com.mine.mio.feature.pets.overlay.CardWidthDp
import com.mine.mio.feature.pets.overlay.PetAnchor
import com.mine.mio.feature.pets.overlay.PetShortcut
import com.mine.mio.feature.pets.overlay.petActionBarPosition
import com.mine.mio.feature.pets.overlay.petPanelPosition

internal enum class InAppPetPanel { Closed, Menu, Actions, Input, Voice, Tasks }

@Composable
internal fun InAppPetControls(
    panel: InAppPetPanel,
    anchor: PetAnchor,
    origin: IntOffset,
    uiState: PetsUiState,
    interaction: PetInteraction,
    traces: PetTaskTraceReader,
    availableClips: List<PetClipId>,
    onSelectShortcut: (PetShortcut) -> Unit,
    onPlayClip: (PetClipId) -> Unit,
    onOpenVoice: () -> Unit,
    onDismiss: () -> Unit,
) {
    when (panel) {
        InAppPetPanel.Closed -> Unit
        InAppPetPanel.Menu -> InAppActionBar(anchor, origin, actionsExpanded = false, onSelect = onSelectShortcut)
        InAppPetPanel.Actions -> InAppCardHost(anchor, origin, useIme = false, widthDp = ActionsStripWidth) {
            PetClipStrip(clips = availableClips, onSelectClip = onPlayClip)
        }
        InAppPetPanel.Input -> InAppCardHost(anchor, origin, useIme = true) {
            PetInputCard(
                state = uiState,
                onDraft = interaction::onDraft,
                send = { interaction.onSend(onDismiss) },
                onVoice = onOpenVoice,
            )
        }
        InAppPetPanel.Voice -> InAppCardHost(anchor, origin, useIme = false) {
            InAppVoiceCardHost(uiState, interaction, onDismiss)
        }
        InAppPetPanel.Tasks -> InAppCardHost(anchor, origin, useIme = false) {
            PetTaskPanel(uiState, traces, onDismiss)
        }
    }
}

@Composable
private fun InAppActionBar(
    anchor: PetAnchor,
    origin: IntOffset,
    actionsExpanded: Boolean,
    onSelect: (PetShortcut) -> Unit,
) {
    val density = LocalDensity.current
    val sizePx = with(density) { IntSize(PetActionBarWidthDp.dp.roundToPx(), PetActionBarHeightDp.dp.roundToPx()) }
    val gapPx = with(density) { PetActionBarGapDp.dp.roundToPx() }
    val rect = remember(anchor, sizePx, gapPx) { petActionBarPosition(anchor.pet, anchor.safe, sizePx, gapPx) }
    Box(
        modifier = Modifier
            .offset { IntOffset(rect.left - origin.x, rect.top - origin.y) }
            .size(with(density) { rect.width.toDp() }, with(density) { rect.height.toDp() }),
    ) {
        PetActionBar(actionsExpanded = actionsExpanded, onSelect = onSelect)
    }
}

@Composable
private fun InAppCardHost(
    anchor: PetAnchor,
    origin: IntOffset,
    useIme: Boolean,
    widthDp: androidx.compose.ui.unit.Dp = CardWidthDp.dp,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val imeBottom = if (useIme) WindowInsets.ime.getBottom(density) else 0
    val area = remember(anchor, imeBottom) { insetArea(anchor.available(imeBottom), with(density) { CardMarginDp.dp.roundToPx() }) }
    val widthPx = with(density) { widthDp.roundToPx() }.coerceAtMost(area.width.coerceAtLeast(1))
    val gapPx = with(density) { CardGapDp.dp.roundToPx() }
    val estimatePx = with(density) { CardEstimateHeight.roundToPx() }
    var measuredHeight by remember { mutableIntStateOf(0) }
    val heightPx = measuredHeight.takeIf { it > 0 } ?: estimatePx
    val target = remember(anchor.pet, area, widthPx, heightPx, gapPx) {
        petPanelPosition(anchor.pet, area, IntSize(widthPx, heightPx), gapPx)
    }
    val resolvedWidthDp = with(density) { widthPx.toDp() }
    val maxHeightDp = with(density) { area.height.coerceAtLeast(1).toDp() }

    Box(
        modifier = Modifier
            .offset { IntOffset(target.left - origin.x, target.top - origin.y) }
            .width(resolvedWidthDp)
            .heightIn(max = maxHeightDp)
            .onSizeChanged { if (it.height > 0 && it.height != measuredHeight) measuredHeight = it.height },
    ) {
        content()
    }
}

@Composable
private fun InAppVoiceCardHost(
    uiState: PetsUiState,
    interaction: PetInteraction,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var voiceError by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf<PetVoiceDraft?>(null) }
    var starting by remember { mutableStateOf(false) }

    fun beginRecording() {
        voiceError = null
        val ok = interaction.startRecording { result ->
            draft = result
            starting = false
        }
        if (ok) {
            draft = null
            starting = true
        } else {
            starting = false
            voiceError = "暂时无法录音，请重试"
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) beginRecording()
        else {
            starting = false
            voiceError = "未获取麦克风权限"
        }
    }

    fun requestAndRecord() {
        voiceError = null
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            beginRecording()
        } else {
            starting = true
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(Unit) { requestAndRecord() }
    LaunchedEffect(uiState.voice.error) { if (uiState.voice.error != null) starting = false }
    DisposableEffect(Unit) { onDispose { interaction.cancelRecording() } }

    PetVoiceCard(
        state = uiState.voice,
        localError = voiceError ?: uiState.controls.error,
        starting = starting,
        transcript = draft?.text,
        sending = uiState.busy,
        start = ::requestAndRecord,
        stop = interaction::finishRecording,
        send = { draft?.let { interaction.sendVoice(it, onDismiss) } },
        close = {
            interaction.cancelRecording()
            onDismiss()
        },
    )
}

private fun insetArea(area: IntRect, marginPx: Int): IntRect {
    val m = marginPx.coerceAtMost((minOf(area.width, area.height) - 1).coerceAtLeast(0) / 2)
    return IntRect(area.left + m, area.top + m, area.right - m, area.bottom - m)
}

private val ActionsStripWidth = 248.dp
private val CardEstimateHeight = 168.dp

@Preview
@Composable
private fun InAppActionBarPreview() {
    val anchor = PetAnchor(IntRect(24, 240, 200, 480), IntRect(0, 0, 1080, 2200), 2400)
    MioTheme { Box { InAppActionBar(anchor, IntOffset.Zero, actionsExpanded = false) {} } }
}
