package com.mine.minechat.feature.flow.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.FlowHistory
import com.mine.minechat.core.model.FlowInfoTask
import com.mine.minechat.core.model.FlowNode
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.feature.flow.R

@Composable
fun FlowNodeDialog(initial: FlowNode?, presets: List<TavernPreset>, onDismiss: () -> Unit, onConfirm: (FlowNode) -> Unit) {
    var node by remember { mutableStateOf(initial ?: FlowNode("", "")) }
    var parallelEnabled by remember { mutableStateOf(node.parallelTasks.isNotEmpty()) }
    var editing by remember { mutableStateOf<FlowInfoTask?>(null) }
    val scroll = rememberScrollState()
    val task = editing
    if (task != null) {
        FlowInfoTaskDialog(task, presets, node.parallelTasks, onDismiss = { editing = null }, onSave = { updated ->
            node = node.copy(parallelTasks = node.parallelTasks.map { if (it.id == updated.id) updated else it })
            editing = null
        }, onDelete = if (node.parallelTasks.size > 2) ({
            node = node.copy(parallelTasks = node.parallelTasks.filterNot { it.id == task.id })
            editing = null
        }) else null)
        return
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.flow_node_dialog_title)) }, text = {
        Column(Modifier.imePadding().verticalScroll(scroll).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
            EditorTextField(label = stringResource(R.string.flow_field_name), value = node.name,
                onValueChange = { node = node.copy(name = it) })
            HorizontalDivider()
            FlowParallelSettings(parallelEnabled, node.parallelTasks, presets, onEnabled = { parallelEnabled = it },
                onTasks = { node = node.copy(parallelTasks = it) }, onEdit = { editing = it })
            HorizontalDivider()
            Text(stringResource(R.string.flow_main_settings), style = MaterialTheme.typography.titleSmall)
            FlowNodeMainSettings(node, presets) { node = it }
        }
    }, confirmButton = {
        TextButton(enabled = node.name.isNotBlank(), onClick = {
            onConfirm(node.copy(name = node.name.trim(), parallelTasks = if (parallelEnabled) node.parallelTasks else emptyList()))
        }) { Text(stringResource(R.string.flow_save)) }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.flow_cancel)) } })
}

@Composable
private fun FlowNodeMainSettings(node: FlowNode, presets: List<TavernPreset>, onChange: (FlowNode) -> Unit) {
    FlowPresetField(node.presetId, presets) { onChange(node.copy(presetId = it)) }
    Text(stringResource(R.string.flow_history_label), style = MaterialTheme.typography.labelLarge)
    ChipRow(listOf(FlowHistory.NONE to stringResource(R.string.flow_history_none),
        FlowHistory.RECENT to stringResource(R.string.flow_history_recent_short),
        FlowHistory.FULL to stringResource(R.string.flow_history_full)), node.history) { onChange(node.copy(history = it)) }
    AnimatedVisibility(node.history == FlowHistory.RECENT) {
        EditorTextField(label = stringResource(R.string.flow_field_recent_turns),
            value = node.recentTurns.takeIf { it > 0 }?.toString().orEmpty(),
            onValueChange = { onChange(node.copy(recentTurns = it.filter(Char::isDigit).take(3).toIntOrNull() ?: 0)) },
            keyboardType = androidx.compose.ui.text.input.KeyboardType.Number)
    }
    EditorTextField(label = stringResource(R.string.flow_field_input), value = node.input.orEmpty(),
        onValueChange = { onChange(node.copy(input = it.ifBlank { null })) }, minLines = 3,
        placeholder = stringResource(R.string.flow_field_input_hint))
}

@Composable
internal fun <T> ChipRow(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        options.forEach { (value, label) ->
            FilterChip(selected = value == selected, onClick = { onSelect(value) }, label = { Text(label) })
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun FlowNodeDialogPreview() {
    MineChatTheme { FlowNodeDialog(FlowNode("n1", "抽取要点"), emptyList(), {}, {}) }
}
