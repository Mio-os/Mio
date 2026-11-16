package com.mine.minechat.feature.assistant.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.feature.assistant.R
import com.mine.minechat.feature.assistant.TavernBindingDialog
import com.mine.minechat.feature.assistant.TavernBindingOption

// 绑定气泡种类（决定弹层候选与回调走向）。
internal enum class BindingKind { PRESET, WORLD_BOOK, REGEX }

// 三类绑定选择弹层宿主：按 pickerFor 弹对应 TavernBindingDialog，options 由调用方预造。
@Composable
internal fun TavernBindingPickerDialogs(
    pickerFor: BindingKind?,
    presetOptions: List<TavernBindingOption>,
    worldBookOptions: List<TavernBindingOption>,
    regexOptions: List<TavernBindingOption>,
    boundPresetId: String?,
    boundBookIds: List<String>,
    boundRegexIds: List<String>,
    onSelectPreset: (String) -> Unit,
    onSelectWorldBook: (String) -> Unit,
    onSelectRegex: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    when (pickerFor) {
        BindingKind.PRESET -> TavernBindingDialog(
            title = stringResource(R.string.assistant_binding_preset),
            options = presetOptions,
            selectedId = boundPresetId,
            onConfirm = { id ->
                onSelectPreset(id)
                onDismiss()
            },
            onDismiss = onDismiss,
        )
        BindingKind.WORLD_BOOK -> SingleOptionPickerDialog(
            title = stringResource(R.string.assistant_binding_worldbook),
            options = worldBookOptions.map { OptionPickerItem(it.id, it.name) },
            selectedId = null,
            selectedIds = boundBookIds.toSet(),
            onSelect = onSelectWorldBook,
            onDismiss = onDismiss,
        )
        BindingKind.REGEX -> SingleOptionPickerDialog(
            title = stringResource(R.string.assistant_binding_regex),
            options = regexOptions.map { OptionPickerItem(it.id, it.name) },
            selectedId = null,
            selectedIds = boundRegexIds.toSet(),
            onSelect = onSelectRegex,
            onDismiss = onDismiss,
        )
        null -> Unit
    }
}

// 长按解绑确认：确认即按种类清绑并关闭。
@Composable
internal fun TavernBindingClearDialog(
    kind: BindingKind?,
    onClearPreset: () -> Unit,
    onClearWorldBook: () -> Unit,
    onClearRegex: () -> Unit,
    onDismiss: () -> Unit,
) {
    kind?.let { k ->
        val kindName = when (k) {
            BindingKind.PRESET -> stringResource(R.string.assistant_binding_preset)
            BindingKind.WORLD_BOOK -> stringResource(R.string.assistant_binding_worldbook)
            BindingKind.REGEX -> stringResource(R.string.assistant_binding_regex)
        }
        ConfirmDeleteDialog(
            title = stringResource(R.string.assistant_binding_clear),
            message = stringResource(R.string.assistant_binding_clear_message, kindName),
            onDismiss = onDismiss,
            onConfirm = {
                when (k) {
                    BindingKind.PRESET -> onClearPreset()
                    BindingKind.WORLD_BOOK -> onClearWorldBook()
                    BindingKind.REGEX -> onClearRegex()
                }
                onDismiss()
            },
        )
    }
}
