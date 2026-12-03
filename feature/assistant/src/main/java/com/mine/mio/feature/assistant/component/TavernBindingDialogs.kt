package com.mine.mio.feature.assistant.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.OptionPickerItem
import com.mine.mio.core.designsystem.component.SingleOptionPickerDialog
import com.mine.mio.feature.assistant.R

internal enum class BindingKind { PRESET, REGEX }

@Composable
internal fun TavernBindingPickerDialogs(
    pickerFor: BindingKind?,
    presetOptions: () -> List<OptionPickerItem>,
    regexOptions: () -> List<OptionPickerItem>,
    boundPresetId: String?,
    boundRegexIds: List<String>,
    onSelectPreset: (String) -> Unit,
    onSelectRegex: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    when (pickerFor) {
        BindingKind.PRESET -> SingleOptionPickerDialog(
            title = stringResource(R.string.assistant_binding_preset),
            options = presetOptions(),
            selectedId = boundPresetId,
            onSelect = onSelectPreset,
            onDismiss = onDismiss,
        )
        BindingKind.REGEX -> SingleOptionPickerDialog(
            title = stringResource(R.string.assistant_binding_regex),
            options = regexOptions(),
            selectedId = null,
            selectedIds = boundRegexIds.toSet(),
            onSelect = onSelectRegex,
            onDismiss = onDismiss,
        )
        null -> Unit
    }
}
