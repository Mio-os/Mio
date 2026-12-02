package com.mine.mio.feature.pets

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.MorphPopup
import com.mine.mio.core.designsystem.component.TopLevelPage
import com.mine.mio.core.designsystem.component.rememberAppPopoverState
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import android.graphics.Bitmap
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.pets.engine.PetSpriteFrameState
import com.mine.mio.feature.pets.engine.PetSpriteCanvas
import com.mine.mio.feature.pets.overlay.PetOverlayPhase
import com.mine.mio.feature.pets.overlay.PetOverlayStatus

private val petSettingsMenuCorner = 20.dp
private val petSettingsMenuWidth = 216.dp
private val petSettingsTileCorner = 14.dp
private val petSettingsTileIconSize = 20.dp
private val petSettingsTilePaddingV = 14.dp
private val petSettingsMenuPadding = 10.dp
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
    val menu = rememberAppPopoverState()
    val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, null)
    MorphPopup(
        state = menu,
        cornerRadius = petSettingsMenuCorner,
        surfaceStyle = surfaceStyle,
        hideAnchorWhileOpen = false,
        anchor = {
            TextButton(onClick = menu::toggle) { Text("设置") }
        },
    ) {
        Row(
            modifier = Modifier
                .width(petSettingsMenuWidth)
                .padding(petSettingsMenuPadding),
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            PetSettingsTile(
                icon = AppIcons.Home_Pets,
                label = "模型",
                onClick = {
                    menu.dismiss()
                    onModels()
                },
                modifier = Modifier.weight(1f),
            )
            PetSettingsTile(
                icon = AppIcons.Settings_Config,
                label = "绑定",
                onClick = {
                    menu.dismiss()
                    onConfig()
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun PetSettingsTile(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(petSettingsTileCorner))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f))
            .clickable(onClick = onClick)
            .padding(vertical = petSettingsTilePaddingV),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(petSettingsTileIconSize),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.textColors.primary,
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
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        Box(
            modifier = Modifier.height(petBubbleSlotHeight),
            contentAlignment = Alignment.BottomCenter,
        ) {
            if (!previewLine.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(petBubbleCorner),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Text(
                        text = previewLine,
                        modifier = Modifier.padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingXs),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Surface(
            modifier = Modifier
                .size(petStageSize)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onPokePreview,
                ),
            shape = RoundedCornerShape(petStageCorner),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(Dimens.spacingM)) {
                PetSpriteCanvas(previewFrame, Modifier.size(petStageSize - Dimens.spacingL))
            }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        ) {
            val summary = listOfNotNull(catalog.model?.name, catalog.assistant?.name?.takeIf(String::isNotBlank))
            if (summary.isNotEmpty()) {
                Text(
                    summary.joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.textColors.secondary,
                )
            }
            Button(onClick = onToggle, enabled = catalog.loaded && !status.busy) {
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
