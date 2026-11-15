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
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.AutomationPosition
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.ExecutionKind
import com.mine.minechat.core.model.ModelInfo

@Composable
internal fun ExecutionSection(
    task: AutomationTask,
    onPick: (ExecutionKind) -> Unit,
    onPosition: (AutomationPosition) -> Unit,
    onReturn: (Boolean) -> Unit,
) {
    var choosing by remember { mutableStateOf(false) }
    CardGroup(title = { Text(stringResource(R.string.automation_execution_label)) }) {
        item(onClick = { choosing = true }, headlineContent = { Text(executionLabel(task.execution)) })
        if (task.execution != ExecutionKind.DELIVER && task.triggers.any { it is AutomationTrigger.Rounds }) {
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
        if (task.execution != ExecutionKind.DELIVER) {
            item(headlineContent = {
                SegmentedChoiceRow(
                    options = listOf(true, false),
                    selected = task.returnResult,
                    onSelect = onReturn,
                    label = { stringResource(if (it) R.string.automation_return else R.string.automation_silent) },
                )
            })
        }
    }
    if (choosing) SingleOptionPickerDialog(
        title = stringResource(R.string.automation_execution_label),
        options = ExecutionKind.entries.map { OptionPickerItem(it.name, executionLabel(it)) },
        selectedId = task.execution.name,
        onSelect = { onPick(ExecutionKind.valueOf(it)) },
        onDismiss = { choosing = false },
    )
}

// 范围：指定助手 / 全部，就地分段切换；指定助手多一行目标（点开弹层选）
@Composable
internal fun ScopeSection(
    task: AutomationTask,
    assistants: List<Assistant>,
    onType: (String) -> Unit,
    onOpenTarget: () -> Unit,
) {
    if (task.anchorType == "SESSION") {
        SessionAnchorSection()
        return
    }
    CardGroup(title = { Text(stringResource(R.string.automation_scope_label)) }) {
        item(
            headlineContent = {
                SegmentedChoiceRow(
                    options = listOf("ASSISTANT", "GLOBAL"),
                    selected = task.anchorType,
                    onSelect = onType,
                    label = { scopeLabel(it) },
                )
            },
        )
        if (task.anchorType == "ASSISTANT") {
            item(
                onClick = onOpenTarget,
                headlineContent = { Text(stringResource(R.string.automation_anchor_assistant_label)) },
                supportingContent = {
                    Text(
                        assistants.firstOrNull { it.id == task.anchorId }?.name
                            ?: stringResource(R.string.automation_anchor_unpicked),
                    )
                },
            )
        }
    }
}

// 配置：模型 / 预设 / 工具三行（三件套聚一个分区；工具行值 = 已启用数，点行进工具页）。
// 模型行行内锚定平铺菜单（长按当前项 = 解绑写空串）。
@Composable
internal fun ConfigSection(
    task: AutomationTask,
    models: List<ModelInfo>,
    modelName: String?,
    presetName: String?,
    onModelChange: (String) -> Unit,
    onOpenPreset: () -> Unit,
    onOpenTools: () -> Unit,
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
                // 开合/拦截层/返回键归 AppPopover：开着时二次点本行 = 收（不穿透到行）
                AppPopover(expanded = showModelPicker, onDismiss = { showModelPicker = false }) {
                    Text(stringResource(R.string.automation_model_label))
                    ModelSelectMenu(
                        models = models,
                        currentModelId = task.modelId,
                        onSelect = {
                            onModelChange(it)
                            showModelPicker = false
                        },
                        onDismissRequest = { showModelPicker = false },
                        expanded = showModelPicker,
                        onDeselect = {
                            onModelChange("")
                            showModelPicker = false
                        },
                    )
                }
            },
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                    Text(
                        text = stringResource(R.string.automation_model_desc),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.textColors.secondary,
                    )
                    ModelCapsule(modelName = modelName, noneText = none)
                }
            },
        )
        item(
            onClick = onOpenPreset,
            headlineContent = { Text(stringResource(R.string.automation_preset_label)) },
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                    Text(
                        text = stringResource(R.string.automation_preset_desc),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.textColors.secondary,
                    )
                    WideCapsule(text = presetName, noneText = none)
                }
            },
        )
        item(
            onClick = onOpenTools,
            headlineContent = { Text(stringResource(R.string.automation_tools_label)) },
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                    Text(
                        text = stringResource(R.string.automation_tools_desc),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.textColors.secondary,
                    )
                    WideCapsule(text = toolsValue, noneText = none)
                }
            },
        )
    }
}

@Composable
internal fun AutomationPresetPicker(
    presets: List<TavernPreset>,
    selectedId: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val untitled = stringResource(R.string.automation_anchor_untitled)
    SingleOptionPickerDialog(
        title = stringResource(R.string.automation_preset_label),
        options = presets.map { OptionPickerItem(it.id, it.name.ifBlank { untitled }) },
        selectedId = selectedId,
        onSelect = onSelect,
        onDismiss = onDismiss,
    )
}

@Composable
internal fun SessionAnchorSection(sessionTitle: String? = null) {
    CardGroup(title = { Text(stringResource(R.string.automation_scope_label)) }) {
        item(headlineContent = { Text(sessionTitle ?: stringResource(R.string.automation_scope_session)) })
    }
}
