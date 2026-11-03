package com.mine.minechat.feature.tools.component

import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.tool.AGENT_TOOL_ID
import com.mine.minechat.core.domain.tool.GOAL_TOOL_ID
import com.mine.minechat.core.domain.tool.SCHEDULE_TOOL_ID
import com.mine.minechat.core.domain.tool.TODO_TOOL_ID
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.tools.R

/**
 * 「Agent」分区：
 * 四开关行——agent 组（派发子代理 / 续聊）/ todo 组（任务清单）/ schedule 组（定时唤醒）/
 * goal 组（目标：自主推进，P5 引擎侧早已落地、2026-11-03 补上这行暴露面——此前 UI 无途径勾选该组），
 * 勾选 = 把对应组 id 写进 `config.localTools`（#54 参数化：数据面 = [SessionConfig]——助手页喂
 * 出厂合成、会话页喂本会话快照）。各组仍是独立开关，只是 UI 归一个分区。
 * 无软引用绑定——子代理模型 = 会话当前模型回退助手默认（运行时自解析），故分区无绑定行。
 */
@Composable
internal fun AgentToolsSection(
    config: SessionConfig?,
    onToggleTool: (String, Boolean) -> Unit,
) {
    val c = config ?: return
    CardGroup(title = { Text(stringResource(R.string.tools_assistant_agent_section)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.tools_assistant_agent_group)) },
            supportingContent = { Text(stringResource(R.string.tools_assistant_agent_group_desc)) },
            trailingContent = {
                Switch(
                    checked = c.localTools.contains(AGENT_TOOL_ID),
                    onCheckedChange = { onToggleTool(AGENT_TOOL_ID, it) },
                )
            },
        )
        item(
            headlineContent = { Text(stringResource(R.string.tools_local_group_todo)) },
            supportingContent = { Text(stringResource(R.string.tools_local_group_todo_desc)) },
            trailingContent = {
                Switch(
                    checked = c.localTools.contains(TODO_TOOL_ID),
                    onCheckedChange = { onToggleTool(TODO_TOOL_ID, it) },
                )
            },
        )
        item(
            headlineContent = { Text(stringResource(R.string.tools_local_group_schedule)) },
            supportingContent = { Text(stringResource(R.string.tools_local_group_schedule_desc)) },
            trailingContent = {
                Switch(
                    checked = c.localTools.contains(SCHEDULE_TOOL_ID),
                    onCheckedChange = { onToggleTool(SCHEDULE_TOOL_ID, it) },
                )
            },
        )
        item(
            headlineContent = { Text(stringResource(R.string.tools_local_group_goal)) },
            supportingContent = { Text(stringResource(R.string.tools_local_group_goal_desc)) },
            trailingContent = {
                Switch(
                    checked = c.localTools.contains(GOAL_TOOL_ID),
                    onCheckedChange = { onToggleTool(GOAL_TOOL_ID, it) },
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
            config = SessionConfig(localTools = listOf(AGENT_TOOL_ID)),
            onToggleTool = { _, _ -> },
        )
    }
}
