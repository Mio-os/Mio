package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import com.mine.minechat.core.domain.tool.HANIME_TOOL_ID
import com.mine.minechat.core.domain.tool.WEB_SEARCH_TOOL_ID
import com.mine.minechat.core.domain.tool.MOBILE_TOOL_ID
import com.mine.minechat.core.domain.tool.MOEGIRL_TOOL_ID
import com.mine.minechat.feature.tools.R
import com.mine.minechat.feature.tools.component.ToolDescriptionCard
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import org.koin.androidx.compose.koinViewModel

// 本地工具集详情页：一个工具一张可编辑「给模型的描述」卡（多工具并行）。
// per-tool 禁用/常驻两开关（D7）已于 2026-11-10 退役：所有工具存在即可搜，常驻 = 助手/会话勾选组。
// 有工具级配置项的组（Hanime1 → Cookie 配置；Mobile use → 无障碍状态）右上角显示设置按钮。
@Composable
fun LocalToolsDetailScreen(
    groupId: String,
    viewModel: LocalToolsDetailViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onSettingsClick: () -> Unit = {},
) {
    LaunchedEffect(groupId) { viewModel.load(groupId) }
    val tools by viewModel.tools.collectAsStateWithLifecycle()
    val overrides by viewModel.overrides.collectAsStateWithLifecycle()

    LocalToolsDetailContent(
        groupId = groupId,
        tools = tools,
        overrides = overrides,
        onBack = onBack,
        onSettingsClick = onSettingsClick,
        onDescriptionChange = viewModel::onDescriptionChange,
    )
}

@Composable
private fun LocalToolsDetailContent(
    groupId: String,
    tools: List<Tool>,
    overrides: Map<String, String>,
    onBack: () -> Unit,
    onSettingsClick: () -> Unit,
    onDescriptionChange: (String, String) -> Unit,
) {
    SettingsPage(
        title = toolSetDisplayName(groupId),
        onBack = onBack,
        topBarActions = {
            if (groupId in setOf(HANIME_TOOL_ID, MOBILE_TOOL_ID, WEB_SEARCH_TOOL_ID)) {
                IconButton(onClick = onSettingsClick) {
                    Icon(
                        imageVector = AppIcons.Settings_Preference,
                        contentDescription = stringResource(R.string.tools_local_settings),
                    )
                }
            }
        },
    ) {
        // 工具区：一工具一张描述卡，卡间 2dp（2026-11-10 用户拍板：与插件详情同口径）
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.cardGroupItemSpacing)) {
            tools.forEach { tool ->
                val name = tool.definition.name
                ToolDescriptionCard(
                    title = name,
                    value = overrides[name] ?: tool.definition.description,
                    onValueChange = { onDescriptionChange(name, it) },
                    label = stringResource(R.string.tools_local_tool_description_label),
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun LocalToolsDetailPreview() {
    MineChatTheme {
        LocalToolsDetailContent(
            groupId = MOEGIRL_TOOL_ID,
            tools = listOf(mockTool("moegirl_search", "搜索ACG、二次元、动漫、游戏相关条目 — 萌娘百科专用搜索")),
            overrides = emptyMap(),
            onBack = {},
            onSettingsClick = {},
            onDescriptionChange = { _, _ -> },
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun LocalToolsDetailHanimePreview() {
    MineChatTheme {
        LocalToolsDetailContent(
            groupId = HANIME_TOOL_ID,
            tools = listOf(
                mockTool("hanime_search", "Hanime平台里番动漫搜索，返回列表"),
                mockTool("hanime_details", "需要先调用搜索工具获取对应想要访问的链接，作为输入值，获取对应的详情"),
            ),
            overrides = emptyMap(),
            onBack = {},
            onSettingsClick = {},
            onDescriptionChange = { _, _ -> },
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
