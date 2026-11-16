package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.tool.AGENT_TOOL_ID
import com.mine.minechat.core.domain.tool.KNOWLEDGE_TOOL_ID
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.feature.tools.component.AppConfigToolsSection
import com.mine.minechat.feature.tools.component.ImageToolsSection
import com.mine.minechat.feature.tools.component.MemoryToolsSection
import com.mine.minechat.feature.tools.component.MobileToolsSection
import com.mine.minechat.feature.tools.component.SkillToolsSection
import com.mine.minechat.feature.tools.component.WorkEnvToolsSection

@Composable
internal fun ToolToggleSections(
    config: SessionConfig?,
    onToggleTool: (String, Boolean) -> Unit,
    knowledgeBases: List<KnowledgeBase> = emptyList(),
    workEnvs: List<WorkEnv> = emptyList(),
    imageModels: List<ModelInfo> = emptyList(),
    onBindKnowledgeClick: (() -> Unit)? = null,
    onBindWorkEnvClick: (() -> Unit)? = null,
    onBindImageModelClick: (() -> Unit)? = null,
    onWorkDirectoryClick: (() -> Unit)? = null,
    onProjectSourcesClick: (() -> Unit)? = null,
    showAppConfig: Boolean = true,
) {
    val current = config ?: return
    LocalToolSection.entries.forEach { section ->
        when (section) {
            LocalToolSection.SEARCH, LocalToolSection.AGENT -> ToolGroupSwitches(section, current, onToggleTool)
            LocalToolSection.KNOWLEDGE -> KnowledgeToolsSection(current, knowledgeBases, onToggleTool, onBindKnowledgeClick)
            LocalToolSection.WORKENV -> WorkEnvToolsSection(
                config = current,
                workEnvs = workEnvs,
                onToggleTool = onToggleTool,
                onBindWorkEnvClick = onBindWorkEnvClick,
                onWorkDirectoryClick = onWorkDirectoryClick,
                onProjectSourcesClick = onProjectSourcesClick,
            )
            LocalToolSection.IMAGE -> ImageToolsSection(current, imageModels, onToggleTool, onBindImageModelClick)
            LocalToolSection.MEMORY -> MemoryToolsSection(current, onToggleTool)
            LocalToolSection.SKILL -> SkillToolsSection(current, onToggleTool)
            LocalToolSection.MOBILE -> MobileToolsSection(current, onToggleTool)
            LocalToolSection.APP_CONFIG -> if (showAppConfig) AppConfigToolsSection(current, onToggleTool)
        }
    }
}

@Composable
private fun ToolGroupSwitches(
    section: LocalToolSection,
    config: SessionConfig,
    onToggleTool: (String, Boolean) -> Unit,
) {
    val rows = section.groupIds.map { groupId ->
        if (groupId == AGENT_TOOL_ID) {
            stringResource(R.string.tools_assistant_agent_group) to stringResource(R.string.tools_assistant_agent_group_desc)
        } else {
            toolSetDisplayName(groupId) to toolSetSubtitle(groupId)
        }
    }
    CardGroup(title = { Text(stringResource(section.title)) }) {
        section.groupIds.forEachIndexed { index, groupId ->
            val (name, description) = rows[index]
            item(
                headlineContent = { Text(name) },
                supportingContent = { description?.let { Text(it) } },
                trailingContent = {
                    Switch(
                        checked = groupId in config.localTools,
                        onCheckedChange = { onToggleTool(groupId, it) },
                    )
                },
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ToolToggleSectionsPreview() {
    MineChatTheme {
        Column {
            ToolToggleSections(
                config = SessionConfig(localTools = listOf(AGENT_TOOL_ID)),
                onToggleTool = { _, _ -> },
            )
        }
    }
}

// 知识分区：RAG 搜索开关 + 绑定知识库行；助手页与会话页共用。
// onBindKnowledgeClick null = 不渲染绑定行（任务工具体：任务无知识库存储位，跟锚走）。
@Composable
private fun KnowledgeToolsSection(
    config: SessionConfig,
    knowledgeBases: List<KnowledgeBase>,
    onToggleTool: (String, Boolean) -> Unit,
    onBindKnowledgeClick: (() -> Unit)?,
) {
    val boundName = knowledgeBases.find { it.id == config.knowledgeBaseId }?.name
    CardGroup(title = { Text(stringResource(R.string.tools_assistant_knowledge_section)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.tools_assistant_knowledge_group)) },
            supportingContent = { Text(stringResource(R.string.tools_assistant_knowledge_group_desc)) },
            trailingContent = {
                Switch(
                    checked = config.localTools.contains(KNOWLEDGE_TOOL_ID),
                    onCheckedChange = { onToggleTool(KNOWLEDGE_TOOL_ID, it) },
                )
            },
        )
        if (onBindKnowledgeClick != null) {
            item(
                onClick = onBindKnowledgeClick,
                headlineContent = { Text(stringResource(R.string.tools_assistant_knowledge_bind)) },
                supportingContent = {
                    Text(boundName ?: stringResource(R.string.tools_assistant_knowledge_bind_none))
                },
                trailingContent = {
                    Icon(
                        imageVector = AppIcons.Chevron_Right,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.outline,
                    )
                },
            )
        }
    }
}
