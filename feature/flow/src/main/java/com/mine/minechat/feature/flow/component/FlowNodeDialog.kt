package com.mine.minechat.feature.flow.component

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.FlowHistoryStrategy
import com.mine.minechat.core.model.FlowNode
import com.mine.minechat.core.model.FlowNodeType
import com.mine.minechat.feature.flow.R

/**
 * 节点编辑弹窗（新建传 [initial] = null）。表单式（#65 M0）：
 * 名称 / 类型双档 / LLM：提示词 + 历史策略 + 最近轮数 + 模型覆盖 + 路由标签；TOOL：工具名。
 */
@Composable
fun FlowNodeDialog(
    initial: FlowNode?,
    onDismiss: () -> Unit,
    onConfirm: (FlowNode) -> Unit,
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var type by remember { mutableStateOf(initial?.type ?: FlowNodeType.LLM) }
    var prompt by remember { mutableStateOf(initial?.promptTemplate.orEmpty()) }
    var history by remember { mutableStateOf(initial?.historyStrategy ?: FlowHistoryStrategy.NONE) }
    var turns by remember { mutableStateOf(initial?.recentTurns?.takeIf { it > 0 }?.toString().orEmpty()) }
    var modelOverride by remember { mutableStateOf(initial?.modelOverride.orEmpty()) }
    var toolName by remember { mutableStateOf(initial?.toolName.orEmpty()) }
    var routes by remember { mutableStateOf(initial?.routes?.joinToString(",").orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.flow_node_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
            ) {
                EditorTextField(label = stringResource(R.string.flow_field_name), value = name, onValueChange = { name = it })
                ChipRow(
                    options = FlowNodeType.entries.map { it to typeLabel(it) },
                    selected = type,
                    onSelect = { type = it },
                )
                if (type == FlowNodeType.LLM) {
                    EditorTextField(
                        label = stringResource(R.string.flow_field_prompt),
                        value = prompt,
                        onValueChange = { prompt = it },
                        minLines = 4,
                    )
                    ChipRow(
                        options = FlowHistoryStrategy.entries.map { it to historyLabel(it) },
                        selected = history,
                        onSelect = { history = it },
                    )
                    if (history == FlowHistoryStrategy.RECENT) {
                        EditorTextField(
                            label = stringResource(R.string.flow_field_recent_turns),
                            value = turns,
                            onValueChange = { turns = it.filter(Char::isDigit).take(3) },
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.Number,
                        )
                    }
                    EditorTextField(
                        label = stringResource(R.string.flow_field_model_override),
                        value = modelOverride,
                        onValueChange = { modelOverride = it },
                    )
                    EditorTextField(
                        label = stringResource(R.string.flow_field_routes),
                        value = routes,
                        onValueChange = { routes = it },
                    )
                } else {
                    EditorTextField(
                        label = stringResource(R.string.flow_field_tool_name),
                        value = toolName,
                        onValueChange = { toolName = it },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = {
                    onConfirm(
                        (initial ?: FlowNode(id = "", name = "")).copy(
                            name = name.trim(),
                            type = type,
                            promptTemplate = prompt,
                            historyStrategy = history,
                            recentTurns = turns.toIntOrNull() ?: 0,
                            modelOverride = modelOverride.trim(),
                            toolName = toolName.trim(),
                            routes = routes.split(',', '，').map(String::trim).filter(String::isNotEmpty),
                        )
                    )
                },
            ) { Text(stringResource(R.string.flow_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.flow_cancel)) } },
    )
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

@Composable
private fun typeLabel(type: FlowNodeType): String =
    if (type == FlowNodeType.LLM) stringResource(R.string.flow_node_llm) else stringResource(R.string.flow_node_tool)

@Composable
internal fun historyLabel(strategy: FlowHistoryStrategy): String = when (strategy) {
    FlowHistoryStrategy.NONE -> stringResource(R.string.flow_history_none)
    FlowHistoryStrategy.RECENT -> stringResource(R.string.flow_history_recent_short)
    FlowHistoryStrategy.FULL -> stringResource(R.string.flow_history_full)
}

@Preview(showBackground = true)
@Composable
private fun FlowNodeDialogPreview() {
    MineChatTheme {
        FlowNodeDialog(initial = FlowNode(id = "n1", name = "抽取要点"), onDismiss = {}, onConfirm = {})
    }
}
