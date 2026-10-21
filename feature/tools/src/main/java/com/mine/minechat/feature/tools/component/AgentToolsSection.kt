package com.mine.minechat.feature.tools.component

import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.tool.AGENT_TOOL_ID
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.feature.tools.R

/**
 * 助手·本地工具「子代理」分区（任务代理底座 D14）：单开关行，勾选 = 把 agent 组写进 [Assistant.localTools]。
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
