package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.EntityOptionRow
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.feature.chat.R

// 选择弹层私有尺寸（集中声明，ui-rules §3.7）
private val InjectPickerMaxHeight = 420.dp

/** 注入页的选择弹层种类（四行各一）。 */
internal enum class InjectPickerKind { Mode, Preset, WorldBook, Regex }

/**
 * 注入页选择弹层（预设 / 世界书 / 正则 / 注入方式共用）：限高内滚，点行即选并关。
 * 从 `InjectDetailPage` 拆出守单 .kt 300 行硬门。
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
    val presetId = config?.presetId.orEmpty()
    val bookId = config?.referencedWorldBookIds?.firstOrNull()
    val regexId = config?.referencedRegexScriptIds?.firstOrNull()

    val title = when (kind) {
        InjectPickerKind.Mode -> stringResource(R.string.chat_inject_mode_pick)
        InjectPickerKind.Preset -> stringResource(R.string.chat_inject_preset_pick)
        InjectPickerKind.WorldBook -> stringResource(R.string.chat_inject_worldbook_pick)
        InjectPickerKind.Regex -> stringResource(R.string.chat_inject_regex_pick)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = InjectPickerMaxHeight)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
            ) {
                when (kind) {
                    InjectPickerKind.Mode -> {
                        EntityOptionRow(
                            name = stringResource(R.string.chat_prompt_mode_simple),
                            selected = mode == PromptMode.SIMPLE,
                            onClick = {
                                onSelectMode(PromptMode.SIMPLE)
                                onDismiss()
                            },
                        )
                        EntityOptionRow(
                            name = stringResource(R.string.chat_prompt_mode_preset),
                            selected = mode == PromptMode.PRESET,
                            onClick = {
                                onSelectMode(PromptMode.PRESET)
                                onDismiss()
                            },
                        )
                    }

                    InjectPickerKind.Preset -> {
                        // 「内置默认」= 清空绑定（空串读时回落 builtin）
                        EntityOptionRow(
                            name = stringResource(R.string.chat_prompt_mode_preset_builtin),
                            selected = presetId.isBlank(),
                            onClick = {
                                onSelectPreset("")
                                onDismiss()
                            },
                        )
                        presets.forEach { preset ->
                            EntityOptionRow(
                                name = preset.name.ifBlank { untitled },
                                selected = presetId == preset.id,
                                onClick = {
                                    onSelectPreset(preset.id)
                                    onDismiss()
                                },
                            )
                        }
                    }

                    InjectPickerKind.WorldBook -> {
                        EntityOptionRow(
                            name = stringResource(R.string.chat_inject_none),
                            selected = bookId == null,
                            onClick = {
                                onClearWorldBook()
                                onDismiss()
                            },
                        )
                        worldBooks.forEach { book ->
                            EntityOptionRow(
                                name = book.name.ifBlank { untitled },
                                selected = bookId == book.id,
                                onClick = {
                                    onSelectWorldBook(book.id)
                                    onDismiss()
                                },
                            )
                        }
                    }

                    InjectPickerKind.Regex -> {
                        EntityOptionRow(
                            name = stringResource(R.string.chat_inject_none),
                            selected = regexId == null,
                            onClick = {
                                onClearRegex()
                                onDismiss()
                            },
                        )
                        regexScripts.forEach { script ->
                            EntityOptionRow(
                                name = script.name.ifBlank { untitled },
                                selected = regexId == script.id,
                                onClick = {
                                    onSelectRegex(script.id)
                                    onDismiss()
                                },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.chat_config_dialog_cancel))
            }
        },
    )
}
