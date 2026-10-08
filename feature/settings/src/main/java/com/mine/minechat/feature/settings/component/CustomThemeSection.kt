package com.mine.minechat.feature.settings.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.LocalDarkMode
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.frozenColorScheme
import com.mine.minechat.core.designsystem.theme.withBakedSchemes
import com.mine.minechat.core.model.CustomTheme
import com.mine.minechat.core.model.ThemeColorMode
import com.mine.minechat.core.model.newCustomThemeTemplate
import com.mine.minechat.feature.settings.R

// 自定义主题列表项里的四象限色块圆尺寸（私有，仅本文件使用）
private val CustomSwatchSize = 40.dp
private val CustomSwatchCheckSize = 16.dp
private val CustomSwatchSelectedRadius = 10.dp
private val CustomSwatchNormalRadius = 6.dp

// 自定义主题区块空态外边距（页内区块 in-flow 提示：上方恒有预设网格与区块头，
// 不适用「整页空态双轴居中」标准，走公共 EmptyStateHint + 外边距）
private val SectionHintPadding = 32.dp

/** 自定义主题区块头：小标题 + 右侧「新建」按钮。 */
@Composable
internal fun CustomThemeHeaderRow(onCreateClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(R.string.settings_custom_theme),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        FilledTonalButton(onClick = onCreateClick) {
            Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.settings_add_theme))
        }
    }
}

/** 自定义主题列表：空则灰提示，否则每主题一张 CardGroup 行（色块圆 + 名称 + 编辑/删除）。 */
@Composable
internal fun CustomThemeList(
    customThemes: List<CustomTheme>,
    selectedThemeId: String,
    onThemeSelect: (String) -> Unit,
    onEditClick: (String) -> Unit,
    onDeleteRequest: (CustomTheme) -> Unit,
) {
    if (customThemes.isEmpty()) {
        EmptyStateHint(
            text = stringResource(R.string.settings_no_custom_themes),
            modifier = Modifier.padding(SectionHintPadding),
        )
        return
    }
    customThemes.forEach { theme ->
        CardGroup {
            item(
                onClick = { onThemeSelect(theme.id) },
                leadingContent = {
                    CustomThemeSwatch(
                        theme = theme,
                        selected = selectedThemeId == theme.id,
                    )
                },
                headlineContent = {
                    Text(
                        theme.name.ifEmpty { stringResource(R.string.settings_unnamed_theme) }
                    )
                },
                trailingContent = {
                    Row {
                        IconButton(onClick = { onEditClick(theme.id) }) {
                            Icon(AppIcons.Settings_Edit, contentDescription = null)
                        }
                        IconButton(onClick = { onDeleteRequest(theme) }) {
                            Icon(
                                AppIcons.Settings_Delete,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                },
            )
        }
    }
}

/** 自定义主题的四象限色块圆（选中放大中心 + 打勾），读取创建时冻结的色板产物。 */
@Composable
private fun CustomThemeSwatch(
    theme: CustomTheme,
    selected: Boolean,
) {
    val scheme = theme.frozenColorScheme(LocalDarkMode.current) ?: return
    Box(contentAlignment = Alignment.Center) {
        Canvas(
            modifier = Modifier
                .clip(CircleShape)
                .size(CustomSwatchSize),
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
                radius = if (selected) CustomSwatchSelectedRadius.toPx() else CustomSwatchNormalRadius.toPx(),
                center = Offset(x = size.width / 2, y = size.height / 2),
            )
        }
        if (selected) {
            Icon(
                imageVector = AppIcons.Settings_Check,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(CustomSwatchCheckSize),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun CustomThemeSectionPreview() {
    MineChatTheme {
        Column(modifier = Modifier.padding(16.dp)) {
            CustomThemeHeaderRow(onCreateClick = {})
            CustomThemeList(
                customThemes = listOf(
                    newCustomThemeTemplate(ThemeColorMode.One)
                        .copy(id = "custom-1", name = "我的主题")
                        .withBakedSchemes(),
                    newCustomThemeTemplate(ThemeColorMode.Three)
                        .copy(
                            id = "custom-2",
                            name = "",
                            seedColorsArgb = listOf(0xFF006A60, 0xFF7D5260, 0xFF625B71),
                        )
                        .withBakedSchemes(),
                ),
                selectedThemeId = "custom-1",
                onThemeSelect = {},
                onEditClick = {},
                onDeleteRequest = {},
            )
        }
    }
}
