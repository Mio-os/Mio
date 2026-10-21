package com.mine.minechat.feature.tools.component

import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.tool.AGENT_TOOL_ID
import com.mine.minechat.core.domain.tool.SCHEDULE_TOOL_ID
import com.mine.minechat.core.domain.tool.TODO_TOOL_ID
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.feature.tools.R

/**
 * 助手·本地工具「Agent」分区（2026-10-22 用户拍板：派发子代理 / 任务清单 / 定时唤醒均属 Agent，合并一区）：
 * 三开关行——agent 组（派发子代理 / 续聊）/ todo 组（任务清单）/ schedule 组（定时唤醒），
 * 勾选 = 把对应组 id 写进 [Assistant.localTools]。三组仍是独立开关，只是 UI 归一个分区。
 * 无软引用绑定——子代理模型 = 会话当前模型回退助手默认（运行时自解析），故分区无绑定行。
 */
@Composable
internal fun AgentToolsSection(
    assistant: Assistant?,
    onToggleTool: (String, Boolean) -> Unit,
) {
    val a = assistant ?: return
    CardGroup(title = { Text(stringResource(R.string.tools_assistant_agent_section)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.tools_assistant_agent_group)) },
            supportingContent = { Text(stringResource(R.string.tools_assistant_agent_group_desc)) },
            trailingContent = {
                Switch(
                    checked = a.localTools.contains(AGENT_TOOL_ID),
                    onCheckedChange = { onToggleTool(AGENT_TOOL_ID, it) },
                )
            },
        )
        item(
            headlineContent = { Text(stringResource(R.string.tools_local_group_todo)) },
            supportingContent = { Text(stringResource(R.string.tools_local_group_todo_desc)) },
            trailingContent = {
                Switch(
                    checked = a.localTools.contains(TODO_TOOL_ID),
                    onCheckedChange = { onToggleTool(TODO_TOOL_ID, it) },
                )
            },
        )
        item(
            headlineContent = { Text(stringResource(R.string.tools_local_group_schedule)) },
            supportingContent = { Text(stringResource(R.string.tools_local_group_schedule_desc)) },
            trailingContent = {
                Switch(
                    checked = a.localTools.contains(SCHEDULE_TOOL_ID),
                    onCheckedChange = { onToggleTool(SCHEDULE_TOOL_ID, it) },
                )
            },
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun AgentToolsSectionPreview() {
    MineChatTheme {
        AgentToolsSection(
            assistant = Assistant(id = "a1", name = "默认助手", avatar = "", systemPrompt = "", modelId = "claude-sonnet"),
            onToggleTool = { _, _ -> },
        )
    }
}
