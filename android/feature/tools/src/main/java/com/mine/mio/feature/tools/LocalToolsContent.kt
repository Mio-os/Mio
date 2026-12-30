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
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.domain.tool.ADVANCED_IMAGE_TOOL_ID
import com.mine.mio.core.domain.tool.AGENT_TOOL_ID
import com.mine.mio.core.domain.tool.APP_CONFIG_TOOL_ID
import com.mine.mio.core.domain.tool.BROWSER_TOOL_ID
import com.mine.mio.core.domain.tool.CONTEXT_VIEW_TOOL_ID
import com.mine.mio.core.domain.tool.DEVICE_TOOL_ID
import com.mine.mio.core.domain.tool.GOAL_TOOL_ID
import com.mine.mio.core.domain.tool.GOOGLE_TOOL_ID
import com.mine.mio.core.domain.tool.HANIME_TOOL_ID
import com.mine.mio.core.domain.tool.IMAGE_TOOL_ID
import com.mine.mio.core.domain.tool.INTERACTION_TOOL_ID
import com.mine.mio.core.domain.tool.JOB_TOOL_ID
import com.mine.mio.core.domain.tool.KNOWLEDGE_TOOL_ID
import com.mine.mio.core.domain.tool.MEMORY_TOOL_ID
import com.mine.mio.core.domain.tool.MOEGIRL_TOOL_ID
import com.mine.mio.core.domain.tool.SCHEDULE_TOOL_ID
import com.mine.mio.core.domain.tool.SEARCH_TOOL_ID
import com.mine.mio.core.domain.tool.SESSION_TOOL_ID
import com.mine.mio.core.domain.tool.SKILL_TOOL_ID
import com.mine.mio.core.domain.tool.TODO_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.VERCEL_GATEWAY_TOOL_ID
import com.mine.mio.core.domain.tool.VIDEO_TOOL_ID
import com.mine.mio.core.domain.tool.WEBGRAB_TOOL_ID
import com.mine.mio.core.domain.tool.WEB_SEARCH_TOOL_ID
import com.mine.mio.core.domain.tool.WORKENV_TOOL_ID
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject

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
    VERCEL_GATEWAY_TOOL_ID -> MioIconKey.ToolVercel
    MOEGIRL_TOOL_ID -> MioIconKey.ToolMoegirl
    GOOGLE_TOOL_ID -> MioIconKey.ToolGoogle
    HANIME_TOOL_ID -> MioIconKey.ToolHanime
    WEBGRAB_TOOL_ID -> MioIconKey.ToolWebGrab
    KNOWLEDGE_TOOL_ID -> MioIconKey.SettingsKnowledge
    WORKENV_TOOL_ID -> MioIconKey.SettingsWorkEnv
    IMAGE_TOOL_ID -> MioIconKey.AttachImage
    ADVANCED_IMAGE_TOOL_ID -> MioIconKey.HomeCreation
    VIDEO_TOOL_ID -> MioIconKey.ToolVideo
    MEMORY_TOOL_ID -> MioIconKey.SettingsMemory
    SKILL_TOOL_ID -> MioIconKey.SettingsSkill
    AGENT_TOOL_ID -> MioIconKey.AiAgent
    SESSION_TOOL_ID -> MioIconKey.ChatText
    CONTEXT_VIEW_TOOL_ID -> MioIconKey.Info
    JOB_TOOL_ID -> MioIconKey.ChatTask
    INTERACTION_TOOL_ID -> MioIconKey.AppearanceUi
    GOAL_TOOL_ID -> MioIconKey.ToolGoal
    TODO_TOOL_ID -> MioIconKey.ToolTodo
    SCHEDULE_TOOL_ID -> MioIconKey.ToolSchedule
    SEARCH_TOOL_ID -> MioIconKey.History
    DEVICE_TOOL_ID -> MioIconKey.ToolDevice
    BROWSER_TOOL_ID -> MioIconKey.ToolBrowser
    APP_CONFIG_TOOL_ID -> MioIconKey.SettingsConfig
    else -> null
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
