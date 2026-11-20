package com.mine.minechat.feature.automation

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.model.isSupportedSetup
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.feature.automation.navigation.OpenAutomationScopePicker
import org.koin.androidx.compose.koinViewModel

// 任务详情页 = 配置页（2026-11-10 收口，一级路由）：
// 名称、触发、执行、范围和配置在本页就地修改。
// fallback = 列表页快照（点击瞬间随路由送入）：热流未到时首帧直渲——首帧即终态，流到场即接管。
@Composable
fun AutomationTaskDetailScreen(
    taskId: String,
    fallback: AutomationTask? = null,
    onBack: () -> Unit = {},
    onOpenTools: (String) -> Unit = {},
    viewModel: AutomationTaskViewModel = koinViewModel(),
    anchorSessionId: String? = null,
    onOpenBindings: () -> Unit,
    onOpenScope: OpenAutomationScopePicker,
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

    val models by viewModel.models.collectAsStateWithLifecycle()
    val fixed = anchorSessionId != null && current.anchorType == "SESSION" && current.anchorId == anchorSessionId
    val scope = automationScopeState(current, assistants, fixed, viewModel::observeSession)
    var title by remember(current.id) { mutableStateOf(current.title) }

    SettingsPage(title = current.title, onBack = onBack) {
        AutomationTaskForm(
            task = current,
            name = title,
            triggers = formStateOf(current.triggers),
            models = models,
            presets = presets,
            scope = scope,
            onName = { value ->
                title = value
                if (value.isNotBlank()) viewModel.setTitle(value)
            },
            onTrigger = viewModel::saveTrigger,
            onChange = viewModel::saveConfig,
            onModelChange = { id -> viewModel.saveConfig { it.copy(modelId = id) } },
            onOpenTools = { onOpenTools(current.id) },
            onOpenBindings = onOpenBindings,
            onSetGlobalScope = viewModel::setGlobalScope,
            onPickDispatchTarget = { assistant ->
                onOpenScope(scope.picker(if (assistant) com.mine.minechat.feature.automation.navigation.AutomationScopePickerMode.ASSISTANT
                    else com.mine.minechat.feature.automation.navigation.AutomationScopePickerMode.SESSION)) { target ->
                    viewModel.saveConfig { old ->
                        val recipe = requireNotNull(old.recipe)
                        old.copy(recipe = if (assistant) recipe.copy(targetAssistantId = target.anchorId) else recipe.copy(timerSessionId = target.anchorId))
                    }
                    com.mine.minechat.core.domain.repository.AutomationScopeResult.APPLIED
                }
            },
            onPickScope = { mode -> onOpenScope(scope.picker(mode), viewModel::setScope) },
        ) {
            SavedTaskFeedback(current)
        }
    }
}

@Composable
private fun SavedTaskFeedback(task: AutomationTask) {
    if (task.presetBindingRequired) Text(stringResource(R.string.automation_preset_required))
    if (!task.isSupportedSetup()) Text(stringResource(R.string.automation_execution_incompatible))
}
