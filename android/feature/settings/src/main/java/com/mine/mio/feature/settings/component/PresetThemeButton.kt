package com.mine.mio.feature.settings.component

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.ColorCatalogFacade
import com.mine.mio.core.designsystem.theme.LocalDarkMode
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.PresetColorEntry
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.mioSpacing

// 预设主题按钮尺寸
internal val PresetButtonCorner = 16.dp
private val PresetCircleSize = 48.dp
private val PresetCheckSize = 16.dp
private val PresetCircleSelectedRadius = 12.dp
private val PresetCircleNormalRadius = 8.dp

// 单个预设主题按钮：四象限色块圆 + 中心主色圆（选中放大并打勾）+ 主题名
@Composable
internal fun PresetThemeButton(
    theme: PresetColorEntry,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val darkMode = LocalDarkMode.current
    val scheme = theme.getColorScheme(darkMode)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
        modifier = modifier
            .clip(MaterialTheme.mioShapes.shapeFor(PresetButtonCorner))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = LocalIndication.current,
                onClick = onClick,
            )
            .padding(MaterialTheme.mioSpacing.s),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Canvas(
                modifier = Modifier
                    .clip(CircleShape) // geometric-primitive: circular 4-quadrant theme color swatch matching Canvas drawCircle
                    .size(PresetCircleSize),
            ) {
                drawRect(color = scheme.primaryContainer, size = size)
                drawRect(
                    color = scheme.secondaryContainer,
                    size = size,
                    topLeft = Offset(x = size.width / 2, y = 0f),
                )
                drawRect(
                    color = scheme.tertiaryContainer,
                    size = size,
                    topLeft = Offset(x = size.width / 2, y = size.height / 2),
                )
                drawCircle(
                    color = scheme.primary,
                    radius = if (selected) PresetCircleSelectedRadius.toPx() else PresetCircleNormalRadius.toPx(),
                    center = Offset(x = size.width / 2, y = size.height / 2),
                )
            }
            if (selected) {
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.Check),
                    contentDescription = null,
                    tint = scheme.onPrimary,
                    modifier = Modifier.size(PresetCheckSize),
                )
            }
        }
        ProvideTextStyle(value = MaterialTheme.typography.labelMedium.copy(color = scheme.primary)) {
            Text(stringResource(theme.nameResId))
        }
    }
}

// 预设主题横向网格（可横向滚动）
@Composable
internal fun PresetThemeButtonGroup(
    themeId: String,
    modifier: Modifier = Modifier,
    colorCatalog: ColorCatalogFacade? = null,
    onChangeTheme: (String) -> Unit,
) {
    val presets = rememberSettingsColorCatalog(colorCatalog)?.presets().orEmpty()
    Column(
        modifier = modifier.padding(MaterialTheme.mioSpacing.m),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.SpaceAround,
        ) {
            presets.forEach { theme ->
                key(theme.id) {
                    PresetThemeButton(
                        theme = theme,
                        selected = theme.id == themeId,
                        onClick = { onChangeTheme(theme.id) },
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PresetThemeButtonGroupPreview() {
    MioTheme {
        var themeId by remember { mutableStateOf("claude") }
        PresetThemeButtonGroup(
            themeId = themeId,
            onChangeTheme = { themeId = it },
        )
    }
}