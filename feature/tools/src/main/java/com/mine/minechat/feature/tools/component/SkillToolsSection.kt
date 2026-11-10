package com.mine.minechat.feature.tools.component

import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.tool.SKILL_TOOL_ID
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.tools.R

// 「技能」分区（#72 M6 配置面补齐）：skill 组开关行（勾选 = skill/skill_list 常驻进上下文；
// 不勾 = 沉池靠 search_tools 揭示）。会话/助手/任务三个工具配置体共用。
@Composable
internal fun SkillToolsSection(
    config: SessionConfig?,
    onToggleTool: (String, Boolean) -> Unit,
) {
    val c = config ?: return
    CardGroup(title = { Text(stringResource(R.string.tools_assistant_skill_section)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.tools_assistant_skill_group)) },
            supportingContent = { Text(stringResource(R.string.tools_assistant_skill_group_desc)) },
            trailingContent = {
                Switch(
                    checked = c.localTools.contains(SKILL_TOOL_ID),
                    onCheckedChange = { onToggleTool(SKILL_TOOL_ID, it) },
                )
            },
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun SkillToolsSectionPreview() {
    MineChatTheme {
        SkillToolsSection(
            config = SessionConfig(localTools = listOf(SKILL_TOOL_ID)),
            onToggleTool = { _, _ -> },
        )
    }
}
