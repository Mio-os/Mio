package com.mine.minechat.feature.tools.component

import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.CardGroupScope
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.tool.HANIME_TOOL_ID
import com.mine.minechat.core.domain.tool.GOOGLE_TOOL_ID
import com.mine.minechat.core.domain.tool.DISABLE_WEB_SEARCH_ID
import com.mine.minechat.core.domain.tool.WEB_SEARCH_TOOL_ID
import com.mine.minechat.core.domain.tool.NATIVE_WEB_SEARCH_ID
import com.mine.minechat.core.domain.tool.MOEGIRL_TOOL_ID
import com.mine.minechat.core.domain.tool.WEBGRAB_TOOL_ID
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.WebSearchEngine
import com.mine.minechat.core.domain.tool.DEFAULT_WEB_SEARCH_ENGINE_GROUP
import com.mine.minechat.core.domain.tool.configuredWebSearchEngine
import com.mine.minechat.core.domain.tool.webSearchEngineGroup
import com.mine.minechat.feature.tools.R

// 「搜索」分区：萌娘百科 / 谷歌搜索 / Hanime1 / 网页抓取四组独立开关（勾选 = 组 id 写进 config.localTools）。
// 工具搜索（search_tools）已移入 Agent 分区（可被关闭 = 模型失去揭示通道）。
@Composable
internal fun SearchToolsSection(
    config: SessionConfig?,
    onToggleTool: (String, Boolean) -> Unit,
) {
    val c = config ?: return
    val engine = c.localTools.configuredWebSearchEngine()
    val engineTitle = stringResource(R.string.tools_web_search_engine)
    val defaultLabel = stringResource(R.string.tools_web_search_engine_default)
    val disableLabel = stringResource(R.string.tools_web_search_disable)
    val disableDesc = stringResource(R.string.tools_web_search_disable_desc)
    var showEnginePicker by remember { mutableStateOf(false) }
    val moegirl = stringResource(R.string.tools_local_group_moegirl)
    val moegirlDesc = stringResource(R.string.tools_local_group_moegirl_desc)
    val google = stringResource(R.string.tools_local_group_google)
    val googleDesc = stringResource(R.string.tools_local_group_google_desc)
    val hanime = stringResource(R.string.tools_local_group_hanime)
    val hanimeDesc = stringResource(R.string.tools_local_group_hanime_desc)
    val webGrab = stringResource(R.string.tools_local_group_webgrab)
    val webGrabDesc = stringResource(R.string.tools_local_group_webgrab_desc)
    val search = stringResource(R.string.tools_web_search)
    val searchDesc = stringResource(R.string.tools_web_search_desc)
    val native = stringResource(R.string.tools_native_search)
    val nativeDesc = stringResource(R.string.tools_native_search_desc)
    CardGroup(title = { Text(stringResource(R.string.tools_local_section_search)) }) {
        toggleRow(NATIVE_WEB_SEARCH_ID, native, nativeDesc, c, onToggleTool)
        toggleRow(
            DISABLE_WEB_SEARCH_ID, disableLabel, disableDesc, c, onToggleTool,
        )
        toggleRow(WEB_SEARCH_TOOL_ID, search, searchDesc, c, onToggleTool)
        item(
            headlineContent = { Text(engineTitle) },
            supportingContent = { Text(engine?.label ?: defaultLabel) },
            onClick = { showEnginePicker = true },
        )
        toggleRow(MOEGIRL_TOOL_ID, moegirl, moegirlDesc, c, onToggleTool)
        toggleRow(GOOGLE_TOOL_ID, google, googleDesc, c, onToggleTool)
        toggleRow(HANIME_TOOL_ID, hanime, hanimeDesc, c, onToggleTool)
        toggleRow(WEBGRAB_TOOL_ID, webGrab, webGrabDesc, c, onToggleTool)
    }
    if (showEnginePicker) {
        SingleOptionPickerDialog(
            title = engineTitle,
            options = listOf(OptionPickerItem(DEFAULT_WEB_SEARCH_ENGINE_GROUP, defaultLabel)) +
                WebSearchEngine.entries.map { OptionPickerItem(webSearchEngineGroup(it), it.label) },
            selectedId = engine?.let(::webSearchEngineGroup) ?: DEFAULT_WEB_SEARCH_ENGINE_GROUP,
            onSelect = { onToggleTool(it, true) },
            onDismiss = { showEnginePicker = false },
        )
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