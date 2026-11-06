package com.mine.minechat.feature.tools.component

import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.CardGroupScope
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.tool.AGENT_TOOL_ID
import com.mine.minechat.core.domain.tool.GOAL_TOOL_ID
import com.mine.minechat.core.domain.tool.INTERACTION_TOOL_ID
import com.mine.minechat.core.domain.tool.JOB_TOOL_ID
import com.mine.minechat.core.domain.tool.SCHEDULE_TOOL_ID
import com.mine.minechat.core.domain.tool.SEARCH_TOOL_ID
import com.mine.minechat.core.domain.tool.SESSION_TOOL_ID
import com.mine.minechat.core.domain.tool.TODO_TOOL_ID
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.tools.R

// 「Agent」分区：8 组开关（子代理 / 目标 / 任务清单 / 定时 / 会话检索 / 提问交付 / 作业 / 工具搜索），
// 勾选 = 组 id 写进 config.localTools；各组独立开关，默认全关。
@Composable
internal fun AgentToolsSection(
    config: SessionConfig?,
    onToggleTool: (String, Boolean) -> Unit,
) {
    val c = config ?: return
    // CardGroup 的 content lambda 不是 @Composable 上下文 ⇒ 文案先在此处解析好再传进去
    val agentName = stringResource(R.string.tools_assistant_agent_group)
    val agentDesc = stringResource(R.string.tools_assistant_agent_group_desc)
    val goalName = stringResource(R.string.tools_local_group_goal)
    val goalDesc = stringResource(R.string.tools_local_group_goal_desc)
    val todoName = stringResource(R.string.tools_local_group_todo)
    val todoDesc = stringResource(R.string.tools_local_group_todo_desc)
    val scheduleName = stringResource(R.string.tools_local_group_schedule)
    val scheduleDesc = stringResource(R.string.tools_local_group_schedule_desc)
    val sessionName = stringResource(R.string.tools_local_group_session)
    val sessionDesc = stringResource(R.string.tools_local_group_session_desc)
    val interactionName = stringResource(R.string.tools_local_group_interaction)
    val interactionDesc = stringResource(R.string.tools_local_group_interaction_desc)
    val jobName = stringResource(R.string.tools_local_group_job)
    val jobDesc = stringResource(R.string.tools_local_group_job_desc)
    val searchName = stringResource(R.string.tools_local_group_search)
    val searchDesc = stringResource(R.string.tools_local_group_search_desc)
    CardGroup(title = { Text(stringResource(R.string.tools_assistant_agent_section)) }) {
        toggleRow(AGENT_TOOL_ID, agentName, agentDesc, c, onToggleTool)
        toggleRow(GOAL_TOOL_ID, goalName, goalDesc, c, onToggleTool)
        toggleRow(TODO_TOOL_ID, todoName, todoDesc, c, onToggleTool)
        toggleRow(SCHEDULE_TOOL_ID, scheduleName, scheduleDesc, c, onToggleTool)
        toggleRow(SESSION_TOOL_ID, sessionName, sessionDesc, c, onToggleTool)
        toggleRow(INTERACTION_TOOL_ID, interactionName, interactionDesc, c, onToggleTool)
        toggleRow(JOB_TOOL_ID, jobName, jobDesc, c, onToggleTool)
        toggleRow(SEARCH_TOOL_ID, searchName, searchDesc, c, onToggleTool)
    }
}

// 一行开关（组 id + 已解析文案），勾选 = 组 id 进 localTools。
private fun CardGroupScope.toggleRow(
    groupId: String,
    name: String,
    description: String,
    config: SessionConfig,
    onToggleTool: (String, Boolean) -> Unit,
) {
    item(
        headlineContent = { Text(name) },
        supportingContent = { Text(description) },
        trailingContent = {
            Switch(
                checked = config.localTools.contains(groupId),
                onCheckedChange = { onToggleTool(groupId, it) },
            )
        },
    )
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