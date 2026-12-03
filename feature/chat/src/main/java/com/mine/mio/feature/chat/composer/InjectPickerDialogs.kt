package com.mine.mio.feature.chat.composer

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.OptionPickerItem
import com.mine.mio.core.designsystem.component.SingleOptionPickerDialog
import com.mine.mio.core.model.RegexGroup
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.feature.chat.R

internal enum class InjectPickerKind { Preset, Regex }

@Composable
internal fun InjectPickerDialogHost(
    kind: InjectPickerKind,
    config: SessionConfig?,
    presets: List<TavernPreset>,
    regexScripts: List<RegexGroup>,
    onSelectPreset: (String) -> Unit,
    onSelectRegex: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val untitled = stringResource(R.string.chat_prompt_mode_preset_untitled)

    val title = when (kind) {
        InjectPickerKind.Preset -> stringResource(R.string.chat_inject_preset_pick)
        InjectPickerKind.Regex -> stringResource(R.string.chat_inject_regex_pick)
    }

    val options: List<OptionPickerItem> = when (kind) {
        InjectPickerKind.Preset -> presets.map { OptionPickerItem(it.id, it.name.ifBlank { untitled }) }
        InjectPickerKind.Regex -> regexScripts.map { OptionPickerItem(it.id, it.name.ifBlank { untitled }) }
    }

    SingleOptionPickerDialog(
        title = title,
        options = options,
        selectedId = config?.presetId.takeIf { kind == InjectPickerKind.Preset },
        selectedIds = when (kind) {
            InjectPickerKind.Preset -> null
            InjectPickerKind.Regex -> config?.regexGroupIds.orEmpty().toSet()
        },
        onSelect = when (kind) {
            InjectPickerKind.Preset -> onSelectPreset
            InjectPickerKind.Regex -> onSelectRegex
        },
        onDismiss = onDismiss,
    )
}
