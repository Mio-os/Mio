package com.mine.minechat.feature.automation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.AutomationKind
import com.mine.minechat.core.model.AutomationTask
import org.koin.androidx.compose.koinViewModel

// 任务详情页 = 配置页（独立路由 AutomationTaskRoute；2026-11-09 UI 统一）：
// 总开关 + 任务内容 + 立即运行 / 六档触发开关（就地开、参数就地选）/ 执行类型 → 偏好设置 / 删除。
// 右上角不再挂「编辑」：本页就是编辑面，不再跳第二个表单页。
@Composable
fun AutomationTaskDetailScreen(
    taskId: String,
    onBack: () -> Unit = {},
    onEdit: (String) -> Unit = {},
    onPrefs: (String) -> Unit = {},
    onDeleted: () -> Unit = {},
    viewModel: AutomationTaskViewModel = koinViewModel(),
) {
    LaunchedEffect(taskId) { viewModel.load(taskId) }
    val task by viewModel.task.collectAsStateWithLifecycle()
    val current = task
    if (current == null) {
        // 首帧（热流未到）/ 已被删：出页面骨架，不留空白
        SettingsPage(title = "", onBack = onBack) {}
        return
    }

    var paramFor by remember { mutableStateOf<TriggerKind?>(null) }
    val form = formStateOf(current.triggers)

    SettingsPage(title = current.title, onBack = onBack) {
        Column(
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
            modifier = Modifier.padding(bottom = Dimens.spacingL),
        ) {
            BasicCard(task = current, viewModel = viewModel, onEdit = onEdit)
            TriggerCard(
                form = form,
                onToggle = { kind -> viewModel.saveTriggers(buildTriggers(form.toggle(kind)).triggers) },
                onParam = { paramFor = it },
            )
            ExecutionCard(task = current, onPrefs = onPrefs)
            if (current.kind == AutomationKind.USER) {
                CardGroup {
                    item(
                        onClick = { viewModel.delete(onDeleted) },
                        headlineContent = {
                            Text(
                                text = stringResource(R.string.automation_delete),
                                color = MaterialTheme.colorScheme.error,
                            )
                        },
                    )
                }
            }
        }
    }

    TriggerParamDialogHost(
        kind = paramFor,
        form = form,
        onConfirm = { next -> viewModel.saveTriggers(buildTriggers(next).triggers) },
        onDismiss = { paramFor = null },
    )
}

// 基础区：总开关（副标题 = 提示词摘要）+ 任务内容（可改身份/范围）+ 立即运行
@Composable
private fun BasicCard(
    task: AutomationTask,
    viewModel: AutomationTaskViewModel,
    onEdit: (String) -> Unit,
) {
    CardGroup {
        item(
            headlineContent = { Text(stringResource(R.string.automation_enabled)) },
            supportingContent = {
                Text(
                    text = task.prompt,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            trailingContent = {
                Switch(checked = task.enabled, onCheckedChange = { viewModel.toggleEnabled(it) })
            },
        )
        // 内置任务身份锁死（标题/提示词/类型/范围不可改），不给内容入口
        if (task.kind == AutomationKind.USER) {
            item(
                onClick = { onEdit(task.id) },
                headlineContent = { Text(stringResource(R.string.automation_task_content)) },
            )
        }
        item(
            onClick = { viewModel.runNow() },
            headlineContent = { Text(stringResource(R.string.automation_run_now)) },
        )
    }
}

// 执行类型区：点行 → 偏好设置（模型 / 预设 / 工具）
@Composable
private fun ExecutionCard(task: AutomationTask, onPrefs: (String) -> Unit) {
    CardGroup(title = { Text(stringResource(R.string.automation_execution_label)) }) {
        item(
            onClick = { onPrefs(task.id) },
            headlineContent = { Text(executionLabel(task.execution)) },
            supportingContent = {
                Text(
                    text = scopeLabel(task.anchorType),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.textColors.secondary,
                )
            },
        )
    }
}
