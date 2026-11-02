package com.mine.minechat.feature.flow.component

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.MaterialTheme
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
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.feature.flow.R

/**
 * 节点编辑弹窗（新建传 [initial] = null）。表单式（#65 M0）：
 * 名称 / 类型双档 / LLM：提示词 + 历史策略 + 最近轮数 + 模型覆盖 + 路由标签；
 * TOOL：**工具从目录挑选（D12 裁决，对齐 ADK `asNode`——绑定真实工具，不手打名字）**。
 */
@Composable
fun FlowNodeDialog(
    initial: FlowNode?,
    tools: List<ToolDefinition> = emptyList(),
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
    var showToolPicker by remember { mutableStateOf(false) }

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
                    // TOOL：从目录挑（D12 裁决——工具是作者点名的确定性步骤，不受会话勾组门控）
                    val toolMissing = toolName.isNotBlank() && tools.none { it.name == toolName }
                    PickerRow(
                        label = stringResource(R.string.flow_field_tool_name),
                        value = toolName.ifBlank { stringResource(R.string.flow_tool_pick_hint) },
                        missing = toolMissing,
                        onClick = { showToolPicker = true },
                    )
                    if (toolMissing) {
                        Text(
                            text = stringResource(R.string.flow_tool_unavailable),
                            style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                            color = androidx.compose.material3.MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && (type == FlowNodeType.LLM || toolName.isNotBlank()),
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

    if (showToolPicker) {
        ToolPickerDialog(
            tools = tools,
            onSelect = { toolName = it; showToolPicker = false },
            onDismiss = { showToolPicker = false },
        )
    }
}

/** 工具选择弹窗（D12：目录全集——本地 + 已发现的 MCP），名字行 + 描述副行，选中即回填。 */
@Composable
private fun ToolPickerDialog(
    tools: List<ToolDefinition>,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.flow_tool_pick_title)) },
        text = {
            if (tools.isEmpty()) {
                Text(
                    stringResource(R.string.flow_tool_empty),
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                )
            } else {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    tools.forEach { tool ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(tool.name) }
                                .padding(vertical = Dimens.spacingM),
                        ) {
                            Text(text = tool.name, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
                            if (tool.description.isNotBlank()) {
                                Text(
                                    text = tool.description,
                                    style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                                    color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                )
                            }
                        }
                        androidx.compose.material3.HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.flow_cancel)) } },
    )
}

/** 选值行：标签在左 + 当前值在右（缺失标红），整行点击开选择器。 */
@Composable
private fun PickerRow(label: String, value: String, missing: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = Dimens.spacingM),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = if (missing) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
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
