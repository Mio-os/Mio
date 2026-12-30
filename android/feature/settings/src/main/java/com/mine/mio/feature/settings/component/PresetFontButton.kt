package com.mine.mio.feature.settings.component

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.surface
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.PresetFontGroup
import com.mine.mio.core.designsystem.theme.PresetFontGroups
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot

// 预设字体按钮尺寸
private val PresetFontBoxWidth = 88.dp
private val PresetFontBoxHeight = 52.dp
private val PresetFontBoxCorner = 12.dp
private val PresetFontCheckSize = 16.dp
private val PresetFontCheckIconSize = 12.dp

// 单个预设字体按钮：预览框 + 选中描边与打勾 + 字体组名
@Composable
internal fun PresetFontButton(
    group: PresetFontGroup,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val boxShape = LocalMioStyleKit.current.shapes.shapeFor(PresetFontBoxCorner)
    val surfaceSlot = if (selected) SurfaceSlot.CardSelected else SurfaceSlot.ControlInset
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        modifier = modifier
            .clip(MaterialTheme.mioShapes.shapeFor(PresetButtonCorner))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = LocalIndication.current,
                onClick = onClick,
            )
            .padding(Dimens.spacingS),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(width = PresetFontBoxWidth, height = PresetFontBoxHeight)
                .surface(LocalSurfaceEngine.current.surface(surfaceSlot, null), boxShape)
                .clip(boxShape),
        ) {
            Text(
                text = "你好,Mine",
                fontFamily = group.family,
                style = MaterialTheme.typography.titleMedium,
                color = if (selected) {
                    LocalMioStyleKit.current.controlRenderer.selectedCardContentColor()
                } else {
                    MaterialTheme.textColors.primary
                },
            )
            if (selected) {
                PresetFontCheckBadge(modifier = Modifier.align(Alignment.TopEnd))
            }
        }
        ProvideTextStyle(value = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.styleColors.colorScheme.primary)) {
            Text(stringResource(group.nameRes))
        }
    }
}

// 选中角标：右上角 Badge 槽位 + 勾
@Composable
private fun PresetFontCheckBadge(modifier: Modifier = Modifier) {
    val badgeShape = LocalMioStyleKit.current.tokens.shapes.pill
    val engine = LocalSurfaceEngine.current
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .padding(Dimens.spacingXs)
            .size(PresetFontCheckSize)
            .surface(engine.surface(SurfaceSlot.Badge, null), badgeShape)
            .clip(badgeShape),
    ) {
        Icon(
            imageVector = LocalMioIconPack.current.resolve(MioIconKey.Check),
            contentDescription = null,
            tint = engine.badgeContentColor(),
            modifier = Modifier.size(PresetFontCheckIconSize),
        )
    }
}

// 预设字体横向网格（可横向滚动）
@Composable
internal fun PresetFontButtonGroup(
    fontGroupId: String,
    modifier: Modifier = Modifier,
    onChangeFont: (String) -> Unit,
) {
    Column(
        modifier = modifier.padding(Dimens.spacingM),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.SpaceAround,
        ) {
            PresetFontGroups.forEach { group ->
                key(group.id) {
                    PresetFontButton(
                        group = group,
                        selected = group.id == fontGroupId,
                        onClick = { onChangeFont(group.id) },
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PresetFontButtonGroupPreview() {
    MioTheme {
        PresetFontButtonGroup(
            fontGroupId = "monospace",
            onChangeFont = {},
        )
    }
}