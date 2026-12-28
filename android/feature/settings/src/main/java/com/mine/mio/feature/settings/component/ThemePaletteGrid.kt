package com.mine.mio.feature.settings.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.SectionLabel
import com.mine.mio.core.designsystem.theme.ColorSchemeArgbSize
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.ThemeColorSlot
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStroke
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.settings.R

private val PaletteCellHeight = 56.dp
private val PaletteSampleSize = 32.dp
private val PaletteSampleBorder = 1.dp

@Composable
internal fun ThemePaletteGrid(
    group: ThemePaletteGroup,
    colors: List<Long>,
    onColorOpen: (ThemeColorSlot) -> Unit,
) {
    val shapes = LocalMioStyleKit.current.shapes
    val groupShape = shapes.shapeFor(shapes.largeCorner)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card), groupShape),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(Dimens.spacingM),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SectionLabel(stringResource(group.title), Modifier.weight(1f))
                Text(
                    text = stringResource(R.string.settings_theme_count, group.bands.sumOf { it.colors.size }),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.textColors.secondary,
                )
            }
            group.bands.forEach { band -> ThemePaletteBandContent(band, colors, onColorOpen) }
        }
    }
}

@Composable
private fun ThemePaletteBandContent(
    band: ThemePaletteBand,
    colors: List<Long>,
    onColorOpen: (ThemeColorSlot) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        band.title?.let {
            Text(
                stringResource(it),
                color = MaterialTheme.textColors.secondary,
                style = MaterialTheme.typography.labelMedium,
            )
        }
        band.colors.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                pair.forEach { item ->
                    ThemePaletteCell(
                        item,
                        argb = colors[item.slot.argbIndex],
                        onClick = { onColorOpen(item.slot) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ThemePaletteCell(item: ThemePaletteItem, argb: Long, onClick: () -> Unit, modifier: Modifier) {
    val shapes = LocalMioStyleKit.current.shapes
    val cellShape = shapes.shapeFor(shapes.mediumCorner)
    Box(
        modifier = modifier.surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlRaised), cellShape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(cellShape)
                .clickable(role = Role.Button, onClick = onClick)
                .heightIn(min = PaletteCellHeight)
                .padding(Dimens.spacingS),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            ThemeColorSample(argb)
            Column {
                Text(stringResource(item.label), style = MaterialTheme.typography.labelMedium)
                Text(
                    formatThemeSlotHex(argb),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.textColors.secondary,
                    fontFamily = MaterialTheme.mioCodeFontFamily,
                )
            }
        }
    }
}

@Composable
internal fun ThemeColorSample(argb: Long) {
    val shape = MaterialTheme.shapes.small
    Box(
        Modifier
            .size(PaletteSampleSize)
            .surface(
                SurfaceStyle(
                    fill = SurfaceFill.Solid(Color(argb)),
                    stroke = SurfaceStroke(PaletteSampleBorder, MaterialTheme.colorScheme.outlineVariant),
                ),
                shape,
            ),
    )
}

@Preview(showBackground = true)
@Composable
private fun ThemePaletteGridPreview() {
    MioTheme {
        ThemePaletteGrid(themePaletteGroups.first(), List(ColorSchemeArgbSize) { 0xFF5489C0L }) {}
    }
}
