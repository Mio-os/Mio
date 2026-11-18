package com.mine.minechat.feature.chat.composer

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.core.model.RegexGroup
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.feature.chat.R

// 注入页的选择弹层种类（三行各一）。
internal enum class InjectPickerKind { Preset, WorldBook, Regex }

// 注入页选择弹层只列各字段的资源，长按配置行清空。
@Composable
internal fun InjectPickerDialogHost(
    kind: InjectPickerKind,
    config: SessionConfig?,
    presets: List<TavernPreset>,
    worldBooks: List<WorldBook>,
    regexScripts: List<RegexGroup>,
    onSelectPreset: (String) -> Unit,
    onSelectWorldBook: (String) -> Unit,
    onSelectRegex: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val untitled = stringResource(R.string.chat_prompt_mode_preset_untitled)

    val title = when (kind) {
        InjectPickerKind.Preset -> stringResource(R.string.chat_inject_preset_pick)
        InjectPickerKind.WorldBook -> stringResource(R.string.chat_inject_worldbook_pick)
        InjectPickerKind.Regex -> stringResource(R.string.chat_inject_regex_pick)
    }

    val options: List<OptionPickerItem> = when (kind) {
        InjectPickerKind.Preset -> presets.map { OptionPickerItem(it.id, it.name.ifBlank { untitled }) }
        InjectPickerKind.WorldBook -> worldBooks.map { OptionPickerItem(it.id, it.name.ifBlank { untitled }) }
        InjectPickerKind.Regex -> regexScripts.map { OptionPickerItem(it.id, it.name.ifBlank { untitled }) }
    }

    SingleOptionPickerDialog(
        title = title,
        options = options,
        selectedId = config?.presetId.takeIf { kind == InjectPickerKind.Preset },
        selectedIds = when (kind) {
            InjectPickerKind.Preset -> null
            InjectPickerKind.WorldBook -> config?.worldBookGroupIds.orEmpty().toSet()
            InjectPickerKind.Regex -> config?.regexGroupIds.orEmpty().toSet()
        },
        onSelect = when (kind) {
            InjectPickerKind.Preset -> onSelectPreset
            InjectPickerKind.WorldBook -> onSelectWorldBook
            InjectPickerKind.Regex -> onSelectRegex
        },
        onDismiss = onDismiss,
    )
}
