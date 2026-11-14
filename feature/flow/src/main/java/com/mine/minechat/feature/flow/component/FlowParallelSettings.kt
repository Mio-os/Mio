package com.mine.minechat.feature.flow.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.FlowInfoTask
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.feature.flow.R
import java.util.UUID

@Composable
internal fun FlowParallelSettings(
    tasks: List<FlowInfoTask>, parallelism: Int, presets: List<TavernPreset>,
    onTasks: (List<FlowInfoTask>) -> Unit, onParallelism: (Int) -> Unit,
) {
    var editing by remember { mutableStateOf<FlowInfoTask?>(null) }
    val defaultNames = listOf(stringResource(R.string.flow_info_sources), stringResource(R.string.flow_info_role),
        stringResource(R.string.flow_info_task), stringResource(R.string.flow_info_constraints))
    val defaultInstruction = stringResource(R.string.flow_info_default_instruction)
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
            Text(stringResource(R.string.flow_info_enable))
            Switch(checked = tasks.isNotEmpty(), onCheckedChange = { enabled ->
                onTasks(if (enabled) defaultNames.map {
                    FlowInfoTask(UUID.randomUUID().toString(), it, instruction = "$defaultInstruction：$it")
                } else emptyList())
            })
        }
        if (tasks.isNotEmpty()) {
            Text(stringResource(R.string.flow_info_help))
            ChipRow((1..8).map { it to it.toString() }, parallelism, onParallelism)
            tasks.forEach { task ->
                EntityCard(title = task.name, subtitle = task.instruction, onClick = { editing = task })
            }
            TextButton(enabled = tasks.size < 8, onClick = {
                editing = FlowInfoTask(UUID.randomUUID().toString(), "", instruction = "")
            }) { Text(stringResource(R.string.flow_info_add)) }
        }
    }
    editing?.let { task ->
        FlowInfoTaskDialog(task, presets, tasks, onDismiss = { editing = null }, onSave = { updated ->
            onTasks(if (tasks.any { it.id == updated.id }) tasks.map { if (it.id == updated.id) updated else it } else tasks + updated)
            editing = null
        }, onDelete = if (tasks.size > 2 && tasks.any { it.id == task.id }) {
            { onTasks(tasks.filterNot { it.id == task.id }); editing = null }
        } else null)
    }
}

@Preview
@Composable
private fun FlowParallelSettingsPreview() {
    MineChatTheme { FlowParallelSettings(emptyList(), 4, emptyList(), {}, {}) }
}
