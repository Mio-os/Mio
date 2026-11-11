package com.mine.minechat.feature.tools.component

import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.tool.MOBILE_TOOL_ID
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.tools.R

// 「Mobile use」分区：手机自动化操控工具组开关行（助手页/会话页/任务工具页三处共用体）。
// 勾选 = mobile_* 十一件进上下文；无障碍服务本身的状态引导在 Mobile use 设置页（详情右上角）。
@Composable
internal fun MobileToolsSection(
    config: SessionConfig?,
    onToggleTool: (String, Boolean) -> Unit,
) {
    val c = config ?: return
    CardGroup(title = { Text(stringResource(R.string.tools_local_section_mobile)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.tools_local_group_mobile)) },
            supportingContent = { Text(stringResource(R.string.tools_local_group_mobile_desc)) },
            trailingContent = {
                Switch(
                    checked = c.localTools.contains(MOBILE_TOOL_ID),
                    onCheckedChange = { onToggleTool(MOBILE_TOOL_ID, it) },
                )
            },
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun MobileToolsSectionPreview() {
    MineChatTheme {
        MobileToolsSection(
            config = SessionConfig(localTools = listOf(MOBILE_TOOL_ID)),
            onToggleTool = { _, _ -> },
        )
    }
}
