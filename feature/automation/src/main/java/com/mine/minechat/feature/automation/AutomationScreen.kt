package com.mine.minechat.feature.automation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import org.koin.androidx.compose.koinViewModel

// 自动化页（2026-11-09 通用任务系统重构 D3）：任务气泡列表（每任务一气泡）→ 点进详情 / 编辑器。
// 记忆沉淀 = 列表里一条注册的 SYSTEM 任务，无任何特殊线路。
@Composable
fun AutomationScreen(
    onBack: () -> Unit = {},
    viewModel: AutomationViewModel = koinViewModel(),
) {
    val page by viewModel.page.collectAsStateWithLifecycle()

    when (val p = page) {
        AutomationPage.ListPage -> TaskListPage(viewModel, onBack)
        is AutomationPage.DetailPage -> AutomationTaskDetail(viewModel, viewModel::back)
        is AutomationPage.EditorPage -> AutomationTaskEditor(viewModel, viewModel::back)
    }
}

// 任务列表页：气泡 = 任务（系统内置与用户任务同列）；「+」进新建。
@Composable
private fun TaskListPage(
    viewModel: AutomationViewModel,
    onBack: () -> Unit,
) {
    val tasks by viewModel.tasks.collectAsStateWithLifecycle()

    SettingsPage(
        title = stringResource(R.string.automation_title),
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = viewModel::openEditorCreate) {
                Icon(imageVector = AppIcons.Add, contentDescription = stringResource(R.string.automation_create))
            }
        },
    ) {
        if (tasks.isEmpty()) {
            EmptyStateHint(text = stringResource(R.string.automation_empty))
        } else {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(bottom = Dimens.spacingL),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
            ) {
                CardGroup {
                    tasks.forEach { task ->
                        item(
                            onClick = { viewModel.openTask(task.id) },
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
                                    onCheckedChange = { viewModel.toggleEnabled(task, it) },
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AutomationScreenPreview() {
    MineChatTheme {
        SettingsPage(title = "自动化", onBack = {}) {
            CardGroup {
                item(
                    headlineContent = { Text("记忆沉淀") },
                    supportingContent = { Text("事件触发") },
                    trailingContent = { Switch(checked = true, onCheckedChange = {}) },
                )
            }
        }
    }
}
