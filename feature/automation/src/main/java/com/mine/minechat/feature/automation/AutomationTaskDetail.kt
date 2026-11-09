package com.mine.minechat.feature.automation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.AutomationKind
import com.mine.minechat.core.model.AutomationRun
import com.mine.minechat.core.model.AutomationRunStatus
import androidx.lifecycle.compose.collectAsStateWithLifecycle

// 任务详情页（2026-11-09 D3）：定义摘要 + 启停 + 立即运行 + 运行记录 + 删除（USER）/编辑（USER）。
@Composable
internal fun AutomationTaskDetail(
    viewModel: AutomationViewModel,
    onBack: () -> Unit,
) {
    val task by viewModel.selectedTask.collectAsStateWithLifecycle()
    val runs by viewModel.runs.collectAsStateWithLifecycle()
    val current = task ?: return

    SettingsPage(
        title = current.title,
        onBack = onBack,
        topBarActions = {
            if (current.kind == AutomationKind.USER) {
                TextButton(onClick = { viewModel.openEditor(current.id) }) {
                    Text(stringResource(R.string.automation_edit))
                }
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
            CardGroup {
                item(
                    headlineContent = { Text(stringResource(R.string.automation_enabled)) },
                    supportingContent = { Text(triggerDescription(current.trigger)) },
                    trailingContent = {
                        Switch(
                            checked = current.enabled,
                            onCheckedChange = { viewModel.toggleEnabled(current, it) },
                        )
                    },
                )
                item(
                    headlineContent = { Text(stringResource(R.string.automation_run_now)) },
                    supportingContent = { Text(current.prompt) },
                    onClick = { viewModel.runNow(current.id) },
                )
            }
            CardGroup {
                item(headlineContent = { Text(stringResource(R.string.automation_runs)) })
            }
            if (runs.isEmpty()) {
                Text(
                    text = stringResource(R.string.automation_no_runs),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.textColors.secondary,
                    modifier = Modifier.padding(horizontal = Dimens.spacingL),
                )
            } else {
                RunHistory(runs)
            }
            if (current.kind == AutomationKind.USER) {
                CardGroup {
                    item(
                        onClick = { viewModel.deleteTask(current.id) },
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

@Composable
private fun RunHistory(runs: List<AutomationRun>) {
    LazyColumn(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.spacingL),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        items(runs) { run ->
            RunRow(run)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

// 单条 run 行：时间 + 状态 + 耗时
@Composable
private fun RunRow(run: AutomationRun) {
    Column(Modifier.fillMaxWidth().padding(vertical = Dimens.spacingS)) {
        Text(
            text = formatTimestamp(run.startedAt),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.textColors.tertiary,
        )
        val statusText = when {
            run.error != null -> stringResource(R.string.automation_run_failed, run.error ?: "")
            run.status == AutomationRunStatus.COMPLETED ->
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
