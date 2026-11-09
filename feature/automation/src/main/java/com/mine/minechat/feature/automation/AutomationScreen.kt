package com.mine.minechat.feature.automation

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.AutomationKind
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.ExecutionKind
import org.koin.androidx.compose.koinViewModel

// 自动化列表页（2026-11-09 通用任务系统重构 D3）：任务气泡列表（每任务一气泡）。
// 记忆沉淀 = 列表里一条注册的 SYSTEM 任务，无任何特殊线路。
// 子页（详情 / 编辑器）走独立路由：列表只发回调，不持有页面态。
@Composable
fun AutomationScreen(
    onBack: () -> Unit = {},
    onOpenTask: (String) -> Unit = {},
    onCreateTask: () -> Unit = {},
    viewModel: AutomationViewModel = koinViewModel(),
) {
    val tasks by viewModel.tasks.collectAsStateWithLifecycle()

    SettingsPage(
        title = stringResource(R.string.automation_title),
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = onCreateTask) {
                Icon(imageVector = AppIcons.Add, contentDescription = stringResource(R.string.automation_create))
            }
        },
    ) {
        if (tasks.isEmpty()) {
            EmptyStateHint(text = stringResource(R.string.automation_empty))
        } else {
            // SettingsPage 内容槽自带整页滚动——此处不得再套 verticalScroll（嵌套 = 无穷高度崩溃）
            CardGroup {
                tasks.forEach { task ->
                    item(
                        onClick = { onOpenTask(task.id) },
                        headlineContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = task.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (task.kind == AutomationKind.SYSTEM) {
                                    Text(
                                        text = stringResource(R.string.automation_system_badge),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.textColors.tertiary,
                                        modifier = Modifier.padding(start = Dimens.spacingS),
                                    )
                                }
                            }
                        },
                        supportingContent = {
                            Text(
                                text = taskSummary(task),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.textColors.secondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        trailingContent = {
                            Switch(
                                checked = task.enabled,
                                onCheckedChange = { viewModel.toggleEnabled(task, it) },
                            )
                        },
                    )
                }
            }
        }
    }
}

// 列表行摘要：类型 · 范围 · 触发描述（一行说清「怎么跑 · 在哪跑 · 何时跑」）
@Composable
private fun taskSummary(task: AutomationTask): String {
    val type = stringResource(
        when (task.execution) {
            ExecutionKind.DELIVER -> R.string.automation_execution_deliver
            else -> R.string.automation_execution_child
        },
    )
    val scope = stringResource(
        when (task.anchorType) {
            "SESSION" -> R.string.automation_scope_session
            "ASSISTANT" -> R.string.automation_scope_assistant
            else -> R.string.automation_scope_global
        },
    )
    return "$type · $scope · ${triggersDescription(task.triggers)}"
}

@Preview(showBackground = true)
@Composable
private fun AutomationScreenPreview() {
    MineChatTheme {
        SettingsPage(title = "自动化", onBack = {}) {
            CardGroup {
                item(
                    headlineContent = { Text("记忆沉淀") },
                    supportingContent = { Text("子代理 · 全部 · 每 6 轮") },
                    trailingContent = { Switch(checked = true, onCheckedChange = {}) },
                )
            }
        }
    }
}
