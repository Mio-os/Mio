package com.mine.minechat.feature.settings.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.SectionLabel
import com.mine.minechat.core.designsystem.theme.ColorSchemeArgbSize
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.ThemeColorSlot
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.settings.R

private val PaletteCellHeight = 56.dp
private val PaletteSampleSize = 32.dp
private val PaletteSampleBorder = 1.dp

@Composable
internal fun ThemePaletteGrid(
    group: ThemePaletteGroup,
    colors: List<Long>,
    onColorOpen: (ThemeColorSlot) -> Unit,
) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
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
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceBright,
    ) {
        Row(
            modifier = Modifier.heightIn(min = PaletteCellHeight).padding(Dimens.spacingS),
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
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

@Composable
internal fun ThemeColorSample(argb: Long) {
    val shape = MaterialTheme.shapes.small
    Box(
        Modifier.size(PaletteSampleSize)
            .clip(shape)
            .background(Color(argb))
            .border(PaletteSampleBorder, MaterialTheme.colorScheme.outlineVariant, shape),
    )
}

@Preview(showBackground = true)
@Composable
private fun ThemePaletteGridPreview() {
    MineChatTheme {
        ThemePaletteGrid(themePaletteGroups.first(), List(ColorSchemeArgbSize) { 0xFF5489C0L }) {}
    }
}
