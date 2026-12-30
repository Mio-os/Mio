package com.mine.mio.feature.automation

import com.mine.mio.core.designsystem.component.AppSnackbarType
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.domain.automation.ManualAutomation
import com.mine.mio.core.domain.repository.AutomationScopeResult
import com.mine.mio.core.model.AutomationKind
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.SessionType
import com.mine.mio.core.model.isSupportedSetup
import com.mine.mio.feature.automation.navigation.OpenAutomationScopePicker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

// 任务详情页 = 配置页（2026-11-10 收口，一级路由）：
// 名称、触发、执行、范围和配置在本页就地修改。
// fallback = 列表页快照（点击瞬间随路由送入）：热流未到时首帧直渲——首帧即终态，流到场即接管。
@Composable
fun AutomationTaskDetailScreen(
    taskId: String,
    fallback: AutomationTask? = null,
    onBack: () -> Unit = {},
    onOpenChild: (String) -> Unit,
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
    val message by viewModel.message.collectAsStateWithLifecycle()
    val snackbar = rememberAppSnackbarState()
    LaunchedEffect(message) {
        message?.let {
            snackbar.show(it)
            viewModel.consumeMessage()
        }
    }

    // 渲染路径合并（只读展示）：VM 热流未到时用快照直渲；快照 id 对不上路由即弃用。
    // 写入口走 VM（热流到场才生效）——转场窗口内不存在物理可点的开关。
    val current = task ?: fallback?.takeIf { it.id == taskId }
    if (current == null) {
        // 首帧（热流未到且无快照）/ 已被删：出页面骨架，不留空白
        SettingsPage(title = "", onBack = onBack) {}
        return
    }

    val models by viewModel.models.collectAsStateWithLifecycle()
    val isSystemTask = current.kind == AutomationKind.SYSTEM
    val fixed = anchorSessionId != null && current.anchorType == "SESSION" && current.anchorId == anchorSessionId
    val scope = automationScopeState(current, assistants, fixed, viewModel::observeSession)
    var title by remember(current.id) { mutableStateOf(current.title) }

    SettingsPage(title = current.title, onBack = onBack) {
        if (isSystemTask) {
            Text(
                text = "系统内置任务受保护（只读），不支持编辑或删除。",
                color = androidx.compose.material3.MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
            )
        }
        AutomationTaskForm(
            task = current,
            name = title,
            triggers = formStateOf(current.triggers),
            models = models,
            presets = presets,
            scope = scope,
            onName = { value ->
                if (isSystemTask) return@AutomationTaskForm
                title = value
                if (value.isNotBlank()) viewModel.setTitle(value)
            },
            onTrigger = { f, k -> if (!isSystemTask) viewModel.saveTrigger(f, k) },
            onChange = { ch -> if (!isSystemTask) viewModel.saveConfig(ch) },
            onModelChange = { id -> if (!isSystemTask) viewModel.saveConfig { it.copy(modelId = id) } },
            onOpenTools = { if (!isSystemTask) onOpenTools(current.id) },
            onOpenBindings = { if (!isSystemTask) onOpenBindings() },
            onSetGlobalScope = { if (!isSystemTask) viewModel.setGlobalScope() },
            onPickTimerSession = {
                if (isSystemTask) return@AutomationTaskForm
                onOpenScope(scope.picker()) { target ->
                    viewModel.saveConfig { old ->
                        val recipe = requireNotNull(old.recipe)
                        old.copy(recipe = recipe.copy(timerSessionId = target.anchorId))
                    }
                    AutomationScopeResult.APPLIED
                }
            },
            onPickScope = { if (!isSystemTask) onOpenScope(scope.picker(), viewModel::setScope) },
        ) {
            SavedTaskFeedback(current)
            if (anchorSessionId != null && current.recipe != null) {
                val host by remember(anchorSessionId) { viewModel.observeSession(anchorSessionId) }.collectAsStateWithLifecycle(null)
                if (host?.sessionType == SessionType.MAIN) {
                    RunSessionTask(current, anchorSessionId, onOpenChild)
                }
            }
        }
    }
}

@Composable
private fun SavedTaskFeedback(task: AutomationTask) {
    if (task.presetBindingRequired) Text(stringResource(R.string.automation_preset_required))
    if (!task.isSupportedSetup()) Text(stringResource(R.string.automation_execution_incompatible))
}

@Composable
private fun RunSessionTask(task: AutomationTask, sessionId: String, onOpenChild: (String) -> Unit) {
    val manual = koinInject<com.mine.mio.core.domain.api.MioApi>().automation.manualAutomation
    val scope = rememberCoroutineScope()
    val snackbar = rememberAppSnackbarState()
    val dispatchFailed = stringResource(R.string.automation_dispatch_failed)
    var starting by remember(task.id, sessionId) { mutableStateOf(false) }
    MioTextButton(enabled = !starting && task.isSupportedSetup(), onClick = {
        starting = true
        scope.launch {
            try {
                onOpenChild(manual.start(task.id, sessionId))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                snackbar.show(failure.message ?: dispatchFailed, AppSnackbarType.Error)
            } finally {
                starting = false
            }
        }
    }) { Text(stringResource(R.string.automation_run_once)) }
}
