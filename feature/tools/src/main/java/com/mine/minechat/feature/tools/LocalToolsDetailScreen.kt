package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
 * 本地工具集详情页（#67 池子管理面）：一个工具一张描述卡（工具名 + 可编辑的「给模型的描述」
 * + 工具级「常驻」开关），页首一条组级「入池」开关。
 * 有工具级配置项的组（现仅 Hanime1：Cookie）右上角显示设置按钮。
 *
 * 开关语义（design/功能/工具按需暴露/方案.md D1/D2）：
 * - 入池 = 该组工具可被 search_tools 搜到并可被调用；关 = 搜不到 + 点名被拒（fail-closed）。
 * - 常驻 = 直接进每次请求的 tools 数组；关 = 下沉回池子，靠搜索揭示。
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
    val pooledGroups by viewModel.pooledGroups.collectAsStateWithLifecycle()
    val residentNames by viewModel.residentNames.collectAsStateWithLifecycle()

    LocalToolsDetailContent(
        groupId = groupId,
        tools = tools,
        overrides = overrides,
        pooled = pooledGroups?.let { groupId in it } ?: true,
        effectiveResidentNames = residentNames
            ?: com.mine.minechat.core.domain.tool.DEFAULT_RESIDENT_TOOL_NAMES,
        onTogglePooled = { viewModel.onTogglePooled(groupId, it) },
        onToggleResident = viewModel::onToggleResident,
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
    pooled: Boolean,
    effectiveResidentNames: Set<String>,
    onTogglePooled: (Boolean) -> Unit,
    onToggleResident: (String, Boolean) -> Unit,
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
            ListItem(
                headlineContent = { Text(stringResource(R.string.tools_pool_switch)) },
                supportingContent = { Text(stringResource(R.string.tools_pool_switch_desc)) },
                trailingContent = { Switch(checked = pooled, onCheckedChange = onTogglePooled) },
            )
            tools.forEach { tool ->
                val resident = tool.definition.name in effectiveResidentNames
                ToolDescriptionCard(
                    title = tool.definition.name,
                    value = overrides[tool.definition.name] ?: tool.definition.description,
                    onValueChange = { onDescriptionChange(tool.definition.name, it) },
                    label = stringResource(R.string.tools_local_tool_description_label),
                    titleTrailing = {
                        Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                            Switch(
                                checked = resident,
                                onCheckedChange = { onToggleResident(tool.definition.name, it) },
                            )
                            Text(
                                text = stringResource(R.string.tools_resident_switch),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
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
            pooled = true,
            effectiveResidentNames = emptySet(),
            onTogglePooled = {},
            onToggleResident = { _, _ -> },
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
            pooled = false,
            effectiveResidentNames = emptySet(),
            onTogglePooled = {},
            onToggleResident = { _, _ -> },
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
