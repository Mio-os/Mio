package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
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
import com.mine.minechat.core.tools.local.HANIME_TOOL_ID
import com.mine.minechat.core.tools.local.MOEGIRL_TOOL_ID
import com.mine.minechat.feature.tools.R
import com.mine.minechat.feature.tools.component.ToolDescriptionCard
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import org.koin.androidx.compose.koinViewModel

/**
 * 本地工具集详情页：一个工具一张描述卡（工具名 + 可编辑的「给模型的描述」），
 * user 改这里 = 改发给模型的 description，替换内置默认值。
 * 有工具级配置项的组（现仅 Hanime1：Cookie）右上角显示设置按钮，萌娘百科等无配置组不显示。
 *
 * 2026-10-27：卡片形态由 `CardGroup.item(supportingContent = …)` 改正为自由容器
 * （经 [ToolDescriptionCard]）——原形态把多行可编辑框塞进 M3 `ListItem` 的 supporting 槽，
 * 表现为「页面能滚、框内文字拖不动」，与角色卡页同组件却不同表现。详见该组件 KDoc。
 */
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
            if (groupId == HANIME_TOOL_ID) {
                IconButton(onClick = onSettingsClick) {
                    Icon(
                        imageVector = AppIcons.Settings_Preference,
                        contentDescription = stringResource(R.string.tools_local_settings),
                    )
                }
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
            tools.forEach { tool ->
                ToolDescriptionCard(
                    title = tool.definition.name,
                    value = overrides[tool.definition.name] ?: tool.definition.description,
                    onValueChange = { onDescriptionChange(tool.definition.name, it) },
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

    override suspend fun invoke(arguments: JsonObject): ToolResultContent = ToolResultContent("")
}
