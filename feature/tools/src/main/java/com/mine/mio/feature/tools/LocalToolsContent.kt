package com.mine.mio.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.component.EntityIcon
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.tool.GOOGLE_TOOL_ID
import com.mine.mio.core.domain.tool.MOEGIRL_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.WEB_SEARCH_TOOL_ID
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject

// 本地工具内容体：供 ToolsHubScreen「本地工具」页签消费，按工具类型分组展示。
@Composable
internal fun LocalToolsContent(
    toolSets: List<ToolSet>,
    onToolSetClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = LocalSettingsTabsTopInset.current, bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        val availableGroups = toolSets.mapTo(mutableSetOf()) { it.id }
        availableGroups.add(WEB_SEARCH_TOOL_ID)
        LocalToolSection.entries.forEach { section ->
            ToolSetGroup(
                title = stringResource(section.title),
                groupIds = section.groupIds.filter { it in availableGroups },
                onToolSetClick = onToolSetClick,
            )
        }
    }
}

@Composable
private fun ToolSetGroup(title: String, groupIds: List<String>, onToolSetClick: (String) -> Unit) {
    if (groupIds.isEmpty()) return
    CardGroup(title = { Text(title) }) {
        groupIds.forEach { groupId -> toolSetItem(groupId, onToolSetClick) }
    }
}

private fun CardGroupScope.toolSetItem(groupId: String, onClick: (String) -> Unit) {
    item(
        onClick = { onClick(groupId) },
        leadingContent = { EntityIcon(name = toolSetDisplayName(groupId)) },
        headlineContent = { Text(toolSetDisplayName(groupId)) },
        supportingContent = { toolSetSubtitle(groupId)?.let { Text(it) } },
        trailingContent = {
            IconButton(onClick = {}) {
                Icon(imageVector = AppIcons.More_Vertical, contentDescription = null)
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun LocalToolsContentPreview() {
    MioTheme {
        LocalToolsContent(
            toolSets = listOf(
                ToolSet(id = MOEGIRL_TOOL_ID, tools = listOf(previewLocalTool("moegirl_search", "搜索萌娘百科条目"))),
                ToolSet(id = GOOGLE_TOOL_ID, tools = listOf(previewLocalTool("google_search", "谷歌网页搜索"))),
            ),
            onToolSetClick = {},
        )
    }
}

internal fun previewLocalTool(name: String, description: String): Tool = object : Tool {
    override val definition = ToolDefinition(
        name = name,
        description = description,
        inputSchema = buildJsonObject { },
        source = ToolSource.LOCAL,
    )

    override suspend fun invoke(
        arguments: JsonObject,
        call: com.mine.mio.core.domain.tool.ToolCallContext,
    ): ToolResultContent = ToolResultContent("")
}
