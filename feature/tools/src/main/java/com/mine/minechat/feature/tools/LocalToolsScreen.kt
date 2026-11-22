package com.mine.minechat.feature.tools

import com.mine.minechat.core.designsystem.component.LocalSettingsTabsTopInset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import com.mine.minechat.core.designsystem.component.CardGroupScope
import com.mine.minechat.core.designsystem.component.EntityIcon
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.tool.AGENT_TOOL_ID
import com.mine.minechat.core.domain.tool.IMAGE_TOOL_ID
import com.mine.minechat.core.domain.tool.KNOWLEDGE_TOOL_ID
import com.mine.minechat.core.domain.tool.MEMORY_TOOL_ID
import com.mine.minechat.core.domain.tool.SCHEDULE_TOOL_ID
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
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = LocalSettingsTabsTopInset.current, bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        LocalToolsBody(toolSets = toolSets, onToolSetClick = onToolSetClick)
    }
}

// 工具集分区本体（骨架无关）。
@Composable
private fun LocalToolsBody(
    toolSets: List<ToolSet>,
    onToolSetClick: (String) -> Unit,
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

// 工具集分组：一个 CardGroup 气泡装本分区全部工具集，空清单整组不渲染。
@Composable
private fun ToolSetGroup(title: String, groupIds: List<String>, onToolSetClick: (String) -> Unit) {
    if (groupIds.isEmpty()) return
    CardGroup(title = { Text(title) }) {
        groupIds.forEach { groupId -> toolSetItem(groupId, onToolSetClick) }
    }
}

// 分组内一行工具集：行首首字符头像 + 名称 + 副标题 + 右侧三点占位，点行进详情。
private fun CardGroupScope.toolSetItem(groupId: String, onClick: (String) -> Unit) {
    item(
        onClick = { onClick(groupId) },
        leadingContent = { EntityIcon(name = toolSetDisplayName(groupId)) },
        headlineContent = { Text(toolSetDisplayName(groupId)) },
        supportingContent = { toolSetSubtitle(groupId)?.let { Text(it) } },
        trailingContent = {
            // 三点占位：点击无效果
            IconButton(onClick = {}) {
                Icon(imageVector = AppIcons.More_Vertical, contentDescription = null)
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun LocalToolsScreenPreview() {
    MineChatTheme {
        LocalToolsScreenContent(
            toolSets = listOf(
                ToolSet(id = MOEGIRL_TOOL_ID, tools = listOf(previewLocalTool("moegirl_search", "搜索ACG、二次元、动漫、游戏相关条目"))),
                ToolSet(id = GOOGLE_TOOL_ID, tools = listOf(previewLocalTool("google_search", "谷歌网页搜索：标题、链接与摘要"))),
                ToolSet(id = HANIME_TOOL_ID, tools = listOf(previewLocalTool("hanime_search", "Hanime平台里番动漫搜索，返回列表"))),
                ToolSet(id = WEBGRAB_TOOL_ID, tools = listOf(previewLocalTool("url_content", "抓取网页内容并清洗成 Markdown/HTML/纯文本"))),
                ToolSet(id = KNOWLEDGE_TOOL_ID, tools = listOf(previewLocalTool("search_knowledge", "检索知识库中的文档资料"))),
                ToolSet(id = WORKENV_TOOL_ID, tools = listOf(previewLocalTool("workenv_list_files", "列出工作环境目录下的文件与子目录"))),
                ToolSet(id = IMAGE_TOOL_ID, tools = listOf(previewLocalTool("generate_image", "生成一张图片并直接展示给用户"))),
                ToolSet(id = MEMORY_TOOL_ID, tools = listOf(previewLocalTool("memory_read", "读取记忆：现场状态卡 + 全局记忆清单"))),
                ToolSet(id = AGENT_TOOL_ID, tools = listOf(previewLocalTool("agent_run", "把任务派给子代理独立完成并交回报告"))),
                ToolSet(id = TODO_TOOL_ID, tools = listOf(previewLocalTool("todo_write", "维护当前会话的任务清单（多步任务进度）"))),
                ToolSet(id = SCHEDULE_TOOL_ID, tools = listOf(previewLocalTool("schedule_create", "创建定时唤醒：到点自动发起一轮对话"))),
            ),
            onBack = {},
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
        call: com.mine.minechat.core.domain.tool.ToolCallContext,
    ): ToolResultContent = ToolResultContent("")
}
