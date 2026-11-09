package com.mine.minechat.feature.tools.component

import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.tool.MEMORY_TOOL_ID
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.tools.R

// 「记忆」分区：记忆工具开关行（勾选 = 聊天中可读写记忆的工具声明）。
// 2026-11-09 v2 退役「自动记忆」开关行（三级闸门整体退役——启停 = 自动化页「记忆沉淀」任务的 Switch；
// 后台沉淀由框架派发，不依赖聊天工具声明，两者独立关系不变）。
@Composable
internal fun MemoryToolsSection(
    config: SessionConfig?,
    onToggleTool: (String, Boolean) -> Unit,
) {
    val c = config ?: return
    CardGroup(title = { Text(stringResource(R.string.tools_assistant_memory_section)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.tools_assistant_memory_group)) },
            supportingContent = { Text(stringResource(R.string.tools_assistant_memory_group_desc)) },
            trailingContent = {
                Switch(
                    checked = c.localTools.contains(MEMORY_TOOL_ID),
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
            config = SessionConfig(localTools = listOf(MEMORY_TOOL_ID)),
            onToggleTool = { _, _ -> },
        )
    }
}
