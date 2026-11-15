package com.mine.minechat.feature.automation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.PlainToggleRow
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.AutomationKind
import com.mine.minechat.core.model.AutomationAction
import com.mine.minechat.core.model.AutomationTask
import org.koin.androidx.compose.koinViewModel

// 任务详情页 = 配置页（2026-11-10 收口，一级路由）：
// 触发 → 执行类型（主线程/子代理）→ 范围（指定助手/全部）→ 配置（模型/预设/工具三行）→ 启用（底部裸开关）。
// 内置任务无内容区（直接从触发开始）；全轴就地可改；无立即运行、无删除、无解释文字。
// fallback = 列表页快照（点击瞬间随路由送入）：热流未到时首帧直渲——首帧即终态，流到场即接管。
@Composable
fun AutomationTaskDetailScreen(
    taskId: String,
    fallback: AutomationTask? = null,
    onBack: () -> Unit = {},
    onEdit: (AutomationTask) -> Unit = {},
    onOpenTools: (String) -> Unit = {},
    viewModel: AutomationTaskViewModel = koinViewModel(),
    inherited: Boolean = false,
    onOpenSource: () -> Unit = {},
) {
    LaunchedEffect(taskId) { viewModel.load(taskId) }
    val task by viewModel.task.collectAsStateWithLifecycle()
    val presets by viewModel.presets.collectAsStateWithLifecycle()
    val assistants by viewModel.assistants.collectAsStateWithLifecycle()

    // 渲染路径合并（只读展示）：VM 热流未到时用快照直渲；快照 id 对不上路由即弃用。
    // 写入口走 VM（热流到场才生效）——转场窗口内不存在物理可点的开关。
    val current = task ?: fallback?.takeIf { it.id == taskId }
    if (current == null) {
        // 首帧（热流未到且无快照）/ 已被删：出页面骨架，不留空白
        SettingsPage(title = "", onBack = onBack) {}
        return
    }

    if (inherited) {
        InheritedRuleDetail(current, onBack, onOpenSource, viewModel::toggleEnabled)
        return
    }

    val imageRule = current.action == AutomationAction.REPLY_IMAGE
    val models by (if (imageRule) viewModel.imageModels else viewModel.models).collectAsStateWithLifecycle()
    var picker by remember { mutableStateOf<DetailPicker?>(null) }
    val form = formStateOf(current.triggers)

    SettingsPage(title = current.title, onBack = onBack) {
        Column(
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
            modifier = Modifier.padding(bottom = Dimens.spacingL),
        ) {
            ActionSection(current.action, viewModel::setAction)
            CardGroup {
                item(
                    onClick = { onEdit(current) },
                    headlineContent = { Text(stringResource(R.string.automation_task_content)) },
                )
            }
            if (!current.action.usesSchedule) {
                LifecycleTriggerSection(current.action)
            } else {
                TriggerSections(
                    state = form,
                    onChange = viewModel::saveTrigger,
                    taskEnabled = current.enabled,
                )
                if (current.action == AutomationAction.PROMPT) ExecutionSection(task = current, onPick = viewModel::setExecution)
            }
            ScopeSection(
                task = current,
                assistants = assistants,
                onType = viewModel::setAnchorType,
                onOpenTarget = { picker = DetailPicker.ASSISTANT },
            )
            if (current.action == AutomationAction.STORY_SCENE) {
                StoryPresetSection(current.presetId, viewModel::setPreset, presets)
            }
            ConfigSection(
                task = current,
                models = models,
                modelName = models.firstOrNull { it.id == current.modelId }?.displayName,
                presetName = presets.firstOrNull { it.id == current.presetId }?.name,
                onModelChange = viewModel::setModel,
                onOpenPreset = { picker = DetailPicker.PRESET },
                onOpenTools = { onOpenTools(current.id) },
            )
            // 底部：裸启用开关（提供商配置页同款，无气泡无标题）——开启即进调度器生命周期
            PlainToggleRow(
                label = stringResource(R.string.automation_enabled),
                checked = current.enabled,
                onCheckedChange = viewModel::toggleEnabled,
            )
        }
    }

    picker?.let { p ->
        DetailPickerHost(picker = p, task = current, viewModel = viewModel, onDismiss = { picker = null })
    }
}
@Composable
private fun LifecycleTriggerSection(action: AutomationAction) {
    val (trigger, help) = when (action) {
        AutomationAction.REPLY_IMAGE -> R.string.automation_after_run to R.string.automation_after_run_image_help
        AutomationAction.STORY_SCENE -> R.string.automation_story_trigger to null
        else -> R.string.automation_before_run to R.string.automation_before_run_knowledge_help
    }
    CardGroup(title = { Text(stringResource(R.string.automation_trigger_label)) }) {
        item(
            headlineContent = { Text(stringResource(trigger)) },
            supportingContent = help?.let { { Text(stringResource(it)) } },
        )
    }
}

@Composable
private fun InheritedRuleDetail(task: AutomationTask, onBack: () -> Unit, onOpenSource: () -> Unit, toggle: (Boolean) -> Unit) {
    val source = if (task.anchorType == "ASSISTANT") R.string.automation_source_assistant else R.string.automation_source_global
    SettingsPage(title = task.title, onBack = onBack) {
        CardGroup {
            item(
                headlineContent = { Text(stringResource(source)) },
                supportingContent = { Text(taskSummary(task)) },
            )
        }
        if (task.kind == AutomationKind.SYSTEM) {
            PlainToggleRow(
                label = stringResource(R.string.automation_enable_inherited),
                checked = task.enabled,
                onCheckedChange = toggle,
            )
        } else {
            if (!task.enabled) Text(stringResource(R.string.automation_rule_disabled))
            TextButton(onClick = onOpenSource) { Text(stringResource(R.string.automation_open_source)) }
        }
    }
}
