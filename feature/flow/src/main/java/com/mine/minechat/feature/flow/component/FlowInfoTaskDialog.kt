package com.mine.minechat.feature.flow.component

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
import com.mine.minechat.core.model.FlowInfoTask
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.feature.flow.R

@Composable
internal fun FlowInfoTaskDialog(
    initial: FlowInfoTask, presets: List<TavernPreset>, siblings: List<FlowInfoTask>,
    onDismiss: () -> Unit, onSave: (FlowInfoTask) -> Unit, onDelete: (() -> Unit)?,
) {
    var task by remember(initial.id) { mutableStateOf(initial) }
    val validName = task.name.isNotBlank() && task.name.none { it in ".{}" } &&
        siblings.none { it.id != task.id && it.name == task.name.trim() }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.flow_info_edit)) }, text = {
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
            Text(stringResource(R.string.flow_info_edit_hint), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            EditorTextField(value = task.name, onValueChange = { task = task.copy(name = it) },
                label = stringResource(R.string.flow_field_name), isError = !validName,
                supportingText = if (!validName) stringResource(R.string.flow_info_name_hint) else null)
            EditorTextField(value = task.instruction, onValueChange = { task = task.copy(instruction = it) },
                label = stringResource(R.string.flow_info_instruction), minLines = 4)
            FlowPresetField(task.presetId, presets) { task = task.copy(presetId = it) }
            HorizontalDivider()
            FlowToggleRow(stringResource(R.string.flow_info_tools), stringResource(R.string.flow_info_tools_hint),
                task.toolsEnabled) { task = task.copy(toolsEnabled = it) }
            if (onDelete != null) TextButton(onClick = onDelete,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                Text(stringResource(R.string.flow_info_remove))
            } else Text(stringResource(R.string.flow_info_minimum), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }, confirmButton = {
        TextButton(enabled = validName && task.instruction.isNotBlank(),
            onClick = { onSave(task.copy(name = task.name.trim())) }) { Text(stringResource(R.string.flow_save)) }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.flow_cancel)) } })
}

@Preview
@Composable
private fun FlowInfoTaskDialogPreview() {
    MineChatTheme { FlowInfoTaskDialog(FlowInfoTask("a", "资料"), emptyList(), emptyList(), {}, {}, null) }
}
