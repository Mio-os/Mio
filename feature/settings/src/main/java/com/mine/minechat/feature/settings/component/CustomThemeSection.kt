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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import com.mine.minechat.core.designsystem.component.AppPopover
import com.mine.minechat.core.designsystem.component.AppPopoverState
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.rememberAppPopoverState
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.LocalDarkMode
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.frozenColorScheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.designsystem.theme.withBakedSchemes
import com.mine.minechat.core.model.CustomTheme
import com.mine.minechat.core.model.ThemeColorMode
import com.mine.minechat.core.model.newCustomThemeTemplate
import com.mine.minechat.feature.settings.R
import com.mine.minechat.core.designsystem.R as DesignR

// 自定义主题列表项四象限色块圆尺寸
private val CustomSwatchSize = 40.dp
private val CustomSwatchCheckSize = 16.dp
private val CustomSwatchSelectedRadius = 10.dp
private val CustomSwatchNormalRadius = 6.dp
private val CustomSwatchOutlineWidth = 1.dp

// 自定义主题区块空态提示外边距
private val SectionHintPadding = 32.dp

// 自定义主题区块头：小标题 + 右侧「新建」按钮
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
            color = MaterialTheme.textColors.link,
        )
        FilledTonalButton(onClick = onCreateClick) {
            Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.settings_add_theme))
        }
    }
}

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
    val pageScheme = MaterialTheme.colorScheme
    val dark = LocalDarkMode.current
    val selectedScheme = remember(pageScheme, dark) {
        pageScheme.copy(surfaceBright = selectedThemeCardColor(pageScheme.surfaceBright, dark))
    }
    customThemes.forEach { theme ->
        key(theme.id) {
            val title = theme.name.ifEmpty { stringResource(R.string.settings_unnamed_theme) }
            val selected = selectedThemeId == theme.id
            val cardScheme = if (selected) selectedScheme else pageScheme
            val cardBackground = cardScheme.surfaceBright.compositeOver(pageScheme.surfaceContainer)
            MaterialTheme(colorScheme = cardScheme) {
                EntityCard(
                    title = title,
                    onClick = { onEditClick(theme.id) },
                    leading = {
                        CustomThemeSwatch(
                            theme = theme,
                            cardBackground = cardBackground,
                            description = stringResource(R.string.settings_apply_custom_theme, title),
                            selected = selected,
                            onSelect = { onThemeSelect(theme.id) },
                        )
                    },
                    trailing = { CustomThemeMoreMenu(onDelete = { onDeleteRequest(theme) }) },
                )
            }
        }
    }
}

@Composable
internal fun CustomThemeMoreMenu(
    onDelete: () -> Unit,
    menu: AppPopoverState = rememberAppPopoverState(),
) {
    AppPopover(state = menu) {
        IconButton(onClick = menu::toggle) {
            Icon(AppIcons.More_Vertical, contentDescription = stringResource(DesignR.string.common_more))
        }
        DropdownMenu(
            expanded = menu.expanded,
            onDismissRequest = menu::dismiss,
            properties = PopupProperties(
                focusable = false,
                dismissOnBackPress = false,
                dismissOnClickOutside = false,
            ),
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(DesignR.string.common_delete), color = MaterialTheme.textColors.danger) },
                onClick = {
                    menu.dismiss()
                    onDelete()
                },
            )
        }
    }
}

@Composable
private fun CustomThemeSwatch(
    theme: CustomTheme,
    cardBackground: Color,
    description: String,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val dark = LocalDarkMode.current
    val scheme = remember(theme, dark) { theme.frozenColorScheme(dark) }
    val base = scheme?.primaryContainer ?: MaterialTheme.colorScheme.surfaceContainerHigh
    val right = scheme?.secondaryContainer
    val bottomRight = scheme?.tertiaryContainer
    val center = scheme?.primary ?: MaterialTheme.colorScheme.primary
    val decoration = remember(cardBackground, base, right, bottomRight, center, selected) {
        themeSwatchDecoration(cardBackground, base, right, bottomRight, center, selected)
    }
    Box(
        modifier = Modifier
            .size(CustomSwatchSize)
            .clip(CircleShape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.matchParentSize()) {
            drawSwatch(base, right, bottomRight, center, selected, decoration.outline)
        }
        decoration.check?.let { tint ->
            Icon(
                imageVector = AppIcons.Settings_Check,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(CustomSwatchCheckSize),
            )
        }
    }
}

private fun DrawScope.drawSwatch(
    base: Color,
    right: Color?,
    bottomRight: Color?,
    center: Color,
    selected: Boolean,
    outline: Color?,
) {
    drawRect(color = base)
    right?.let { drawRect(color = it, size = size, topLeft = Offset(x = size.width / 2, y = 0f)) }
    bottomRight?.let { drawRect(color = it, size = size, topLeft = Offset(x = size.width / 2, y = size.height / 2)) }
    drawCircle(
        color = center,
        radius = if (selected) CustomSwatchSelectedRadius.toPx() else CustomSwatchNormalRadius.toPx(),
    )
    outline?.let {
        val width = CustomSwatchOutlineWidth.toPx()
        drawCircle(color = it, radius = (size.minDimension - width) / 2, style = Stroke(width))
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
