package com.mine.mio.feature.settings.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.settings.R
import com.mine.mio.feature.settings.ThemePalettePage
import com.mine.mio.feature.settings.ThemeSlotTarget
import com.mine.mio.core.designsystem.R as DesignR
import com.mine.mio.core.designsystem.component.MioButton
import com.mine.mio.core.designsystem.component.MioModalBottomSheet
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing

@Composable
internal fun ThemeSlotColorSheet(
    target: ThemeSlotTarget,
    original: Long,
    onDismiss: () -> Unit,
    onApply: (Int) -> Unit,
) {
    MioModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
    ) {
        ThemeSlotColorSheetContent(
            item = themePaletteItemsBySlot.getValue(target.slot),
            page = target.page,
            original = original,
            onDismiss = onDismiss,
            onApply = onApply,
        )
    }
}

@Composable
private fun ThemeSlotColorSheetContent(
    item: ThemePaletteItem,
    page: ThemePalettePage,
    original: Long,
    onDismiss: () -> Unit,
    onApply: (Int) -> Unit,
) {
    var hex by remember(page, item.slot, original) { mutableStateOf(formatThemeSlotHex(original)) }
    var hsl by remember(page, item.slot, original) { mutableStateOf(PickerHsl.fromRgb(original.toInt())) }
    val rgb = parseThemeSlotHex(hex)
    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(
            start = MaterialTheme.mioBaselines.pageSideInset, end = MaterialTheme.mioBaselines.pageSideInset, bottom = MaterialTheme.mioSpacing.l,
        ),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
    ) {
        Text(stringResource(item.label), style = MaterialTheme.typography.titleLarge)
        val pageLabel = if (page == ThemePalettePage.Light) R.string.settings_theme_light else R.string.settings_theme_dark
        Text(
            stringResource(
                R.string.settings_theme_slot_caption, stringResource(pageLabel),
                item.slot.name.replaceFirstChar(Char::lowercase),
            ),
            color = MaterialTheme.textColors.secondary,
            style = MaterialTheme.typography.bodySmall,
        )
        ThemeColorPickerControls(hsl) { value ->
            hsl = value
            hex = formatThemeSlotHex(value.rgb().toLong())
        }
        EditorTextField(
            label = stringResource(R.string.settings_theme_slot_hex),
            value = hex,
            onValueChange = { value ->
                hex = value
                parseThemeSlotHex(value)?.let { hsl = PickerHsl.fromRgb(it) }
            },
            maxLines = 1,
            isError = rgb == null,
            supportingText = if (rgb == null) stringResource(R.string.settings_theme_slot_hex_invalid) else null,
        )
        ThemeSlotColorFooter(original, rgb, onDismiss, onApply)
    }
}

@Composable
private fun ThemeSlotColorFooter(original: Long, rgb: Int?, onDismiss: () -> Unit, onApply: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s)) {
            ColorComparison(R.string.settings_theme_slot_original, original)
            val candidate = rgb?.let { (original and 0xFF000000L) or it.toLong() } ?: original
            ColorComparison(R.string.settings_theme_slot_candidate, candidate)
        }
        Row {
            MioTextButton(onClick = onDismiss) { Text(stringResource(DesignR.string.common_cancel)) }
            MioButton(onClick = { rgb?.let(onApply) }, enabled = rgb != null) {
                Text(stringResource(R.string.settings_theme_slot_done))
            }
        }
    }
}

@Composable
private fun ColorComparison(label: Int, argb: Long) {
    Column {
        ThemeColorSample(argb)
        Text(stringResource(label), style = MaterialTheme.typography.labelSmall)
    }
}

@Preview(showBackground = true)
@Composable
private fun ThemeSlotColorSheetPreview() {
    MioTheme {
        ThemeSlotColorSheetContent(themePaletteGroups.first().bands.first().colors.first(), ThemePalettePage.Light, 0xFF1F6FEBL, {}, {})
    }
}
