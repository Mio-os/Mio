package com.mine.minechat.feature.automation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.AppPopover
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.ModelCapsule
import com.mine.minechat.core.designsystem.component.ModelSelectMenu
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SegmentedChoiceRow
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.core.designsystem.component.WideCapsule
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.AutomationPosition
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.ExecutionKind
import com.mine.minechat.core.model.ModelInfo

@Composable
internal fun ExecutionSection(
    task: AutomationTask,
    executionSelected: Boolean,
    onPick: (ExecutionKind) -> Unit,
    onPosition: (AutomationPosition) -> Unit,
    onReturn: (Boolean) -> Unit,
) {
    var choosing by remember { mutableStateOf(false) }
    CardGroup(title = { Text(stringResource(R.string.automation_execution_label)) }) {
        item(onClick = { choosing = true }, headlineContent = {
            Text(if (executionSelected) executionLabel(task.execution) else stringResource(R.string.automation_none_selected))
        })
        if (executionSelected && task.execution != ExecutionKind.DELIVER && task.triggers.any { it is AutomationTrigger.Rounds }) {
            item(headlineContent = {
                SegmentedChoiceRow(
                    options = AutomationPosition.entries,
                    selected = task.position,
                    onSelect = onPosition,
                    label = {
                        stringResource(if (it == AutomationPosition.BEFORE_REPLY) R.string.automation_before_run
                            else R.string.automation_after_run)
                    },
                )
            })
        }
        if (executionSelected && task.execution != ExecutionKind.DELIVER) {
            item(headlineContent = {
                SegmentedChoiceRow(
                    options = listOf(true, false),
                    selected = task.returnResult,
                    onSelect = onReturn,
                    label = { stringResource(if (it) R.string.automation_return else R.string.automation_no_return) },
                )
            })
        }
    }
    if (choosing) SingleOptionPickerDialog(
        title = stringResource(R.string.automation_execution_label),
        options = listOf(ExecutionKind.CHILD, ExecutionKind.DELIVER, ExecutionKind.INJECT)
            .map { OptionPickerItem(it.name, executionLabel(it)) },
        selectedId = task.execution.name.takeIf { executionSelected },
        onSelect = { onPick(ExecutionKind.valueOf(it)) },
        onDismiss = { choosing = false },
    )
}

// 模型、资源绑定与工具组共用一个配置分区。
// 模型行行内锚定平铺菜单（长按当前项 = 解绑写空串）。
@Composable
internal fun ConfigSection(
    task: AutomationTask,
    models: List<ModelInfo>,
    modelName: String?,
    presetName: String?,
    onModelChange: (String) -> Unit,
    onOpenTools: () -> Unit,
    onOpenBindings: () -> Unit,
) {
    val none = stringResource(R.string.automation_none_selected)
    var showModelPicker by remember { mutableStateOf(false) }
    val toolsValue = if (task.toolGroups.isEmpty()) {
        stringResource(R.string.automation_tools_none)
    } else {
        stringResource(R.string.automation_tool_count, task.toolGroups.size)
    }
    CardGroup(title = { Text(stringResource(R.string.automation_config_section)) }) {
        item(
            onClick = { showModelPicker = !showModelPicker },
            headlineContent = {
                TaskModelPicker(task.modelId, models, showModelPicker, onModelChange) { showModelPicker = false }
            },
            supportingContent = {
                ConfigValue(R.string.automation_model_desc) { ModelCapsule(modelName = modelName, noneText = none) }
            },
        )
        item(
            onClick = onOpenBindings,
            headlineContent = { Text(stringResource(R.string.automation_bindings)) },
            supportingContent = {
                ConfigValue(R.string.automation_preset_label) { WideCapsule(text = presetName, noneText = none) }
            },
        )
        item(
            onClick = onOpenTools,
            headlineContent = { Text(stringResource(R.string.automation_tools_label)) },
            supportingContent = {
                ConfigValue(R.string.automation_tools_desc) { WideCapsule(text = toolsValue, noneText = none) }
            },
        )
    }
}

@Composable
private fun ConfigValue(description: Int, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        Text(
            text = stringResource(description),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.textColors.secondary,
        )
        content()
    }
}

@Composable
private fun TaskModelPicker(
    modelId: String,
    models: List<ModelInfo>,
    expanded: Boolean,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AppPopover(expanded = expanded, onDismiss = onDismiss) {
        Text(stringResource(R.string.automation_model_label))
        ModelSelectMenu(
            models = models,
            currentModelId = modelId,
            onSelect = { onSelect(it); onDismiss() },
            onDismissRequest = onDismiss,
            expanded = expanded,
            onDeselect = { onSelect(""); onDismiss() },
        )
    }
}

@Composable
internal fun SessionAnchorSection(sessionTitle: String? = null) {
    CardGroup(title = { Text(stringResource(R.string.automation_scope_label)) }) {
        item(headlineContent = { Text(sessionTitle ?: stringResource(R.string.automation_scope_session)) })
    }
}
