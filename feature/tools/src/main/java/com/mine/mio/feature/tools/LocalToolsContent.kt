package com.mine.mio.feature.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.component.EntityIcon
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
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
import com.mine.mio.core.domain.tool.READ_IMAGE_TOOL_ID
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
            IconButton(onClick = {}) {
                Icon(imageVector = AppIcons.More_Vertical, contentDescription = null)
            }
        },
    )
}

@Composable
private fun ToolSetLeadingIcon(groupId: String) {
    val vector = toolSetVectorIcon(groupId)
    if (vector != null) {
        Box(
            modifier = Modifier
                .size(toolBadgeSize)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = vector,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(toolBadgeIconSize),
            )
        }
    } else {
        EntityIcon(name = toolSetDisplayName(groupId))
    }
}

private fun toolSetVectorIcon(groupId: String): ImageVector? = when (groupId) {
    WEB_SEARCH_TOOL_ID -> AppIcons.Search
    VERCEL_GATEWAY_TOOL_ID -> AppIcons.Tool_Vercel
    MOEGIRL_TOOL_ID -> AppIcons.Tool_Moegirl
    GOOGLE_TOOL_ID -> AppIcons.Tool_Google
    HANIME_TOOL_ID -> AppIcons.Tool_Hanime
    WEBGRAB_TOOL_ID -> AppIcons.Tool_WebGrab
    KNOWLEDGE_TOOL_ID -> AppIcons.Settings_Knowledge
    WORKENV_TOOL_ID -> AppIcons.Settings_WorkEnv
    IMAGE_TOOL_ID -> AppIcons.Composer_Image
    ADVANCED_IMAGE_TOOL_ID -> AppIcons.Home_Generation
    READ_IMAGE_TOOL_ID -> AppIcons.Settings_Render
    VIDEO_TOOL_ID -> AppIcons.Tool_Video
    MEMORY_TOOL_ID -> AppIcons.Settings_Memory
    SKILL_TOOL_ID -> AppIcons.Settings_Skill
    AGENT_TOOL_ID -> AppIcons.Agent
    SESSION_TOOL_ID -> AppIcons.Chat_Text
    CONTEXT_VIEW_TOOL_ID -> AppIcons.Workenv_Info
    JOB_TOOL_ID -> AppIcons.Chat_Task
    INTERACTION_TOOL_ID -> AppIcons.Settings_Ui
    GOAL_TOOL_ID -> AppIcons.Tool_Goal
    TODO_TOOL_ID -> AppIcons.Tool_Todo
    SCHEDULE_TOOL_ID -> AppIcons.Tool_Schedule
    SEARCH_TOOL_ID -> AppIcons.History
    DEVICE_TOOL_ID -> AppIcons.Tool_Device
    BROWSER_TOOL_ID -> AppIcons.Tool_Browser
    APP_CONFIG_TOOL_ID -> AppIcons.Settings_Config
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
