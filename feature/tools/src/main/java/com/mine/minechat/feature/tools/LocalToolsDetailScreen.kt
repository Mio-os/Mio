package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import com.mine.minechat.core.domain.tool.HANIME_TOOL_ID
import com.mine.minechat.core.domain.tool.MOEGIRL_TOOL_ID
import com.mine.minechat.feature.tools.R
import com.mine.minechat.feature.tools.component.ToolDescriptionCard
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import org.koin.androidx.compose.koinViewModel

// 本地工具集详情页：一个工具一张可编辑「给模型的描述」卡 + 禁用/常驻两开关（D7：可用性 / 暴露粒度两轴）。
// 有工具级配置项的组（现仅 Hanime1）右上角显示设置按钮。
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
    val disabled by viewModel.disabled.collectAsStateWithLifecycle()
    val residentExtra by viewModel.residentExtra.collectAsStateWithLifecycle()

    LocalToolsDetailContent(
        groupId = groupId,
        tools = tools,
        overrides = overrides,
        disabled = disabled,
        residentExtra = residentExtra,
        onBack = onBack,
        onSettingsClick = onSettingsClick,
        onDescriptionChange = viewModel::onDescriptionChange,
        onDisabledChange = viewModel::setDisabled,
        onResidentChange = viewModel::setResidentExtra,
    )
}

@Composable
private fun LocalToolsDetailContent(
    groupId: String,
    tools: List<Tool>,
    overrides: Map<String, String>,
    disabled: Set<String>,
    residentExtra: Set<String>,
    onBack: () -> Unit,
    onSettingsClick: () -> Unit,
    onDescriptionChange: (String, String) -> Unit,
    onDisabledChange: (String, Boolean) -> Unit,
    onResidentChange: (String, Boolean) -> Unit,
) {
    // CardGroup 的 content lambda 不是 @Composable 上下文 ⇒ 文案先在此处解析好再传进去
    val disabledLabel = stringResource(R.string.tools_local_tool_disabled)
    val disabledDesc = stringResource(R.string.tools_local_tool_disabled_desc)
    val residentLabel = stringResource(R.string.tools_local_tool_resident)
    val residentDesc = stringResource(R.string.tools_local_tool_resident_desc)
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
                val name = tool.definition.name
                ToolDescriptionCard(
                    title = name,
                    value = overrides[name] ?: tool.definition.description,
                    onValueChange = { onDescriptionChange(name, it) },
                    label = stringResource(R.string.tools_local_tool_description_label),
                )
                CardGroup {
                    item(
                        headlineContent = { Text(disabledLabel) },
                        supportingContent = { Text(disabledDesc) },
                        trailingContent = {
                            Switch(checked = name in disabled, onCheckedChange = { onDisabledChange(name, it) })
                        },
                    )
                    item(
                        headlineContent = { Text(residentLabel) },
                        supportingContent = { Text(residentDesc) },
                        trailingContent = {
                            Switch(checked = name in residentExtra, onCheckedChange = { onResidentChange(name, it) })
                        },
                    )
                }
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
            disabled = emptySet(),
            residentExtra = emptySet(),
            onBack = {},
            onSettingsClick = {},
            onDescriptionChange = { _, _ -> },
            onDisabledChange = { _, _ -> },
            onResidentChange = { _, _ -> },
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
            disabled = setOf("hanime_details"),
            residentExtra = setOf("hanime_search"),
            onBack = {},
            onSettingsClick = {},
            onDescriptionChange = { _, _ -> },
            onDisabledChange = { _, _ -> },
            onResidentChange = { _, _ -> },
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
