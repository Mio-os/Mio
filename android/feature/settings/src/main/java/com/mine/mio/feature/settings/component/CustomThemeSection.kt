package com.mine.mio.feature.settings.component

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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.EntityActionSheet
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.ColorCatalogFacade
import com.mine.mio.core.designsystem.theme.LocalDarkMode
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.ThemeColorMode
import com.mine.mio.core.model.newCustomThemeTemplate
import com.mine.mio.feature.settings.R
import com.mine.mio.core.designsystem.R as DesignR
import com.mine.mio.core.designsystem.theme.mioIcons
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.component.MioTonalButton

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
        MioTonalButton(onClick = onCreateClick) {
            Icon(
                LocalMioIconPack.current.resolve(MioIconKey.Add),
                contentDescription = null,
                modifier = Modifier.size(MaterialTheme.mioIcons.smMd),
            )
            Spacer(Modifier.width(MaterialTheme.mioSpacing.xs))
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
    colorCatalog: ColorCatalogFacade? = null,
) {
    if (customThemes.isEmpty()) {
        EmptyStateHint(
            text = stringResource(R.string.settings_no_custom_themes),
            modifier = Modifier.padding(SectionHintPadding),
        )
        return
    }
    var actionTarget by remember { mutableStateOf<CustomTheme?>(null) }
    val resolvedCatalog = rememberSettingsColorCatalog(colorCatalog)
    val engine = LocalSurfaceEngine.current
    val canvasBg = engine.pageCanvasColor()
    val fallbackCardColor = engine.cardContainerColor()
    customThemes.forEach { theme ->
        key(theme.id) {
            val title = theme.name.ifEmpty { stringResource(R.string.settings_unnamed_theme) }
            val selected = selectedThemeId == theme.id
            val slot = if (selected) SurfaceSlot.CardSelected else SurfaceSlot.Card
            val cardStyle = engine.surface(slot, null)
            val cardTopColor = when (val fill = cardStyle.fill) {
                is SurfaceFill.Solid -> fill.color
                is SurfaceFill.Grain -> fill.color
                is SurfaceFill.Gradient -> fill.colors.firstOrNull() ?: fallbackCardColor
                is SurfaceFill.Glass -> fill.tint.copy(alpha = fill.tintAlpha)
                is SurfaceFill.Image -> fallbackCardColor
            }
            val cardBackground = cardTopColor.compositeOver(canvasBg)
            EntityCard(
                title = title,
                selected = selected,
                onClick = { onEditClick(theme.id) },
                leading = {
                    CustomThemeSwatch(
                        theme = theme,
                        colorCatalog = resolvedCatalog,
                        cardBackground = cardBackground,
                        description = stringResource(R.string.settings_apply_custom_theme, title),
                        selected = selected,
                        onSelect = { onThemeSelect(theme.id) },
                    )
                },
                onMore = { actionTarget = theme },
            )
        }
    }
    actionTarget?.let { theme ->
        val title = theme.name.ifEmpty { stringResource(R.string.settings_unnamed_theme) }
        EntityActionSheet(
            title = title,
            actions = listOf(
                SheetAction(
                    icon = LocalMioIconPack.current.resolve(MioIconKey.Delete),
                    label = stringResource(DesignR.string.common_delete),
                    destructive = true,
                ) {
                    actionTarget = null
                    onDeleteRequest(theme)
                },
            ),
            onDismiss = { actionTarget = null },
        )
    }
}

@Composable
private fun CustomThemeSwatch(
    theme: CustomTheme,
    colorCatalog: ColorCatalogFacade?,
    cardBackground: Color,
    description: String,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val dark = LocalDarkMode.current
    val scheme = remember(theme, dark, colorCatalog) { colorCatalog?.decodeFrozenScheme(theme, dark) }
    val base = scheme?.primaryContainer ?: MaterialTheme.styleColors.colorScheme.surfaceContainerHigh
    val right = scheme?.secondaryContainer
    val bottomRight = scheme?.tertiaryContainer
    val center = scheme?.primary ?: MaterialTheme.styleColors.colorScheme.primary
    val decoration = remember(cardBackground, base, right, bottomRight, center, selected) {
        themeSwatchDecoration(cardBackground, base, right, bottomRight, center, selected)
    }
    Box(
        modifier = Modifier
            .size(CustomSwatchSize)
            .clip(CircleShape) // geometric-primitive: circular 4-quadrant theme color swatch matching Canvas drawCircle outline
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.matchParentSize()) {
            drawSwatch(base, right, bottomRight, center, selected, decoration.outline)
        }
        decoration.check?.let { tint ->
            Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.Check),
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
    MioTheme {
        Column(modifier = Modifier.padding(16.dp)) {
            CustomThemeHeaderRow(onCreateClick = {})
            CustomThemeList(
                customThemes = listOf(
                    newCustomThemeTemplate(ThemeColorMode.One)
                        .copy(id = "custom-1", name = "我的主题"),
                    newCustomThemeTemplate(ThemeColorMode.Three)
                        .copy(
                            id = "custom-2",
                            name = "",
                            seedColorsArgb = listOf(0xFF006A60, 0xFF7D5260, 0xFF625B71),
                        ),
                ),
                selectedThemeId = "custom-1",
                onThemeSelect = {},
                onEditClick = {},
                onDeleteRequest = {},
            )
        }
    }
}
