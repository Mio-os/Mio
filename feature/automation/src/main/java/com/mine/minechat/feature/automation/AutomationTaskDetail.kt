package com.mine.minechat.feature.automation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.AutomationKind
import com.mine.minechat.core.model.AutomationTrigger

// 任务详情页 = 配置页（2026-11-09 用户裁定重写）：总开关 + 立即运行 + 触发条件区——
// Event 触发（记忆沉淀等）= 已接线条件逐个开关（OR：任一开启条件发生即触发）；
// 时间触发 = 调度描述 + 编辑入口（USER）。不展示 run 历史。
@Composable
internal fun AutomationTaskDetail(
    viewModel: AutomationViewModel,
    onBack: () -> Unit,
) {
    val task by viewModel.selectedTask.collectAsStateWithLifecycle()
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
                            onCheckedChange = { viewModel.toggleEnabled(current, it) },
                        )
                    },
                )
                item(
                    onClick = { viewModel.runNow(current.id) },
                    headlineContent = { Text(stringResource(R.string.automation_run_now)) },
                )
            }
            TriggerConfig(current, viewModel)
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

// 触发条件区：Event 触发 = 条件开关（OR 组合）；时间触发 = 调度描述。
@Composable
private fun TriggerConfig(task: com.mine.minechat.core.model.AutomationTask, viewModel: AutomationViewModel) {
    val trigger = task.trigger
    if (trigger is AutomationTrigger.Event) {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
            CardGroup {
                WIRED_EVENTS.forEach { event ->
                    item(
                        headlineContent = { Text(eventLabel(event)) },
                        trailingContent = {
                            Switch(
                                checked = event in trigger.events,
                                onCheckedChange = { viewModel.setTriggerEvent(task, event, it) },
                            )
                        },
                    )
                }
            }
            Text(
                text = stringResource(R.string.automation_event_or_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.secondary,
                modifier = Modifier.padding(horizontal = Dimens.spacingL),
            )
        }
    } else {
        CardGroup {
            item(
                headlineContent = { Text(stringResource(R.string.automation_trigger_label)) },
                supportingContent = { Text(triggerDescription(trigger)) },
            )
        }
    }
}
