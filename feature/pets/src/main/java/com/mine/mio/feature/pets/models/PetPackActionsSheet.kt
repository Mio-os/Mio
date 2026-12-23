package com.mine.mio.feature.pets.models

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.pets.engine.PetSpriteFrameState
import com.mine.mio.core.pets.pack.LoadedPetPack
import com.mine.mio.core.pets.pack.PetClipId
import com.mine.mio.core.pets.pack.PetPackEntry
import com.mine.mio.feature.pets.engine.PetSpriteCanvas
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import com.mine.mio.core.designsystem.component.MioChip
import com.mine.mio.core.designsystem.component.MioModalBottomSheet

private val ActionsSheetStageSize = 152.dp
private val ActionsSheetStageCorner = 24.dp
private const val ActionsPreviewEdgePx = 256

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PetPackActionsSheet(
    pack: PetPackEntry,
    loadPack: suspend (String) -> LoadedPetPack<Bitmap>?,
    onDismiss: () -> Unit,
) {
    var loaded by remember(pack.path) { mutableStateOf<LoadedPetPack<Bitmap>?>(null) }
    var activeClip by remember(pack.path) { mutableStateOf(PetClipId.Idle) }
    var playNonce by remember(pack.path) { mutableLongStateOf(0L) }
    var frameState by remember(pack.path) { mutableStateOf(PetSpriteFrameState<Bitmap>()) }

    LaunchedEffect(pack.path) {
        val next = runSuspendCatching { loadPack(pack.path) }
            .onFailure { MineLog.w("Pets", "加载桌宠动作包失败: path=${pack.path}", it) }
            .getOrNull()
        if (!isActive) {
            next?.recycle()
            return@LaunchedEffect
        }
        val old = loaded
        // 先切断旧帧引用再回收旧 Bitmap，避免 Android 10 HWUI 在过渡帧绘制已 recycle 位图崩溃
        val initialFrame = next?.clipFor(PetClipId.Idle)?.frames?.firstOrNull()
        frameState = if (initialFrame != null) {
            PetSpriteFrameState(initialFrame, PetClipId.Idle, revision = frameState.revision + 1)
        } else {
            PetSpriteFrameState(revision = frameState.revision + 1)
        }
        loaded = next
        activeClip = PetClipId.Idle
        old?.recycle()
    }
    DisposableEffect(pack.path) {
        onDispose {
            frameState = PetSpriteFrameState(revision = frameState.revision + 1)
            loaded?.recycle()
            loaded = null
        }
    }
    LaunchedEffect(loaded, activeClip, playNonce) {
        val current = loaded ?: return@LaunchedEffect
        val clip = current.clipFor(activeClip)
        if (clip.frames.isEmpty()) return@LaunchedEffect
        var idx = 0
        var rev = frameState.revision
        while (isActive) {
            frameState = PetSpriteFrameState(clip.frames[idx], clip.id, revision = ++rev)
            delay(clip.frameDurationMs)
            idx++
            if (idx >= clip.frames.size) {
                if (clip.loop) idx = 0 else {
                    activeClip = PetClipId.Idle
                    break
                }
            }
        }
    }

    val clips = remember(loaded) {
        val keys = loaded?.clips?.keys.orEmpty()
        PetClipId.entries.filter { it in keys }
    }

    MioModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        PetPackActionsSheetContent(
            title = pack.name,
            frameState = frameState,
            clips = clips,
            activeClip = activeClip,
            onSelectClip = { clip ->
                activeClip = clip
                playNonce++
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PetPackActionsSheetContent(
    title: String,
    frameState: PetSpriteFrameState<Bitmap>,
    clips: List<PetClipId>,
    activeClip: PetClipId,
    onSelectClip: (PetClipId) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = Dimens.spacingL)
            .padding(bottom = Dimens.spacingXl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.textColors.primary,
        )
        val stageShape = LocalMioStyleKit.current.shapes.shapeFor(ActionsSheetStageCorner)
        Box(
            modifier = Modifier
                .size(ActionsSheetStageSize)
                .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset), stageShape),
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(Dimens.spacingM)) {
                PetSpriteCanvas(frameState, Modifier.size(ActionsSheetStageSize - Dimens.spacingL))
            }
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        ) {
            clips.forEach { clip ->
                MioChip(
                    selected = clip == activeClip,
                    onClick = { onSelectClip(clip) },
                    label = { Text(clip.label) },
                )
            }
        }
    }
}

internal const val PetActionsSheetPreviewPx = ActionsPreviewEdgePx

@Preview(showBackground = true)
@Composable
private fun PetPackActionsSheetPreview() {
    MioTheme {
        PetPackActionsSheetContent(
            title = "Mio 小团子",
            frameState = PetSpriteFrameState(),
            clips = listOf(PetClipId.Idle, PetClipId.Walk, PetClipId.Poke, PetClipId.Thinking, PetClipId.Done),
            activeClip = PetClipId.Poke,
            onSelectClip = {},
        )
    }
}
