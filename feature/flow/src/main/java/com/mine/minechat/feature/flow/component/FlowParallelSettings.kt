package com.mine.minechat.feature.flow.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
    enabled: Boolean, tasks: List<FlowInfoTask>, presets: List<TavernPreset>,
    onEnabled: (Boolean) -> Unit, onTasks: (List<FlowInfoTask>) -> Unit,
    onEdit: (FlowInfoTask) -> Unit,
) {
    val defaultNames = listOf(stringResource(R.string.flow_info_sources), stringResource(R.string.flow_info_task))
    val instruction = stringResource(R.string.flow_info_default_instruction)
    val taskLabel = stringResource(R.string.flow_info_task_name)
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        FlowToggleRow(stringResource(R.string.flow_info_enable), stringResource(R.string.flow_info_intro), enabled) {
            if (it && tasks.isEmpty()) onTasks(defaultNames.map { name ->
                FlowInfoTask(UUID.randomUUID().toString(), name, instruction = "$instruction：$name")
            })
            onEnabled(it)
        }
        AnimatedVisibility(enabled) {
            Column(Modifier.animateContentSize(), verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                Text(stringResource(R.string.flow_info_count, tasks.size), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary)
                tasks.forEachIndexed { index, task ->
                    FlowInfoTaskCard(task, index, presets, onClick = { onEdit(task) })
                }
                OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = tasks.size < 8, onClick = {
                    val number = generateSequence(1) { it + 1 }.first { n -> tasks.none { it.name == "$taskLabel $n" } }
                    val name = "$taskLabel $number"
                    onTasks(tasks + FlowInfoTask(UUID.randomUUID().toString(), name, instruction = "$instruction：$name"))
                }) { Text(stringResource(if (tasks.size < 8) R.string.flow_info_add else R.string.flow_info_limit)) }
                Text(stringResource(R.string.flow_info_help), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun FlowInfoTaskCard(task: FlowInfoTask, index: Int, presets: List<TavernPreset>, onClick: () -> Unit) {
    val preset = presets.firstOrNull { it.id == task.presetId }?.name ?: stringResource(R.string.flow_preset_session)
    EntityCard(title = task.name, subtitle = "$preset · ${task.instruction.replace('\n', ' ')}",
        badge = stringResource(if (task.toolsEnabled) R.string.flow_info_with_tools else R.string.flow_info_text_only),
        leading = { Text((index + 1).toString(), style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary) }, onClick = onClick)
}

@Composable
internal fun FlowToggleRow(title: String, description: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChecked)
    }
}

@Preview
@Composable
private fun FlowParallelSettingsPreview() {
    MineChatTheme { FlowParallelSettings(true, listOf(FlowInfoTask("1", "资料提取"),
        FlowInfoTask("2", "任务逻辑")), emptyList(), {}, {}, {}) }
}
