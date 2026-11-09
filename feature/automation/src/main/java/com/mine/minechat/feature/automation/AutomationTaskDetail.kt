package com.mine.minechat.feature.automation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.AutomationKind
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.ExecutionKind
import org.koin.androidx.compose.koinViewModel

// 任务详情页 = 配置页（独立路由 AutomationTaskRoute；2026-11-09 v2 四轴展示）：
// 总开关 + 立即运行 + 触发器清单（多档人读）+ 执行/范围/三件套摘要。
// SYSTEM 任务：编辑入口常驻（身份锁在编辑器内——触发器与三件套可改，标题/类型锁死）。
@Composable
fun AutomationTaskDetailScreen(
    taskId: String,
    onBack: () -> Unit = {},
    onEdit: (String) -> Unit = {},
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

    SettingsPage(
        title = current.title,
        onBack = onBack,
        topBarActions = {
            TextButton(onClick = { onEdit(current.id) }) {
                Text(stringResource(R.string.automation_edit))
            }
        },
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
            modifier = Modifier.padding(bottom = Dimens.spacingL),
        ) {
            CardGroup {
                item(
                    headlineContent = { Text(stringResource(R.string.automation_enabled)) },
                    supportingContent = { Text(current.prompt) },
                    trailingContent = {
                        Switch(
                            checked = current.enabled,
                            onCheckedChange = { viewModel.toggleEnabled(it) },
                        )
                    },
                )
                item(
                    onClick = { viewModel.runNow() },
                    headlineContent = { Text(stringResource(R.string.automation_run_now)) },
                )
            }
            TriggerSummary(current)
            ExecutionSummary(current)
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
}

// 触发器清单区（多档逐条人读）
@Composable
private fun TriggerSummary(task: AutomationTask) {
    CardGroup(title = { Text(stringResource(R.string.automation_trigger_label)) }) {
        if (task.triggers.isEmpty()) {
            item(
                headlineContent = {
                    Text(
                        text = stringResource(R.string.automation_error_no_trigger),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.textColors.secondary,
                    )
                },
            )
        } else {
            task.triggers.forEach { trigger ->
                item(
                    headlineContent = {
                        Text(
                            text = triggerDescription(trigger),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    },
                )
            }
        }
    }
    if (task.triggers.isNotEmpty()) {
        Text(
            text = stringResource(R.string.automation_trigger_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.textColors.secondary,
            modifier = Modifier.padding(horizontal = Dimens.spacingL),
        )
    }
}

// 执行类型 + 范围 + 三件套摘要区
@Composable
private fun ExecutionSummary(task: AutomationTask) {
    CardGroup(title = { Text(stringResource(R.string.automation_execution_label)) }) {
        item(
            headlineContent = {
                Text(
                    stringResource(
                        when (task.execution) {
                            ExecutionKind.DELIVER -> R.string.automation_execution_deliver
                            ExecutionKind.MEMORY -> R.string.automation_execution_child
                            else -> R.string.automation_execution_child
                        },
                    ),
                )
            },
            supportingContent = { Text(scopeDescription(task)) },
        )
        item(
            headlineContent = { Text(stringResource(R.string.automation_model_label)) },
            supportingContent = {
                Text(task.modelId.ifBlank { stringResource(R.string.automation_config_follow) })
            },
        )
        item(
            headlineContent = { Text(stringResource(R.string.automation_preset_label)) },
            supportingContent = {
                Text(task.presetId.ifBlank { stringResource(R.string.automation_config_follow) })
            },
        )
        item(
            headlineContent = { Text(stringResource(R.string.automation_tools_label)) },
            supportingContent = {
                Text(
                    if (task.toolGroups.isEmpty()) stringResource(R.string.automation_config_follow)
                    else task.toolGroups.joinToString("、") { groupLabel(it) },
                )
            },
        )
    }
}

@Composable
private fun scopeDescription(task: AutomationTask): String = when (task.anchorType) {
    "SESSION" -> stringResource(R.string.automation_scope_session)
    "ASSISTANT" -> stringResource(R.string.automation_scope_assistant)
    else -> stringResource(R.string.automation_scope_global)
}
