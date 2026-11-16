package com.mine.minechat.feature.chat.composer

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.core.model.BUILTIN_PRESET_ID
import com.mine.minechat.core.model.RegexGroup
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.feature.chat.R

// 注入页的选择弹层种类（三行各一）。
internal enum class InjectPickerKind { Preset, WorldBook, Regex }

// 注入页选择弹层（预设/世界书/正则共用）：本体 = 公共件 SingleOptionPickerDialog，本文件只拼候选清单。
// 世界书/正则候选首条「不使用」不解绑（解绑靠长按气泡）；预设列表含内置默认；点行即选即关。
@Composable
internal fun InjectPickerDialogHost(
    kind: InjectPickerKind,
    config: SessionConfig?,
    presets: List<TavernPreset>,
    worldBooks: List<WorldBook>,
    regexScripts: List<RegexGroup>,
    onSelectPreset: (String) -> Unit,
    onSelectWorldBook: (String) -> Unit,
    onClearWorldBook: () -> Unit,
    onSelectRegex: (String) -> Unit,
    onClearRegex: () -> Unit,
    onDismiss: () -> Unit,
) {
    val untitled = stringResource(R.string.chat_prompt_mode_preset_untitled)
    val none = stringResource(R.string.chat_inject_none)

    val title = when (kind) {
        InjectPickerKind.Preset -> stringResource(R.string.chat_inject_preset_pick)
        InjectPickerKind.WorldBook -> stringResource(R.string.chat_inject_worldbook_pick)
        InjectPickerKind.Regex -> stringResource(R.string.chat_inject_regex_pick)
    }

    val options: List<OptionPickerItem> = when (kind) {
        InjectPickerKind.Preset -> presets.map { OptionPickerItem(it.id, it.name.ifBlank { untitled }) }
        InjectPickerKind.WorldBook -> listOf(OptionPickerItem("", none)) +
            worldBooks.map { OptionPickerItem(it.id, it.name.ifBlank { untitled }) }
        InjectPickerKind.Regex -> listOf(OptionPickerItem("", none)) +
            regexScripts.map { OptionPickerItem(it.id, it.name.ifBlank { untitled }) }
    }

    // 空绑定按默认预设选中（口径同解析链：空 → BUILTIN）
    val selectedId: String = when (kind) {
        InjectPickerKind.Preset -> config?.presetId.orEmpty().ifBlank { BUILTIN_PRESET_ID }
        InjectPickerKind.WorldBook -> config?.worldBookGroupIds?.firstOrNull().orEmpty()
        InjectPickerKind.Regex -> config?.regexGroupIds?.firstOrNull().orEmpty()
    }

    SingleOptionPickerDialog(
        title = title,
        options = options,
        selectedId = selectedId,
        selectedIds = when (kind) {
            InjectPickerKind.Preset -> null
            InjectPickerKind.WorldBook -> config?.worldBookGroupIds.orEmpty().toSet()
            InjectPickerKind.Regex -> config?.regexGroupIds.orEmpty().toSet()
        },
        onSelect = { id ->
            when (kind) {
                InjectPickerKind.Preset -> onSelectPreset(id)
                InjectPickerKind.WorldBook -> if (id.isEmpty()) onClearWorldBook() else onSelectWorldBook(id)
                InjectPickerKind.Regex -> if (id.isEmpty()) onClearRegex() else onSelectRegex(id)
            }
        },
        onDismiss = onDismiss,
    )
}