package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.tool.McpConnectionState
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.McpServer
import com.mine.minechat.core.model.McpTransport
import com.mine.minechat.feature.tools.component.McpServerConfigContent
import com.mine.minechat.feature.tools.component.McpServerToolsContent
import org.koin.androidx.compose.koinViewModel

// MCP 服务器编辑页：SettingsTabsPage 两页签「配置 / 工具」，保存入口在顶栏右上（仅配置页签显示）。
// 页签为状态切换、不用 HorizontalPager（避免抢走多行框内的垂直拖动）。
// fallback = 列表页快照（点击瞬间随路由送入），组合期种进 VM——首帧即终态，load() 到场以库真值接管。
@Composable
fun McpServerDetailScreen(
    serverId: String,
    fallback: McpServer? = null,
    viewModel: McpServerDetailViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    // 首帧兜底（先于 collect）：快照组合期一次种进 VM
    remember(viewModel, fallback) { fallback?.let(viewModel::seed); true }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val tools by viewModel.tools.collectAsStateWithLifecycle()
    val overrides by viewModel.overrides.collectAsStateWithLifecycle()
    val connectionState by viewModel.connectionState.collectAsStateWithLifecycle()
    var selectedTab by rememberSaveable { mutableStateOf(0) }

    LaunchedEffect(serverId) { viewModel.load(serverId) }
    // 进「工具」页签即刷新工具清单
    LaunchedEffect(selectedTab) {
        if (selectedTab == 1) viewModel.refreshTools()
    }

    McpServerDetailContent(
        uiState = uiState,
        tools = tools,
        overrides = overrides,
        connectionState = connectionState,
        selectedTab = selectedTab,
        onTabSelect = { selectedTab = it },
        onBack = onBack,
        onTransportChange = viewModel::onTransportChange,
        onNameChange = viewModel::onNameChange,
        onUrlChange = viewModel::onUrlChange,
        onHeadersChange = viewModel::onHeadersChange,
        onEnabledChange = viewModel::onEnabledChange,
        onLongTaskChange = viewModel::onLongTaskChange,
        onSave = { viewModel.onSave() },
        onDescriptionChange = viewModel::onDescriptionChange,
    )
}

@Composable
private fun McpServerDetailContent(
    uiState: McpServerDetailUiState,
    tools: List<Tool>,
    overrides: Map<String, String>,
    connectionState: McpConnectionState,
    selectedTab: Int,
    onTabSelect: (Int) -> Unit,
    onBack: () -> Unit,
    onTransportChange: (McpTransport) -> Unit,
    onNameChange: (String) -> Unit,
    onUrlChange: (String) -> Unit,
    onHeadersChange: (String) -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    onLongTaskChange: (Boolean) -> Unit,
    onSave: () -> Unit,
    onDescriptionChange: (String, String) -> Unit,
) {
    SettingsTabsPage(
        // 顶栏标题 = 服务器名（未命名回退「MCP」）
        title = uiState.name.ifBlank { stringResource(R.string.tools_mcp_title) },
        onBack = onBack,
        tabs = listOf(
            stringResource(R.string.tools_mcp_tab_config),
            stringResource(R.string.tools_mcp_tab_tools),
        ),
        selectedTab = selectedTab,
        onTabSelect = onTabSelect,
        // 两页内容各自带 pageSideInset（骨架不再叠一层水平边距）
        topBarActions = {
            // 仅配置页签显示「保存」（工具页编辑即时落库、无保存语义）
            if (selectedTab == 0) {
                TextButton(onClick = onSave) {
                    Text(stringResource(R.string.tools_mcp_save))
                }
            }
        },
    ) { animatedTab ->
        if (animatedTab == 0) {
            McpServerConfigContent(
                uiState = uiState,
                onTransportChange = onTransportChange,
                onNameChange = onNameChange,
                onUrlChange = onUrlChange,
                onHeadersChange = onHeadersChange,
                onEnabledChange = onEnabledChange,
                onLongTaskChange = onLongTaskChange,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            McpServerToolsContent(
                tools = tools,
                overrides = overrides,
                connectionState = connectionState,
                enabled = uiState.enabled,
                onDescriptionChange = onDescriptionChange,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun McpServerDetailPreview() {
    MineChatTheme {
        McpServerDetailContent(
            uiState = McpServerDetailUiState(
                serverId = "1",
                name = "文件系统",
                transport = McpTransport.SSE,
                url = "https://mcp.example.com/sse",
            ),
            tools = emptyList(),
            overrides = emptyMap(),
            connectionState = McpConnectionState.Idle,
            selectedTab = 0,
            onTabSelect = {},
            onBack = {},
            onTransportChange = {},
            onNameChange = {},
            onUrlChange = {},
            onHeadersChange = {},
            onEnabledChange = {},
            onLongTaskChange = {},
            onSave = {},
            onDescriptionChange = { _, _ -> },
        )
    }
}
