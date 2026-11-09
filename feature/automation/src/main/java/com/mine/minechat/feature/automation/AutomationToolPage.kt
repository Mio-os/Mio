package com.mine.minechat.feature.automation

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.theme.textColors
import org.koin.androidx.compose.koinViewModel

// 工具页（偏好设置 → 工具）：平铺工具集开关（不分区、不分「组」概念），勾 = 该组工具进本任务上下文；
// 记忆沉淀默认勾「记忆」——沉淀任务用记忆工具读写记忆，闭环。
@Composable
fun AutomationToolScreen(
    taskId: String,
    onBack: () -> Unit = {},
    viewModel: AutomationTaskViewModel = koinViewModel(),
) {
    TaskPage(taskId, stringResource(R.string.automation_tool_page), viewModel, onBack) { task ->
        CardGroup(title = { Text(stringResource(R.string.automation_tool_select)) }) {
            viewModel.toolSets.forEach { set ->
                item(
                    headlineContent = { Text(groupLabel(set.id)) },
                    supportingContent = {
                        Text(stringResource(R.string.automation_tool_count, set.toolCount))
                    },
                    trailingContent = {
                        Switch(
                            checked = set.id in task.toolGroups,
                            onCheckedChange = { on ->
                                viewModel.setToolGroups(toggleGroup(task.toolGroups, set.id, on))
                            },
                        )
                    },
                )
            }
        }
        Text(
            text = stringResource(R.string.automation_tool_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.textColors.secondary,
        )
    }
}

// 工具集勾选：开 = 追加（保持勾选顺序），关 = 移除
private fun toggleGroup(groups: List<String>, id: String, on: Boolean): List<String> =
    if (on) groups + id else groups - id
