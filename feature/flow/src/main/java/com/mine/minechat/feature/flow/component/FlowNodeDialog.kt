package com.mine.minechat.feature.flow.component

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.FlowHistory
import com.mine.minechat.core.model.FlowNode
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.feature.flow.R

// 节点编辑弹窗：配置名称 / 预设绑定 / 历史策略 / 输入消息。
@Composable
fun FlowNodeDialog(
    initial: FlowNode?,
    presets: List<TavernPreset>,
    onDismiss: () -> Unit,
    onConfirm: (FlowNode) -> Unit,
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var presetId by remember { mutableStateOf(initial?.presetId.orEmpty()) }
    var history by remember { mutableStateOf(initial?.history ?: FlowHistory.NONE) }
    var turns by remember { mutableStateOf(initial?.recentTurns?.takeIf { it > 0 }?.toString().orEmpty()) }
    var inputCustom by remember { mutableStateOf(initial?.input ?: "") }
    var showPresetPicker by remember { mutableStateOf(false) }
    var parallelTasks by remember { mutableStateOf(initial?.parallelTasks.orEmpty()) }
    var parallelism by remember { mutableStateOf(initial?.parallelism ?: 4) }
    val untitled = stringResource(R.string.flow_preset_untitled)
    val sessionPreset = stringResource(R.string.flow_preset_session)
    val presetLabel = presetId.ifBlank { sessionPreset }
        .let { id -> presets.firstOrNull { it.id == id }?.name?.ifBlank { untitled } ?: id }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.flow_node_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
            ) {
                EditorTextField(label = stringResource(R.string.flow_field_name), value = name, onValueChange = { name = it })
                FlowParallelSettings(parallelTasks, parallelism, presets,
                    onTasks = { parallelTasks = it }, onParallelism = { parallelism = it })
                // 预设绑定行：点击弹选择器；空 = 沿用会话原预设
                Text(
                    text = stringResource(R.string.flow_field_preset),
                    style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
                )
                TextButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { showPresetPicker = true },
                ) {
                    Text(
                        text = presetLabel,
                        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                    )
                }
                Text(
                    text = stringResource(R.string.flow_history_label),
                    style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
                )
                ChipRow(
                    options = listOf(
                        FlowHistory.NONE to stringResource(R.string.flow_history_none),
                        FlowHistory.RECENT to stringResource(R.string.flow_history_recent_short),
                        FlowHistory.FULL to stringResource(R.string.flow_history_full),
                    ),
                    selected = history,
                    onSelect = { history = it },
                )
                if (history == FlowHistory.RECENT) {
                    EditorTextField(
                        label = stringResource(R.string.flow_field_recent_turns),
                        value = turns,
                        onValueChange = { turns = it.filter(Char::isDigit).take(3) },
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Number,
                    )
                }
                EditorTextField(
                    label = stringResource(R.string.flow_field_input),
                    value = inputCustom,
                    onValueChange = { inputCustom = it },
                    placeholder = stringResource(R.string.flow_field_input_hint),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = {
                    onConfirm(
                        (initial ?: FlowNode(id = "", name = "")).copy(
                            name = name.trim(),
                            presetId = presetId,
                            history = history,
                            recentTurns = turns.toIntOrNull() ?: 0,
                            input = inputCustom.ifBlank { null },
                            parallelTasks = parallelTasks,
                            parallelism = parallelism,
                        )
                    )
                },
            ) { Text(stringResource(R.string.flow_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.flow_cancel)) } },
    )
    if (showPresetPicker) {
        SingleOptionPickerDialog(
            title = stringResource(R.string.flow_field_preset),
            options = listOf(OptionPickerItem("", sessionPreset)) +
                presets.map { OptionPickerItem(it.id, it.name.ifBlank { untitled }) },
            selectedId = presetId,
            onSelect = { presetId = it; showPresetPicker = false },
            onDismiss = { showPresetPicker = false },
        )
    }
}

@Composable
internal fun <T> ChipRow(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        options.forEach { (value, label) ->
            FilterChip(selected = value == selected, onClick = { onSelect(value) }, label = { Text(label) })
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun FlowNodeDialogPreview() {
    MineChatTheme {
        FlowNodeDialog(
            initial = FlowNode(id = "n1", name = "抽取要点", presetId = "p1"),
            presets = listOf(TavernPreset(id = "p1", name = "整理预设")),
            onDismiss = {},
            onConfirm = {},
        )
    }
}
