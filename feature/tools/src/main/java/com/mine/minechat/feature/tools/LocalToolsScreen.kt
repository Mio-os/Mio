package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.CardGroupScope
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.EntityIcon
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.tool.IMAGE_TOOL_ID
import com.mine.minechat.core.domain.tool.KNOWLEDGE_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.WORKENV_TOOL_ID
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import com.mine.minechat.core.tools.local.HANIME_TOOL_ID
import com.mine.minechat.core.tools.local.MOEGIRL_TOOL_ID
import com.mine.minechat.feature.tools.R
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import org.koin.androidx.compose.koinViewModel

/**
 * 本地工具列表页：按「工具类型」四路分区（搜索 / 知识 / 工作环境 / 生图），
 * 分区下是「工具集」，点进去看该工具集的具体工具。「搜索」分区条目融为
 * 一组气泡（首行上圆角、末行下圆角、中间行方角，CardGroup 分组形态）；
 * 其余分区暂为独立卡片。
 */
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
        // 分区「搜索」：网络检索类工具集（萌娘百科 + Hanime1，顺序 = app DI 装配顺序）。
        // 同分区条目融为一组气泡（首行上圆角、末行下圆角、中间行方角），不各自独立成卡。
        val searchSets = toolSets
            .filter { it.id != KNOWLEDGE_TOOL_ID && it.id != WORKENV_TOOL_ID && it.id != IMAGE_TOOL_ID }
        CardGroup(title = { Text(stringResource(R.string.tools_local_section_search)) }) {
            searchSets.forEach { toolSet -> searchToolSetItem(toolSet = toolSet, onClick = onToolSetClick) }
        }
        // 分区「知识」：本地知识库检索（RAG 搜索，工具集来自 core:knowledge 的 knowledge 组）
        val knowledgeSets = toolSets.filter { it.id == KNOWLEDGE_TOOL_ID }
        if (knowledgeSets.isNotEmpty()) {
            SectionTitle(stringResource(R.string.tools_local_section_knowledge))
            knowledgeSets.forEach { toolSet -> ToolSetCard(toolSet = toolSet, onClick = onToolSetClick) }
        }
        // 分区「工作环境」：AI 工作区文件面（workenv_* 八件套，来自 core:workenv 的 workenv 组）
        val workEnvSets = toolSets.filter { it.id == WORKENV_TOOL_ID }
        if (workEnvSets.isNotEmpty()) {
            SectionTitle(stringResource(R.string.tools_local_section_workenv))
            workEnvSets.forEach { toolSet -> ToolSetCard(toolSet = toolSet, onClick = onToolSetClick) }
        }
        // 分区「生图」：图片生成（generate_image，来自 core:tools 的 image 组）
        val imageSets = toolSets.filter { it.id == IMAGE_TOOL_ID }
        if (imageSets.isNotEmpty()) {
            SectionTitle(stringResource(R.string.tools_local_section_image))
            imageSets.forEach { toolSet -> ToolSetCard(toolSet = toolSet, onClick = onToolSetClick) }
        }
    }
}

/** 工具集卡片（知识 / 工作环境 / 生图三分区共用，两次法则 → 本文件私有组件）：左侧首字母头像 + 名称 + 右侧三点。 */
@Composable
private fun ToolSetCard(toolSet: ToolSet, onClick: (String) -> Unit) {
    val name = toolSetDisplayName(toolSet.id)
    EntityCard(
        title = name,
        onClick = { onClick(toolSet.id) },
        onMore = { /* 三点占位：点击无效果 */ },
    )
}

/** 搜索分区条目（一组气泡内的一行）：行内容沿旧 [ToolSetCard]（首字符头像 + 名称 + 右侧三点占位），点行进详情。 */
private fun CardGroupScope.searchToolSetItem(toolSet: ToolSet, onClick: (String) -> Unit) {
    item(
        onClick = { onClick(toolSet.id) },
        leadingContent = { EntityIcon(name = toolSetDisplayName(toolSet.id)) },
        headlineContent = { Text(toolSetDisplayName(toolSet.id)) },
        trailingContent = {
            // 三点占位：点击无效果（与旧卡片行一致）
            IconButton(onClick = {}) {
                Icon(imageVector = AppIcons.More_Vertical, contentDescription = null)
            }
        },
    )
}

/** 工具集显示名：group id → 中文名（「RAG 搜索」/「工作环境」/「图片生成」为 knowledge/workenv/image 组的 UI 文案，其余兜底回 id）。列表页与详情页共用（同模块两处消费 → internal）。 */
@Composable
internal fun toolSetDisplayName(id: String): String = when (id) {
    MOEGIRL_TOOL_ID -> stringResource(R.string.tools_local_group_moegirl)
    HANIME_TOOL_ID -> stringResource(R.string.tools_local_group_hanime)
    KNOWLEDGE_TOOL_ID -> stringResource(R.string.tools_local_group_knowledge)
    WORKENV_TOOL_ID -> stringResource(R.string.tools_local_group_workenv)
    IMAGE_TOOL_ID -> stringResource(R.string.tools_local_group_image)
    else -> id
}

/** 分区标题：复刻 CardGroup 的 title 样式（primary + titleSmall），供「分区标题 + 卡片列表」版式使用。 */
@Composable
private fun SectionTitle(text: String) {
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.primary) {
        ProvideTextStyle(MaterialTheme.typography.titleSmall) {
            Text(
                text = text,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = Dimens.cardGroupTitleStart,
                        top = Dimens.cardGroupTitleVertical,
                        bottom = Dimens.cardGroupTitleVertical,
                    ),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun LocalToolsScreenPreview() {
    MineChatTheme {
        LocalToolsScreenContent(
            toolSets = listOf(
                ToolSet(id = MOEGIRL_TOOL_ID, tools = listOf(mockTool("moegirl_search", "搜索ACG、二次元、动漫、游戏相关条目"))),
                ToolSet(id = HANIME_TOOL_ID, tools = listOf(mockTool("hanime_search", "Hanime平台里番动漫搜索，返回列表"))),
                ToolSet(id = KNOWLEDGE_TOOL_ID, tools = listOf(mockTool("search_knowledge", "检索知识库中的文档资料"))),
                ToolSet(id = WORKENV_TOOL_ID, tools = listOf(mockTool("workenv_list_files", "列出工作环境目录下的文件与子目录"))),
                ToolSet(id = IMAGE_TOOL_ID, tools = listOf(mockTool("generate_image", "生成一张图片并直接展示给用户"))),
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

    override suspend fun invoke(arguments: JsonObject): ToolResultContent = ToolResultContent("")
}