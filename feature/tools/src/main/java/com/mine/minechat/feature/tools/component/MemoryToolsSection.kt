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

/**
 * 「记忆」分区（记忆 M1）：单开关行，勾选 = 写 `config.localTools`（#54 参数化：数据面 = [SessionConfig]——
 * 助手页喂出厂合成、会话页喂本会话快照，组件不认识数据从哪来）。
 * 记忆无软引用绑定（不像知识库/工作环境/生图）——作用域运行时自解析
 * （现场卡 = 当前会话，用户记忆 = 全局），故分区无绑定行。浏览编辑入口在设置「记忆」页（feature:memory）。
 */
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
