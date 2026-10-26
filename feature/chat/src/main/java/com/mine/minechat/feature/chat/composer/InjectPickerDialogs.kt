package com.mine.minechat.feature.chat.composer

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.core.model.BUILTIN_PRESET_ID
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.feature.chat.R

/** 注入页的选择弹层种类（四行各一）。 */
internal enum class InjectPickerKind { Mode, Preset, WorldBook, Regex }

/**
 * 注入页选择弹层（预设 / 世界书 / 正则 / 注入方式共用）——**本体 = 公共件 [SingleOptionPickerDialog]**
 * （2026-10-26 上提 `core:designsystem`，全局配置页共用同一颗）；本文件只把会话级候选清单拼成选项：
 *
 * - 世界书 / 正则：候选首条「不使用」（空 id）也**根本不解绑**——真正的解绑手势是长按气泡；
 * - 预设列表本身含「默认预设」（BUILTIN 种子行，不可删）⇒ 不再另造「内置默认」项，空绑定按默认预设选中；
 * - 点行即选即关（弹层内无暂选态）。
 */
@Composable
internal fun InjectPickerDialogHost(
    kind: InjectPickerKind,
    config: SessionConfig?,
    presets: List<TavernPreset>,
    worldBooks: List<WorldBook>,
    regexScripts: List<RegexScript>,
    onSelectMode: (PromptMode) -> Unit,
    onSelectPreset: (String) -> Unit,
    onSelectWorldBook: (String) -> Unit,
    onClearWorldBook: () -> Unit,
    onSelectRegex: (String) -> Unit,
    onClearRegex: () -> Unit,
    onDismiss: () -> Unit,
) {
    val mode = config?.promptMode ?: PromptMode.DEFAULT
    val untitled = stringResource(R.string.chat_prompt_mode_preset_untitled)
    val none = stringResource(R.string.chat_inject_none)

    val title = when (kind) {
        InjectPickerKind.Mode -> stringResource(R.string.chat_inject_mode_pick)
        InjectPickerKind.Preset -> stringResource(R.string.chat_inject_preset_pick)
        InjectPickerKind.WorldBook -> stringResource(R.string.chat_inject_worldbook_pick)
        InjectPickerKind.Regex -> stringResource(R.string.chat_inject_regex_pick)
    }

    val options: List<OptionPickerItem> = when (kind) {
        InjectPickerKind.Mode -> listOf(
            OptionPickerItem(PromptMode.SIMPLE.name, stringResource(R.string.chat_prompt_mode_simple)),
            OptionPickerItem(PromptMode.PRESET.name, stringResource(R.string.chat_prompt_mode_preset)),
        )
        InjectPickerKind.Preset -> presets.map { OptionPickerItem(it.id, it.name.ifBlank { untitled }) }
        InjectPickerKind.WorldBook -> listOf(OptionPickerItem("", none)) +
            worldBooks.map { OptionPickerItem(it.id, it.name.ifBlank { untitled }) }
        InjectPickerKind.Regex -> listOf(OptionPickerItem("", none)) +
            regexScripts.map { OptionPickerItem(it.id, it.name.ifBlank { untitled }) }
    }

    val selectedId: String = when (kind) {
        InjectPickerKind.Mode -> mode.name
        // 空绑定按默认预设选中（口径同解析链：空 → BUILTIN）
        InjectPickerKind.Preset -> config?.presetId.orEmpty().ifBlank { BUILTIN_PRESET_ID }
        InjectPickerKind.WorldBook -> config?.referencedWorldBookIds?.firstOrNull().orEmpty()
        InjectPickerKind.Regex -> config?.referencedRegexScriptIds?.firstOrNull().orEmpty()
    }

    SingleOptionPickerDialog(
        title = title,
        options = options,
        selectedId = selectedId,
        onSelect = { id ->
            when (kind) {
                InjectPickerKind.Mode -> onSelectMode(PromptMode.ofColumn(id))
                InjectPickerKind.Preset -> onSelectPreset(id)
                InjectPickerKind.WorldBook -> if (id.isEmpty()) onClearWorldBook() else onSelectWorldBook(id)
                InjectPickerKind.Regex -> if (id.isEmpty()) onClearRegex() else onSelectRegex(id)
            }
        },
        onDismiss = onDismiss,
    )
}
