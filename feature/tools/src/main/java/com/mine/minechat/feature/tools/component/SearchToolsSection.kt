package com.mine.minechat.feature.tools.component

import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.CardGroupScope
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.tools.local.HANIME_TOOL_ID
import com.mine.minechat.core.tools.local.MOEGIRL_TOOL_ID
import com.mine.minechat.core.tools.local.webgrab.WEBGRAB_TOOL_ID
import com.mine.minechat.feature.tools.R

// 「搜索」分区：工具搜索恒驻说明行 + 萌娘百科 / Hanime1 / 网页抓取三开关（勾选 = 组 id 写进 config.localTools）。
// search_tools 是揭示通道本身，恒驻进每次请求、不设开关；三组无绑定行，勾上即可用。
@Composable
internal fun SearchToolsSection(
    config: SessionConfig?,
    onToggleTool: (String, Boolean) -> Unit,
) {
    val c = config ?: return
    // CardGroup 的 content lambda 不是 @Composable 上下文 ⇒ 文案先在此处解析好再传进去
    val search = stringResource(R.string.tools_local_group_search)
    val searchDesc = stringResource(R.string.tools_local_group_search_builtin)
    val moegirl = stringResource(R.string.tools_local_group_moegirl)
    val moegirlDesc = stringResource(R.string.tools_local_group_moegirl_desc)
    val hanime = stringResource(R.string.tools_local_group_hanime)
    val hanimeDesc = stringResource(R.string.tools_local_group_hanime_desc)
    val webGrab = stringResource(R.string.tools_local_group_webgrab)
    val webGrabDesc = stringResource(R.string.tools_local_group_webgrab_desc)
    CardGroup(title = { Text(stringResource(R.string.tools_local_section_search)) }) {
        item(
            headlineContent = { Text(search) },
            supportingContent = { Text(searchDesc) },
            trailingContent = {
                Switch(checked = true, onCheckedChange = null)
            },
        )
        toggleRow(MOEGIRL_TOOL_ID, moegirl, moegirlDesc, c, onToggleTool)
        toggleRow(HANIME_TOOL_ID, hanime, hanimeDesc, c, onToggleTool)
        toggleRow(WEBGRAB_TOOL_ID, webGrab, webGrabDesc, c, onToggleTool)
    }
}

// 一行开关（名称 + 副标题 + 勾选态），文案由调用方解析后传入。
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
private fun SearchToolsSectionPreview() {
    MineChatTheme {
        SearchToolsSection(
            config = SessionConfig(localTools = listOf(MOEGIRL_TOOL_ID, WEBGRAB_TOOL_ID)),
            onToggleTool = { _, _ -> },
        )
    }
}
