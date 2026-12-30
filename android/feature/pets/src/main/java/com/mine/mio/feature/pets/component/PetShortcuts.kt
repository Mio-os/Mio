package com.mine.mio.feature.pets.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.MioFilledIconButton
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.pets.pack.PetClipId
import com.mine.mio.feature.pets.overlay.PetBadgeState
import com.mine.mio.feature.pets.overlay.PetShortcut

internal const val PetActionBarWidthDp = 180
internal const val PetActionBarHeightDp = 48
internal const val PetActionBarGapDp = 8

@Composable
internal fun PetActionBar(
    actionsExpanded: Boolean,
    onSelect: (PetShortcut) -> Unit,
    modifier: Modifier = Modifier,
) {
    val barStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.BottomBar)
    Box(
        modifier = modifier.surface(barStyle, MaterialTheme.mioShapes.pill),
    ) {
        Row(
            modifier = Modifier.padding(ActionBarPadding),
            horizontalArrangement = Arrangement.spacedBy(ActionBarItemGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PetShortcut.entries.forEach { item ->
                PetActionBarButton(
                    item = item,
                    highlighted = item == PetShortcut.Actions && actionsExpanded,
                    onClick = { onSelect(item) },
                )
            }
        }
    }
}

@Composable
private fun PetActionBarButton(
    item: PetShortcut,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    val (description, iconKey) = when (item) {
        PetShortcut.Input -> "输入" to MioIconKey.Edit
        PetShortcut.Voice -> "语音" to MioIconKey.SettingsVoice
        PetShortcut.Actions -> "动作" to MioIconKey.HomePets
        PetShortcut.Stop -> "停止桌宠" to MioIconKey.Close
    }
    if (item == PetShortcut.Input) {
        MioFilledIconButton(
            onClick = onClick,
            modifier = Modifier
                .size(ActionBarButtonSize)
                .semantics { contentDescription = description },
        ) {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(iconKey),
                contentDescription = null,
                modifier = Modifier.size(ActionBarIconSize),
            )
        }
        return
    }
    val scheme = MaterialTheme.styleColors.colorScheme
    val pillShape = MaterialTheme.mioShapes.pill
    val buttonSurface = if (highlighted) {
        LocalSurfaceEngine.current.surface(SurfaceSlot.CardSelected, null)
    } else {
        null
    }
    val content = if (highlighted) {
        LocalMioStyleKit.current.controlRenderer.selectedCardContentColor()
    } else {
        scheme.onSurface
    }
    Box(
        modifier = Modifier
            .size(ActionBarButtonSize)
            .then(if (buttonSurface != null) Modifier.surface(buttonSurface, pillShape) else Modifier)
            .clip(pillShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = LocalMioIconPack.current.resolve(iconKey),
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(ActionBarIconSize),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PetClipStrip(
    clips: List<PetClipId>,
    onSelectClip: (PetClipId) -> Unit,
    modifier: Modifier = Modifier,
) {
    val engine = LocalSurfaceEngine.current
    val stripShape = LocalMioStyleKit.current.shapes.shapeFor(ClipStripCorner)
    Box(
        modifier = modifier.surface(engine.surface(SurfaceSlot.BottomBar), stripShape),
    ) {
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingS),
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        ) {
            val chipStyle = engine.surface(SurfaceSlot.ControlRaised)
            val pillShape = MaterialTheme.mioShapes.pill
            clips.forEach { clip ->
                Box(
                    modifier = Modifier
                        .surface(chipStyle, pillShape)
                        .clip(pillShape)
                        .clickable(role = Role.Button, onClick = { onSelectClip(clip) })
                        .padding(horizontal = ClipChipPaddingH, vertical = ClipChipPaddingV),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = clip.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.styleColors.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
internal fun PetRunBadge(state: PetBadgeState, onClickBubble: () -> Unit = {}) {
    val engine = LocalSurfaceEngine.current
    val bubbleShape = LocalMioStyleKit.current.shapes.shapeFor(BubbleCorner)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        val bubble = state.bubbleText
        when {
            bubble != null -> {
                val clickMod = if (state.bubbleClickable) {
                    Modifier.clip(bubbleShape).clickable(role = Role.Button, onClick = onClickBubble)
                } else {
                    Modifier
                }
                Box(
                    modifier = Modifier.surface(engine.surface(SurfaceSlot.Pill), bubbleShape),
                ) {
                    Text(
                        text = bubble,
                        modifier = clickMod.padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingS),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            state.label != null -> {
                Box(modifier = Modifier.surface(engine.surface(SurfaceSlot.Pill), MaterialTheme.mioShapes.pill)) {
                    Text(
                        state.label,
                        Modifier.padding(horizontal = Dimens.spacingS, vertical = Dimens.spacingXs),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            state.unread -> {
                val dotColor = MaterialTheme.styleColors.colorScheme.primary
                Box(
                    Modifier
                        .size(StatusDotSize)
                        .drawBehind { drawCircle(dotColor) }
                        .semantics { contentDescription = "任务有新结果" },
                )
            }
        }
    }
}

private val ActionBarPadding = 4.dp
private val ActionBarItemGap = 4.dp
private val ActionBarButtonSize = 40.dp
private val ActionBarIconSize = 18.dp
private val ClipStripCorner = 18.dp
private val ClipChipPaddingH = 12.dp
private val ClipChipPaddingV = 6.dp
private val StatusDotSize = 8.dp
private val BubbleCorner = 16.dp

@Preview
@Composable
private fun PetActionBarPreview() {
    MioTheme {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS), modifier = Modifier.padding(Dimens.spacingS)) {
            PetActionBar(actionsExpanded = true, onSelect = {})
            PetClipStrip(
                clips = listOf(PetClipId.Idle, PetClipId.Walk, PetClipId.Poke, PetClipId.Done),
                onSelectClip = {},
            )
        }
    }
}

@Preview
@Composable
private fun PetBubblePreview() {
    MioTheme {
        Box(Modifier.size(200.dp, 60.dp)) {
            PetRunBadge(PetBadgeState(bubbleText = "搞定啦！结果已整理好，点击查看。", bubbleClickable = true))
        }
    }
}
