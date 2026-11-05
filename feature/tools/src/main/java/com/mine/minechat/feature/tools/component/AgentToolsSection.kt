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

// 「Agent」分区：agent / todo / schedule / goal 四组开关，勾选 = 组 id 写进 config.localTools。
// 各组独立开关；无软引用绑定（子代理模型运行时自解析），故分区无绑定行。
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
