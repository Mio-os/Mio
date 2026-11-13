package com.mine.minechat.feature.tools.component

import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.tool.APP_CONFIG_TOOL_ID
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.tools.R

// 「配置管理」分区（appconfig）：AI 管理助手/预设/世界书/正则 的写口组。
// 口径 = 工具直调与 UI 同一套 repository 写口；开组 = 把本组 id 写进 config.localTools（默认关）。
@Composable
internal fun AppConfigToolsSection(
    config: SessionConfig?,
    onToggleTool: (String, Boolean) -> Unit,
) {
    val c = config ?: return
    val name = stringResource(R.string.tools_local_group_appconfig)
    val desc = stringResource(R.string.tools_local_group_appconfig_desc)
    CardGroup(title = { Text(stringResource(R.string.tools_local_section_appconfig)) }) {
        item(
            headlineContent = { Text(name) },
            supportingContent = { Text(desc) },
            trailingContent = {
                Switch(
                    checked = c.localTools.contains(APP_CONFIG_TOOL_ID),
                    onCheckedChange = { onToggleTool(APP_CONFIG_TOOL_ID, it) },
                )
            },
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun AppConfigToolsSectionPreview() {
    MineChatTheme {
        AppConfigToolsSection(config = SessionConfig(localTools = listOf(APP_CONFIG_TOOL_ID)), onToggleTool = { _, _ -> })
    }
}