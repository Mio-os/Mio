package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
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
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.settingsEntryItem
import com.mine.minechat.core.designsystem.component.CardGroupScope
import com.mine.minechat.core.designsystem.component.EntityIcon
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.tool.AGENT_TOOL_ID
import com.mine.minechat.core.domain.tool.APP_CONFIG_TOOL_ID
import com.mine.minechat.core.domain.tool.SESSION_TOOL_ID
import com.mine.minechat.core.domain.tool.INTERACTION_TOOL_ID
import com.mine.minechat.core.domain.tool.JOB_TOOL_ID
import com.mine.minechat.core.domain.tool.GOAL_TOOL_ID
import com.mine.minechat.core.domain.tool.IMAGE_TOOL_ID
import com.mine.minechat.core.domain.tool.KNOWLEDGE_TOOL_ID
import com.mine.minechat.core.domain.tool.MEMORY_TOOL_ID
import com.mine.minechat.core.domain.tool.MOBILE_TOOL_ID
import com.mine.minechat.core.domain.tool.SCHEDULE_TOOL_ID
import com.mine.minechat.core.domain.tool.SEARCH_TOOL_ID
import com.mine.minechat.core.domain.tool.SKILL_TOOL_ID
import com.mine.minechat.core.domain.tool.TODO_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.WORKENV_TOOL_ID
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import com.mine.minechat.core.domain.tool.HANIME_TOOL_ID
import com.mine.minechat.core.domain.tool.GOOGLE_TOOL_ID
import com.mine.minechat.core.domain.tool.WEB_SEARCH_TOOL_ID
import com.mine.minechat.core.domain.tool.MOEGIRL_TOOL_ID
import com.mine.minechat.core.domain.tool.WEBGRAB_TOOL_ID
import com.mine.minechat.feature.tools.R
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import org.koin.androidx.compose.koinViewModel

// 本地工具列表页：按「工具类型」分区，分区 = CardGroup 气泡，点行进详情。
@Composable
fun LocalToolsScreen(
    viewModel: LocalToolsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onToolSetClick: (String) -> Unit = {},
) {
    LocalToolsScreenContent(toolSets = viewModel.toolSets, onBack = onBack, onToolSetClick = onToolSetClick)
}

@Composable
private fun LocalToolsScreenContent(
    toolSets: List<ToolSet>,
    onBack: () -> Unit,
    onToolSetClick: (String) -> Unit,
) {
    SettingsPage(title = stringResource(R.string.tools_local_title), onBack = onBack) {
        LocalToolsBody(toolSets = toolSets, onToolSetClick = onToolSetClick)
    }
}

// 本地工具内容体（无骨架）：供 ToolsHubScreen 页签与独立页共用，自带纵向滚动。
@Composable
internal fun LocalToolsContent(
    toolSets: List<ToolSet>,
    onToolSetClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    onSkillClick: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        onSkillClick?.let { openSkills ->
            CardGroup {
                settingsEntryItem(
                    onClick = openSkills,
                    icon = AppIcons.Settings_Skill,
                    headlineRes = R.string.tools_skill_manager,
                    supportingRes = R.string.tools_skill_manager_desc,
                )
            }
        }
        LocalToolsBody(toolSets = toolSets, onToolSetClick = onToolSetClick)
    }
}

// 工具集分区本体（骨架无关）。
@Composable
private fun ColumnScope.LocalToolsBody(
    toolSets: List<ToolSet>,
    onToolSetClick: (String) -> Unit,
) {
        // 分区「搜索」：萌娘百科 + 谷歌搜索 + Hanime1 + 网页抓取（四组独立开关，白名单过滤）
        ToolSetGroup(
            title = stringResource(R.string.tools_local_section_search),
            toolSets = listOf(ToolSet(WEB_SEARCH_TOOL_ID, emptyList())) + toolSets.filter {
                it.id == MOEGIRL_TOOL_ID || it.id == GOOGLE_TOOL_ID || it.id == HANIME_TOOL_ID || it.id == WEBGRAB_TOOL_ID
            },
            onToolSetClick = onToolSetClick,
        )
        // 分区「知识」：本地知识库检索（RAG 搜索，工具集来自 core:knowledge 的 knowledge 组）
        ToolSetGroup(
            title = stringResource(R.string.tools_local_section_knowledge),
            toolSets = toolSets.filter { it.id == KNOWLEDGE_TOOL_ID },
            onToolSetClick = onToolSetClick,
        )
        // 分区「工作环境」：AI 工作区文件面（workenv_* 八件套，来自 core:workenv 的 workenv 组）
        ToolSetGroup(
            title = stringResource(R.string.tools_local_section_workenv),
            toolSets = toolSets.filter { it.id == WORKENV_TOOL_ID },
            onToolSetClick = onToolSetClick,
        )
        // 分区「生图」：图片生成（generate_image，来自 core:tools 的 image 组）
        ToolSetGroup(
            title = stringResource(R.string.tools_local_section_image),
            toolSets = toolSets.filter { it.id == IMAGE_TOOL_ID },
            onToolSetClick = onToolSetClick,
        )
        // 分区「记忆」：跨对话长期记忆（memory_* 四件，来自 core:memory 的 memory 组）
        ToolSetGroup(
            title = stringResource(R.string.tools_local_section_memory),
            toolSets = toolSets.filter { it.id == MEMORY_TOOL_ID },
            onToolSetClick = onToolSetClick,
        )
        // 分区「技能」：按需加载的技能包（skill/skill_list，来自 core:skill 的 skill 组）
        ToolSetGroup(
            title = stringResource(R.string.tools_local_section_skill),
            toolSets = toolSets.filter { it.id == SKILL_TOOL_ID },
            onToolSetClick = onToolSetClick,
        )
        // 分区「Agent」：全部 harness 能力八组——子代理 / 目标 / 任务清单 / 定时 / 会话检索 / 提问交付 / 作业 / 工具搜索
        ToolSetGroup(
            title = stringResource(R.string.tools_local_section_agent),
            toolSets = toolSets.filter {
                it.id == AGENT_TOOL_ID || it.id == GOAL_TOOL_ID || it.id == TODO_TOOL_ID ||
                    it.id == SCHEDULE_TOOL_ID || it.id == SESSION_TOOL_ID || it.id == INTERACTION_TOOL_ID ||
                    it.id == JOB_TOOL_ID || it.id == SEARCH_TOOL_ID
            },
            onToolSetClick = onToolSetClick,
        )
        // 分区「Mobile use」：手机自动化操控（mobile_* 十一件，来自 core:mobile 的 mobile 组）
        ToolSetGroup(
            title = stringResource(R.string.tools_local_section_mobile),
            toolSets = toolSets.filter { it.id == MOBILE_TOOL_ID },
            onToolSetClick = onToolSetClick,
        )
        // 分区「配置管理」：AI 改助手/预设/世界书/正则（appconfig 组，写口与手工编辑同一套）
        ToolSetGroup(
            title = stringResource(R.string.tools_local_section_appconfig),
            toolSets = toolSets.filter { it.id == APP_CONFIG_TOOL_ID },
            onToolSetClick = onToolSetClick,
        )
    }

// 工具集分组：一个 CardGroup 气泡装本分区全部工具集，空清单整组不渲染。
@Composable
private fun ToolSetGroup(title: String, toolSets: List<ToolSet>, onToolSetClick: (String) -> Unit) {
    if (toolSets.isEmpty()) return
    CardGroup(title = { Text(title) }) {
        toolSets.forEach { toolSet -> toolSetItem(toolSet = toolSet, onClick = onToolSetClick) }
    }
}

// 分组内一行工具集：行首首字符头像 + 名称 + 副标题 + 右侧三点占位，点行进详情。
private fun CardGroupScope.toolSetItem(toolSet: ToolSet, onClick: (String) -> Unit) {
    item(
        onClick = { onClick(toolSet.id) },
        leadingContent = { EntityIcon(name = toolSetDisplayName(toolSet.id)) },
        headlineContent = { Text(toolSetDisplayName(toolSet.id)) },
        supportingContent = { toolSetSubtitle(toolSet.id)?.let { Text(it) } },
        trailingContent = {
            // 三点占位：点击无效果
            IconButton(onClick = {}) {
                Icon(imageVector = AppIcons.More_Vertical, contentDescription = null)
            }
        },
    )
}

// 工具集副标题：组 id → 一行简介；未知组返回 null（行不显副题）。
@Composable
private fun toolSetSubtitle(id: String): String? = when (id) {
    MOEGIRL_TOOL_ID -> stringResource(R.string.tools_local_group_moegirl_desc)
    WEB_SEARCH_TOOL_ID -> stringResource(R.string.tools_web_search_desc)
    GOOGLE_TOOL_ID -> stringResource(R.string.tools_local_group_google_desc)
    HANIME_TOOL_ID -> stringResource(R.string.tools_local_group_hanime_desc)
    WEBGRAB_TOOL_ID -> stringResource(R.string.tools_local_group_webgrab_desc)
    KNOWLEDGE_TOOL_ID -> stringResource(R.string.tools_local_group_knowledge_desc)
    WORKENV_TOOL_ID -> stringResource(R.string.tools_local_group_workenv_desc)
    IMAGE_TOOL_ID -> stringResource(R.string.tools_local_group_image_desc)
    AGENT_TOOL_ID -> stringResource(R.string.tools_local_group_agent_desc)
    TODO_TOOL_ID -> stringResource(R.string.tools_local_group_todo_desc)
    SCHEDULE_TOOL_ID -> stringResource(R.string.tools_local_group_schedule_desc)
    GOAL_TOOL_ID -> stringResource(R.string.tools_local_group_goal_desc)
    SESSION_TOOL_ID -> stringResource(R.string.tools_local_group_session_desc)
    INTERACTION_TOOL_ID -> stringResource(R.string.tools_local_group_interaction_desc)
    JOB_TOOL_ID -> stringResource(R.string.tools_local_group_job_desc)
    SEARCH_TOOL_ID -> stringResource(R.string.tools_local_group_search_desc)
    SKILL_TOOL_ID -> stringResource(R.string.tools_local_group_skill_desc)
    MOBILE_TOOL_ID -> stringResource(R.string.tools_local_group_mobile_desc)
    APP_CONFIG_TOOL_ID -> stringResource(R.string.tools_local_group_appconfig_desc)
    else -> null
}

// 工具集显示名：group id → 中文名，未知组兜底回 id。列表页与详情页共用（internal）。
@Composable
internal fun toolSetDisplayName(id: String): String = when (id) {
    MOEGIRL_TOOL_ID -> stringResource(R.string.tools_local_group_moegirl)
    WEB_SEARCH_TOOL_ID -> stringResource(R.string.tools_web_search)
    GOOGLE_TOOL_ID -> stringResource(R.string.tools_local_group_google)
    HANIME_TOOL_ID -> stringResource(R.string.tools_local_group_hanime)
    WEBGRAB_TOOL_ID -> stringResource(R.string.tools_local_group_webgrab)
    KNOWLEDGE_TOOL_ID -> stringResource(R.string.tools_local_group_knowledge)
    WORKENV_TOOL_ID -> stringResource(R.string.tools_local_group_workenv)
    IMAGE_TOOL_ID -> stringResource(R.string.tools_local_group_image)
    AGENT_TOOL_ID -> stringResource(R.string.tools_local_group_agent)
    TODO_TOOL_ID -> stringResource(R.string.tools_local_group_todo)
    SCHEDULE_TOOL_ID -> stringResource(R.string.tools_local_group_schedule)
    GOAL_TOOL_ID -> stringResource(R.string.tools_local_group_goal)
    SESSION_TOOL_ID -> stringResource(R.string.tools_local_group_session)
    INTERACTION_TOOL_ID -> stringResource(R.string.tools_local_group_interaction)
    JOB_TOOL_ID -> stringResource(R.string.tools_local_group_job)
    SEARCH_TOOL_ID -> stringResource(R.string.tools_local_group_search)
    SKILL_TOOL_ID -> stringResource(R.string.tools_local_group_skill)
    MOBILE_TOOL_ID -> stringResource(R.string.tools_local_group_mobile)
    APP_CONFIG_TOOL_ID -> stringResource(R.string.tools_local_group_appconfig)
    else -> id
}

@Preview(showBackground = true)
@Composable
private fun LocalToolsScreenPreview() {
    MineChatTheme {
        LocalToolsScreenContent(
            toolSets = listOf(
                ToolSet(id = MOEGIRL_TOOL_ID, tools = listOf(mockTool("moegirl_search", "搜索ACG、二次元、动漫、游戏相关条目"))),
                ToolSet(id = GOOGLE_TOOL_ID, tools = listOf(mockTool("google_search", "谷歌网页搜索：标题、链接与摘要"))),
                ToolSet(id = HANIME_TOOL_ID, tools = listOf(mockTool("hanime_search", "Hanime平台里番动漫搜索，返回列表"))),
                ToolSet(id = WEBGRAB_TOOL_ID, tools = listOf(mockTool("url_content", "抓取网页内容并清洗成 Markdown/HTML/纯文本"))),
                ToolSet(id = KNOWLEDGE_TOOL_ID, tools = listOf(mockTool("search_knowledge", "检索知识库中的文档资料"))),
                ToolSet(id = WORKENV_TOOL_ID, tools = listOf(mockTool("workenv_list_files", "列出工作环境目录下的文件与子目录"))),
                ToolSet(id = IMAGE_TOOL_ID, tools = listOf(mockTool("generate_image", "生成一张图片并直接展示给用户"))),
                ToolSet(id = MEMORY_TOOL_ID, tools = listOf(mockTool("memory_read", "读取记忆：现场状态卡 + 全局记忆清单"))),
                ToolSet(id = AGENT_TOOL_ID, tools = listOf(mockTool("agent_run", "把任务派给子代理独立完成并交回报告"))),
                ToolSet(id = TODO_TOOL_ID, tools = listOf(mockTool("todo_write", "维护当前会话的任务清单（多步任务进度）"))),
                ToolSet(id = SCHEDULE_TOOL_ID, tools = listOf(mockTool("schedule_create", "创建定时唤醒：到点自动发起一轮对话"))),
            ),
            onBack = {},
            onToolSetClick = {},
        )
    }
}

private fun mockTool(name: String, description: String): Tool = object : Tool {
    override val definition = ToolDefinition(
        name = name,
        description = description,
        inputSchema = buildJsonObject { },
        source = ToolSource.LOCAL,
    )

    override suspend fun invoke(
        arguments: JsonObject,
        call: com.mine.minechat.core.domain.tool.ToolCallContext,
    ): ToolResultContent = ToolResultContent("")
}
