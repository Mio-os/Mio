package com.mine.minechat.feature.assistant.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.feature.assistant.R

// 绑定气泡种类（决定弹层候选与回调走向）。
internal enum class BindingKind { PRESET, WORLD_BOOK, REGEX }

@Composable
internal fun TavernBindingPickerDialogs(
    pickerFor: BindingKind?,
    presetOptions: () -> List<OptionPickerItem>,
    worldBookOptions: () -> List<OptionPickerItem>,
    regexOptions: () -> List<OptionPickerItem>,
    boundPresetId: String?,
    boundBookIds: List<String>,
    boundRegexIds: List<String>,
    onSelectPreset: (String) -> Unit,
    onSelectWorldBook: (String) -> Unit,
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
            emptyMessage = stringResource(R.string.assistant_binding_empty),
        )
        BindingKind.WORLD_BOOK -> SingleOptionPickerDialog(
            title = stringResource(R.string.assistant_binding_worldbook),
            options = worldBookOptions(),
            selectedId = null,
            selectedIds = boundBookIds.toSet(),
            onSelect = onSelectWorldBook,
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
