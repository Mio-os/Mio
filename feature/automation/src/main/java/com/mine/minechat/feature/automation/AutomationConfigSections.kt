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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.mine.minechat.core.model.AFTER_RUN_IMAGE_TASK_ID
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.BEFORE_RUN_KNOWLEDGE_TASK_ID
import com.mine.minechat.core.model.ExecutionKind
import com.mine.minechat.core.model.ModelInfo

// 详情页各配置分区（2026-11-10 收口）：执行类型 / 范围 / 配置（模型·预设·工具三行）。
// 配置三行 = 全局配置同款（主标题 + 副标题 + 胶囊，空 = 未选择）；
// 工具行值 = 已启用工具数（口径同聊天配置盒 toolsSummary），点行进工具页（七分区，住 feature:tools）。

// 详情页弹层种类（预设 / 助手；模型选择已迁 ConfigSection 行内锚定菜单）
internal enum class DetailPicker { PRESET, ASSISTANT }

// 执行类型：主线程 / 子代理，就地分段切换，无解释
@Composable
internal fun ExecutionSection(task: AutomationTask, onPick: (ExecutionKind) -> Unit) {
    CardGroup(title = { Text(stringResource(R.string.automation_execution_label)) }) {
        item(
            headlineContent = {
                SegmentedChoiceRow(
                    options = listOf(ExecutionKind.DELIVER, ExecutionKind.CHILD),
                    selected = task.execution,
                    onSelect = onPick,
                    label = { executionLabel(it) },
                )
            },
        )
    }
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
    val retrieval = task.id == BEFORE_RUN_KNOWLEDGE_TASK_ID
    val image = task.id == AFTER_RUN_IMAGE_TASK_ID
    val modelLabel = when {
        image -> R.string.automation_image_model_label
        retrieval -> R.string.automation_rewrite_model_label
        else -> R.string.automation_model_label
    }
    val modelDescription = when {
        image -> R.string.automation_image_model_desc
        retrieval -> R.string.automation_rewrite_model_desc
        else -> R.string.automation_model_desc
    }
    val noModel = when {
        image -> stringResource(R.string.automation_inherit_image_model)
        retrieval -> stringResource(R.string.automation_inherit_chat_model)
        else -> none
    }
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
                    Text(stringResource(modelLabel))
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
                        text = stringResource(modelDescription),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.textColors.secondary,
                    )
                    ModelCapsule(modelName = modelName, noneText = noModel)
                }
            },
        )
        if (retrieval || image) return@CardGroup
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

// 弹层宿主：预设/助手 = 单选弹窗（模型选择已迁 ConfigSection 行内锚定菜单）
@Composable
internal fun DetailPickerHost(
    picker: DetailPicker,
    task: AutomationTask,
    viewModel: AutomationTaskViewModel,
    onDismiss: () -> Unit,
) {
    val presets by viewModel.presets.collectAsStateWithLifecycle()
    val assistants by viewModel.assistants.collectAsStateWithLifecycle()
    val none = stringResource(R.string.automation_none_selected)
    val untitled = stringResource(R.string.automation_anchor_untitled)

    when (picker) {
        DetailPicker.PRESET -> SingleOptionPickerDialog(
            title = stringResource(R.string.automation_preset_label),
            options = listOf(OptionPickerItem("", none)) +
                presets.map { OptionPickerItem(it.id, it.name.ifBlank { untitled }) },
            selectedId = task.presetId,
            onSelect = viewModel::setPreset,
            onDismiss = onDismiss,
        )
        DetailPicker.ASSISTANT -> SingleOptionPickerDialog(
            title = stringResource(R.string.automation_anchor_assistant_label),
            options = assistants.map { OptionPickerItem(it.id, it.name) }
                .ifEmpty { listOf(OptionPickerItem("", stringResource(R.string.automation_assistant_empty))) },
            selectedId = task.anchorId,
            onSelect = viewModel::setAnchorId,
            onDismiss = onDismiss,
        )
    }
}@Composable
internal fun SessionAnchorSection(sessionTitle: String? = null) {
    CardGroup(title = { Text(stringResource(R.string.automation_scope_label)) }) {
        item(headlineContent = { Text(sessionTitle ?: stringResource(R.string.automation_scope_session)) })
    }
}
