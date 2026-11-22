package com.mine.minechat.feature.tools.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.domain.tool.McpConnectionState
import com.mine.minechat.core.domain.tool.McpServerStatus
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.feature.tools.R

// 工具页：展示服务器工具清单，失败时透出具体原因；401 需授权时就地提供「去授权」入口。
@Composable
fun McpServerToolsContent(
    tools: List<Tool>,
    overrides: Map<String, String>,
    connectionState: McpConnectionState,
    enabled: Boolean,
    onDescriptionChange: (String, String) -> Unit,
    serverStatus: McpServerStatus? = null,
    onAuthorizeClick: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                start = Dimens.pageSideInset,
                end = Dimens.pageSideInset,
                top = LocalSettingsTabsTopInset.current + Dimens.spacingL,
                bottom = Dimens.segmentTabClearance,
            ),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
    ) {
        val hint = when {
            !enabled -> stringResource(R.string.tools_mcp_tools_disabled)
            connectionState == McpConnectionState.Failed ->
                serverStatus?.errorMessage?.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.tools_mcp_tools_failed)
            connectionState == McpConnectionState.Checking && tools.isEmpty() ->
                stringResource(R.string.tools_mcp_tools_checking)
            tools.isEmpty() -> stringResource(R.string.tools_mcp_tools_empty)
            else -> null
        }
        if (hint != null) {
            Text(text = hint)
            if (connectionState == McpConnectionState.Failed && serverStatus?.authRequired == true && onAuthorizeClick != null) {
                TextButton(onClick = onAuthorizeClick) {
                    Text(stringResource(R.string.tools_mcp_oauth_action))
                }
            }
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
