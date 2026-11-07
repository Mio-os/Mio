package com.mine.minechat.feature.automation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.AutomationKind
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTrigger
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.koin.androidx.compose.koinViewModel

// 自动化页：任务列表（系统内置 + 用户任务同列）→ 点任务进 run 历史。
@Composable
fun AutomationScreen(
    onBack: () -> Unit = {},
    viewModel: AutomationViewModel = koinViewModel(),
) {
    val tasks by viewModel.tasks.collectAsState()
    val selectedId by viewModel.selectedTaskId.collectAsState()

    if (selectedId == null) {
        TaskListPage(
            tasks = tasks,
            onBack = onBack,
            onTaskClick = { viewModel.selectTask(it) },
            onToggle = { task, enabled -> viewModel.toggleEnabled(task, enabled) },
        )
    } else {
        RunHistoryPage(
            viewModel = viewModel,
            onBack = { viewModel.selectTask(null) },
        )
    }
}

// 任务列表页
@Composable
private fun TaskListPage(
    tasks: List<AutomationTask>,
    onBack: () -> Unit,
    onTaskClick: (String) -> Unit,
    onToggle: (AutomationTask, Boolean) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.automation_title),
        onBack = onBack,
    ) {
        if (tasks.isEmpty()) {
            Text(
                text = stringResource(R.string.automation_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.textColors.secondary,
                modifier = Modifier.padding(Dimens.spacingL),
            )
        } else {
            CardGroup(title = { Text(stringResource(R.string.automation_section_tasks)) }) {
                tasks.forEach { task ->
                    item(
                        onClick = { onTaskClick(task.id) },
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
                                text = triggerDescription(task.trigger),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.textColors.secondary,
                            )
                        },
                        trailingContent = {
                            Switch(
                                checked = task.enabled,
                                onCheckedChange = { onToggle(task, it) },
                            )
                        },
                    )
                }
            }
        }
    }
}

// Run 历史页
@Composable
private fun RunHistoryPage(
    viewModel: AutomationViewModel,
    onBack: () -> Unit,
) {
    val task by viewModel.selectedTask.collectAsState()
    val runs by viewModel.runs.collectAsState()
    val current = task ?: return

    SettingsPage(
        title = current.title,
        onBack = onBack,
    ) {
        if (runs.isEmpty()) {
            Text(
                text = stringResource(R.string.automation_no_runs),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.textColors.secondary,
                modifier = Modifier.padding(Dimens.spacingL),
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                items(runs) { run ->
                    RunRow(run)
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}

// 单条 run 行：时间 + 状态 + 耗时
@Composable
private fun RunRow(run: com.mine.minechat.core.model.AutomationRun) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Dimens.spacingL, vertical = Dimens.spacingS)) {
        Text(
            text = formatTimestamp(run.startedAt),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.textColors.tertiary,
        )
        val statusText = when {
            run.error != null -> stringResource(R.string.automation_run_failed, run.error ?: "")
            run.status == com.mine.minechat.core.model.AutomationRunStatus.COMPLETED ->
                stringResource(R.string.automation_run_completed, run.durationMs / 1000)
            else -> run.status.name
        }
        Text(
            text = statusText,
            style = MaterialTheme.typography.bodySmall,
            color = if (run.error != null) MaterialTheme.textColors.danger else MaterialTheme.textColors.primary,
        )
    }
}

// 触发器描述（列表副标题）
private fun triggerDescription(trigger: AutomationTrigger): String = when (trigger) {
    is AutomationTrigger.At -> "一次性 · ${formatTimestamp(trigger.instant)}"
    is AutomationTrigger.After -> "延迟 ${trigger.delayMinutes} 分钟"
    is AutomationTrigger.Every -> "每 ${trigger.intervalSeconds / 60} 分钟"
    is AutomationTrigger.Daily -> "每日 ${trigger.time}"
    is AutomationTrigger.Weekly -> "每周 ${trigger.weekdays.joinToString()} ${trigger.time}"
    is AutomationTrigger.Cron -> "cron ${trigger.expression}"
    is AutomationTrigger.Event -> "事件触发"
}

private val timestampFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")
private fun formatTimestamp(epochMs: Long): String =
    Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(timestampFormatter)

@Preview(showBackground = true)
@Composable
private fun AutomationScreenPreview() {
    MineChatTheme {
        AutomationScreen()
    }
}
