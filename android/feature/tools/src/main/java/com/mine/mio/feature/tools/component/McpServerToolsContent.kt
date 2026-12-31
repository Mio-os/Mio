package com.mine.mio.feature.tools.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.CenteredLoadingIndicator
import com.mine.mio.core.designsystem.component.CenteredScrollableBox
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.LoadableContent
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.domain.tool.McpConnectionState
import com.mine.mio.core.domain.tool.McpServerStatus
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.feature.tools.R
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing

// 工具页：加载中居中转圈；已就绪按 2dp 间距排列工具描述卡（对齐本地工具与插件详情页）。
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
    val topInset = LocalSettingsTabsTopInset.current
    when {
        !enabled -> CenteredToolsStatus(
            text = stringResource(R.string.tools_mcp_tools_disabled),
            topInset = topInset,
        )
        connectionState == McpConnectionState.Checking && tools.isEmpty() -> LoadableContent(
            loaded = false,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = topInset, bottom = MaterialTheme.mioBaselines.segmentTabClearance),
            placeholder = {
                CenteredScrollableBox(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = topInset, bottom = MaterialTheme.mioBaselines.segmentTabClearance),
                ) {
                    CenteredLoadingIndicator()
                }
            },
        ) {}
        connectionState == McpConnectionState.Failed -> CenteredToolsStatus(
            text = serverStatus?.errorMessage?.takeIf { it.isNotBlank() }
                ?: stringResource(R.string.tools_mcp_tools_failed),
            topInset = topInset,
            actionLabel = if (serverStatus?.authRequired == true && onAuthorizeClick != null) {
                stringResource(R.string.tools_mcp_oauth_action)
            } else {
                null
            },
            onAction = onAuthorizeClick,
        )
        tools.isEmpty() -> CenteredToolsStatus(
            text = stringResource(R.string.tools_mcp_tools_empty),
            topInset = topInset,
        )
        else -> McpToolsCardList(
            tools = tools,
            overrides = overrides,
            topInset = topInset,
            onDescriptionChange = onDescriptionChange,
        )
    }
}

@Composable
private fun CenteredToolsStatus(
    text: String,
    topInset: androidx.compose.ui.unit.Dp,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    CenteredScrollableBox(
        modifier = Modifier
            .fillMaxSize()
            .padding(
                start = MaterialTheme.mioBaselines.pageSideInset,
                end = MaterialTheme.mioBaselines.pageSideInset,
                top = topInset,
                bottom = MaterialTheme.mioBaselines.segmentTabClearance,
            ),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
        ) {
            EmptyStateHint(text = text)
            if (actionLabel != null && onAction != null) {
                MioTextButton(onClick = onAction) { Text(actionLabel) }
            }
        }
    }
}

@Composable
private fun McpToolsCardList(
    tools: List<Tool>,
    overrides: Map<String, String>,
    topInset: androidx.compose.ui.unit.Dp,
    onDescriptionChange: (String, String) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = MaterialTheme.mioBaselines.pageSideInset,
            end = MaterialTheme.mioBaselines.pageSideInset,
            top = topInset + MaterialTheme.mioSpacing.l,
            bottom = MaterialTheme.mioBaselines.segmentTabClearance,
        ),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioShapes.groupItemSpacing),
    ) {
        items(tools, key = { it.definition.name }) { tool ->
            ToolDescriptionCard(
                title = tool.definition.name,
                value = overrides[tool.definition.name] ?: tool.definition.description,
                onValueChange = { onDescriptionChange(tool.definition.name, it) },
                label = stringResource(R.string.tools_local_tool_description_label),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun McpServerToolsLoadingPreview() {
    MioTheme {
        McpServerToolsContent(
            tools = emptyList(),
            overrides = emptyMap(),
            connectionState = McpConnectionState.Checking,
            enabled = true,
            onDescriptionChange = { _, _ -> },
        )
    }
}
