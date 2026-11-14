package com.mine.minechat.feature.flow.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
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
    var picker by remember { mutableStateOf(false) }
    val valid = task.name.isNotBlank() && task.name.none { it in ".{}" } && task.instruction.isNotBlank() &&
        siblings.none { it.id != task.id && it.name == task.name.trim() }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.flow_info_edit)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
            EditorTextField(value = task.name, onValueChange = { task = task.copy(name = it) }, label = stringResource(R.string.flow_field_name))
            EditorTextField(value = task.instruction, onValueChange = { task = task.copy(instruction = it) },
                label = stringResource(R.string.flow_info_instruction), minLines = 3)
            TextButton(onClick = { picker = true }) {
                Text(presets.firstOrNull { it.id == task.presetId }?.name ?: stringResource(R.string.flow_preset_session))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                Text(stringResource(R.string.flow_info_tools))
                Switch(task.toolsEnabled, { task = task.copy(toolsEnabled = it) })
            }
            Text(stringResource(R.string.flow_info_tools_hint))
            if (onDelete != null) TextButton(onClick = onDelete) { Text(stringResource(R.string.flow_info_remove)) }
        }
    }, confirmButton = {
        TextButton(enabled = valid, onClick = { onSave(task.copy(name = task.name.trim())) }) { Text(stringResource(R.string.flow_save)) }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.flow_cancel)) } })
    if (picker) SingleOptionPickerDialog(
        title = stringResource(R.string.flow_field_preset),
        options = listOf(OptionPickerItem("", stringResource(R.string.flow_preset_session))) + presets.map { OptionPickerItem(it.id, it.name) },
        selectedId = task.presetId, onSelect = { task = task.copy(presetId = it); picker = false }, onDismiss = { picker = false },
    )
}

@Preview
@Composable
private fun FlowInfoTaskDialogPreview() {
    MineChatTheme { FlowInfoTaskDialog(FlowInfoTask("a", "资料"), emptyList(), emptyList(), {}, {}, null) }
}
