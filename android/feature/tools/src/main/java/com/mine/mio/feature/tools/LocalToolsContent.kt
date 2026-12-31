package com.mine.mio.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.component.EntityIcon
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.domain.tool.AGENT_TOOL_ID
import com.mine.mio.core.domain.tool.BROWSER_TOOL_ID
import com.mine.mio.core.domain.tool.CONFIG_TOOL_ID
import com.mine.mio.core.domain.tool.CONTEXT_TOOL_ID
import com.mine.mio.core.domain.tool.DEVICE_TOOL_ID
import com.mine.mio.core.domain.tool.GOAL_TOOL_ID
import com.mine.mio.core.domain.tool.GOOGLE_TOOL_ID
import com.mine.mio.core.domain.tool.INTERACTION_TOOL_ID
import com.mine.mio.core.domain.tool.JOB_TOOL_ID
import com.mine.mio.core.domain.tool.KNOWLEDGE_TOOL_ID
import com.mine.mio.core.domain.tool.MEDIA_TOOL_ID
import com.mine.mio.core.domain.tool.MEMORY_TOOL_ID
import com.mine.mio.core.domain.tool.SCHEDULE_TOOL_ID
import com.mine.mio.core.domain.tool.SESSION_TOOL_ID
import com.mine.mio.core.domain.tool.SKILL_TOOL_ID
import com.mine.mio.core.domain.tool.TODO_TOOL_ID
import com.mine.mio.core.domain.tool.TOOL_SEARCH_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.WEB_FETCH_TOOL_ID
import com.mine.mio.core.domain.tool.WEB_SEARCH_TOOL_ID
import com.mine.mio.core.domain.tool.WORKSPACE_TOOL_ID
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing

private val toolBadgeSize = 32.dp
private val toolBadgeIconSize = 18.dp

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
            .padding(top = LocalSettingsTabsTopInset.current, bottom = MaterialTheme.mioBaselines.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m),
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
        leadingContent = { ToolSetLeadingIcon(groupId = groupId) },
        headlineContent = { Text(toolSetDisplayName(groupId)) },
        supportingContent = { toolSetSubtitle(groupId)?.let { Text(it) } },
        trailingContent = {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.ChevronRight),
                contentDescription = null,
                tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
            )
        },
    )
}

@Composable
private fun ToolSetLeadingIcon(groupId: String) {
    val iconKey = toolSetIconKey(groupId)
    if (iconKey != null) {
        val engine = LocalSurfaceEngine.current
        Box(
            modifier = Modifier
                .size(toolBadgeSize)
                .surface(engine.surface(SurfaceSlot.Badge, null), MaterialTheme.mioShapes.avatar),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(iconKey),
                contentDescription = null,
                tint = engine.badgeContentColor(),
                modifier = Modifier.size(toolBadgeIconSize),
            )
        }
    } else {
        EntityIcon(name = toolSetDisplayName(groupId))
    }
}

private fun toolSetIconKey(groupId: String): MioIconKey? = when (groupId) {
    WEB_SEARCH_TOOL_ID -> MioIconKey.Search
    GOOGLE_TOOL_ID -> MioIconKey.ToolGoogle
    WEB_FETCH_TOOL_ID -> MioIconKey.ToolWebFetch
    KNOWLEDGE_TOOL_ID -> MioIconKey.SettingsKnowledge
    WORKSPACE_TOOL_ID -> MioIconKey.SettingsContainer
    MEDIA_TOOL_ID -> MioIconKey.HomeCreation
    MEMORY_TOOL_ID -> MioIconKey.SettingsMemory
    SKILL_TOOL_ID -> MioIconKey.SettingsSkill
    AGENT_TOOL_ID -> MioIconKey.AiAgent
    SESSION_TOOL_ID -> MioIconKey.ChatText
    CONTEXT_TOOL_ID -> MioIconKey.Info
    JOB_TOOL_ID -> MioIconKey.ChatTask
    INTERACTION_TOOL_ID -> MioIconKey.AppearanceUi
    GOAL_TOOL_ID -> MioIconKey.ToolGoal
    TODO_TOOL_ID -> MioIconKey.ToolTodo
    SCHEDULE_TOOL_ID -> MioIconKey.ToolSchedule
    TOOL_SEARCH_TOOL_ID -> MioIconKey.History
    DEVICE_TOOL_ID -> MioIconKey.ToolDevice
    BROWSER_TOOL_ID -> MioIconKey.ToolBrowser
    CONFIG_TOOL_ID -> MioIconKey.SettingsConfig
    else -> null
}

@Preview(showBackground = true)
@Composable
private fun LocalToolsContentPreview() {
    MioTheme {
        LocalToolsContent(
            toolSets = listOf(
                ToolSet(id = WEB_FETCH_TOOL_ID, tools = listOf(previewLocalTool("web_fetch", "抓取网页正文"))),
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
