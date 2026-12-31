package com.mine.mio.feature.pets

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.EntityActionSheet
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.component.TopLevelPage
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import android.graphics.Bitmap
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.pets.engine.PetSpriteFrameState
import com.mine.mio.feature.pets.engine.PetSpriteCanvas
import com.mine.mio.feature.pets.overlay.PetOverlayPhase
import com.mine.mio.feature.pets.overlay.PetOverlayStatus
import com.mine.mio.core.designsystem.component.MioButton
import com.mine.mio.core.designsystem.theme.mioSpacing

private val petStageSize = 180.dp
private val petStageCorner = 32.dp
private val petBubbleSlotHeight = 36.dp
private val petBubbleCorner = 14.dp

@Composable
internal fun PetsScreen(
    catalog: PetsCatalog,
    status: PetOverlayStatus,
    previewFrame: PetSpriteFrameState<Bitmap>,
    previewLine: String?,
    bottomInset: Dp,
    onPokePreview: () -> Unit,
    onModels: () -> Unit,
    onConfig: () -> Unit,
    onToggle: () -> Unit,
) {
    TopLevelPage(
        title = "桌宠",
        bottomOverlayInset = bottomInset,
        topBarActions = { PetSettingsMenu(onModels, onConfig) },
        contentScrollable = false,
        collapsible = false,
    ) { _, resolvedBottomInset ->
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(bottom = resolvedBottomInset),
            contentAlignment = Alignment.Center,
        ) {
            PetStageControl(catalog, status, previewFrame, previewLine, onPokePreview, onToggle)
        }
    }
}

@Composable
private fun PetSettingsMenu(onModels: () -> Unit, onConfig: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val iconPack = LocalMioIconPack.current
    MioTextButton(onClick = { open = true }) { Text("设置") }
    if (open) {
        EntityActionSheet(
            title = "桌宠设置",
            avatarText = "宠",
            onDismiss = { open = false },
            actions = listOf(
                SheetAction(
                    icon = iconPack.resolve(MioIconKey.HomePets),
                    label = "模型",
                    onClick = {
                        open = false
                        onModels()
                    },
                ),
                SheetAction(
                    icon = iconPack.resolve(MioIconKey.SettingsConfig),
                    label = "绑定",
                    onClick = {
                        open = false
                        onConfig()
                    },
                ),
            ),
        )
    }
}

@Composable
private fun PetStageControl(
    catalog: PetsCatalog,
    status: PetOverlayStatus,
    previewFrame: PetSpriteFrameState<Bitmap>,
    previewLine: String?,
    onPokePreview: () -> Unit,
    onToggle: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m),
    ) {
        val engine = LocalSurfaceEngine.current
        val shapes = LocalMioStyleKit.current.shapes
        Box(
            modifier = Modifier.heightIn(min = petBubbleSlotHeight),
            contentAlignment = Alignment.BottomCenter,
        ) {
            if (!previewLine.isNullOrBlank()) {
                val bubbleShape = shapes.shapeFor(petBubbleCorner)
                Box(
                    modifier = Modifier.surface(engine.surface(SurfaceSlot.Pill), bubbleShape),
                ) {
                    Text(
                        text = previewLine,
                        modifier = Modifier.padding(horizontal = MaterialTheme.mioSpacing.m, vertical = MaterialTheme.mioSpacing.xs),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        val stageShape = shapes.shapeFor(petStageCorner)
        Box(
            modifier = Modifier
                .size(petStageSize)
                .surface(engine.surface(SurfaceSlot.Card), stageShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onPokePreview,
                ),
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(MaterialTheme.mioSpacing.m)) {
                PetSpriteCanvas(previewFrame, Modifier.size(petStageSize - MaterialTheme.mioSpacing.l))
            }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
        ) {
            val summary = listOfNotNull(catalog.model?.name, catalog.assistant?.name?.takeIf(String::isNotBlank))
            if (summary.isNotEmpty()) {
                Text(
                    summary.joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.textColors.secondary,
                )
            }
            MioButton(onClick = onToggle, enabled = catalog.loaded && !status.busy) {
                Text(
                    when (status.phase) {
                        PetOverlayPhase.Stopped -> "启动桌宠"
                        PetOverlayPhase.Starting -> "启动中"
                        PetOverlayPhase.Running -> "停止桌宠"
                        PetOverlayPhase.Stopping -> "停止中"
                    },
                )
            }
            status.error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.textColors.danger)
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PetsScreenPreview() {
    MioTheme {
        PetsScreen(PetsCatalog(loaded = true), PetOverlayStatus(), PetSpriteFrameState(), "在呢~", 0.dp, {}, {}, {}, {})
    }
}
