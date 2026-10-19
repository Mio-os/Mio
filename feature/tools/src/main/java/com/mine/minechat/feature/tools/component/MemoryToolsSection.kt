package com.mine.minechat.feature.tools.component

import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.tool.MEMORY_TOOL_ID
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.feature.tools.R

/**
 * 助手·本地工具「记忆」分区（记忆 M1）：单开关行，勾选 = 写 [Assistant.localTools]。
 * 记忆无软引用绑定（不像知识库/工作环境/生图）——作用域运行时自解析
 * （现场卡 = 当前会话，用户记忆 = 全局），故分区无绑定行。浏览编辑入口在设置「记忆」页（feature:memory）。
 */
@Composable
internal fun MemoryToolsSection(
    assistant: Assistant?,
    onToggleTool: (String, Boolean) -> Unit,
) {
    val a = assistant ?: return
    CardGroup(title = { Text(stringResource(R.string.tools_assistant_memory_section)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.tools_assistant_memory_group)) },
            supportingContent = { Text(stringResource(R.string.tools_assistant_memory_group_desc)) },
            trailingContent = {
                Switch(
                    checked = a.localTools.contains(MEMORY_TOOL_ID),
                    onCheckedChange = { onToggleTool(MEMORY_TOOL_ID, it) },
                )
            },
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun MemoryToolsSectionPreview() {
    MineChatTheme {
        MemoryToolsSection(
            assistant = Assistant(id = "a1", name = "默认助手", avatar = "", systemPrompt = "", modelId = "claude-sonnet"),
            onToggleTool = { _, _ -> },
        )
    }
}
