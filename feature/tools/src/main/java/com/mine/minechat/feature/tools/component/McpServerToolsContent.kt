package com.mine.minechat.feature.tools.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.domain.tool.McpConnectionState
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.feature.tools.R

/**
 * 工具页：该服务器提供的工具清单，每项可编辑「给模型的描述」；按连接状态给提示。
 *
 * 2026-10-27：条目形态同步 [ToolDescriptionCard]（自由容器卡片），不再走
 * `CardGroup.item(supportingContent = …)`——同一天与本地工具详情页同因同修：
 * 多行可编辑框被塞进 M3 `ListItem` 的 supporting 槽 ⇒「页面能滚、框内文字拖不动」。
 */
@Composable
fun McpServerToolsContent(
    tools: List<Tool>,
    overrides: Map<String, String>,
    connectionState: McpConnectionState,
    enabled: Boolean,
    onDescriptionChange: (String, String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Dimens.pageSideInset, vertical = Dimens.spacingL),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
    ) {
        val hint = when {
            !enabled -> stringResource(R.string.tools_mcp_tools_disabled)
            connectionState == McpConnectionState.Failed -> stringResource(R.string.tools_mcp_tools_failed)
            connectionState == McpConnectionState.Checking && tools.isEmpty() -> stringResource(R.string.tools_mcp_tools_checking)
            tools.isEmpty() -> stringResource(R.string.tools_mcp_tools_empty)
            else -> null
        }
        if (hint != null) {
            Text(text = hint)
        } else {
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
