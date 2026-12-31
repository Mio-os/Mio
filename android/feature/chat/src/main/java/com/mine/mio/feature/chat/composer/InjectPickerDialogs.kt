package com.mine.mio.feature.chat.composer

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.OptionPickerItem
import com.mine.mio.core.designsystem.component.SingleOptionPickerDialog
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.BUILTIN_PRESET_ID
import com.mine.mio.core.model.RegexGroup
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.feature.chat.R

internal enum class InjectPickerKind { Assistant, Preset, Regex }

@Composable
internal fun InjectPickerDialogHost(
    kind: InjectPickerKind,
    config: SessionConfig?,
    assistants: List<Assistant>,
    selectedAssistantId: String,
    presets: List<TavernPreset>,
    regexScripts: List<RegexGroup>,
    onSelectAssistant: (String) -> Unit,
    onSelectPreset: (String) -> Unit,
    onSelectRegex: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val untitled = stringResource(R.string.chat_prompt_mode_preset_untitled)

    val title = when (kind) {
        InjectPickerKind.Assistant -> stringResource(R.string.chat_inject_assistant_pick)
        InjectPickerKind.Preset -> stringResource(R.string.chat_inject_preset_pick)
        InjectPickerKind.Regex -> stringResource(R.string.chat_inject_regex_pick)
    }

    val options: List<OptionPickerItem> = when (kind) {
        InjectPickerKind.Assistant -> assistants.map { OptionPickerItem(it.id, it.name.ifBlank { untitled }) }
        InjectPickerKind.Preset -> presets.map { OptionPickerItem(it.id, it.name.ifBlank { untitled }) }
        InjectPickerKind.Regex -> regexScripts.map { OptionPickerItem(it.id, it.name.ifBlank { untitled }) }
    }

    SingleOptionPickerDialog(
        title = title,
        options = options,
        selectedId = when (kind) {
            InjectPickerKind.Assistant -> selectedAssistantId
            InjectPickerKind.Preset -> config?.presetId?.ifBlank { BUILTIN_PRESET_ID } ?: BUILTIN_PRESET_ID
            InjectPickerKind.Regex -> null
        },
        selectedIds = when (kind) {
            InjectPickerKind.Assistant, InjectPickerKind.Preset -> null
            InjectPickerKind.Regex -> config?.regexGroupIds.orEmpty().toSet()
        },
        onSelect = when (kind) {
            InjectPickerKind.Assistant -> onSelectAssistant
            InjectPickerKind.Preset -> onSelectPreset
            InjectPickerKind.Regex -> onSelectRegex
        },
        onDismiss = onDismiss,
    )
}
