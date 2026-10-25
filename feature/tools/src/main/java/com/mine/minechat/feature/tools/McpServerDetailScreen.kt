package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import com.mine.minechat.core.model.McpTransport
import com.mine.minechat.feature.tools.component.McpServerConfigContent
import com.mine.minechat.feature.tools.component.McpServerToolsContent
import org.koin.androidx.compose.koinViewModel

/**
 * MCP 服务器编辑页：**套公共骨架 `SettingsTabsPage`**（2026-10-25 收编，原手搭
 * Scaffold + TopAppBar + NavigationBar 三重自建）。
 * 两页签「配置 / 工具」，左配置右工具；保存入口在顶栏右上（仅配置页签显示，见 [topBarActions]）。
 * 页签为状态切换（同全库其余页签页机制），**不用 HorizontalPager**——Pager 的手势方向仲裁会
 * 抢走多行框内的垂直拖动，CursorFollowTextField 框内滚失效（角色卡/预设/世界书等能滚的页面
 * 均无 Pager 层，实测对照定位）。
 * 保存入口 2026-10-07 上移顶栏（底部大按钮退役）；删除迁至列表页三点弹层（表单内红按钮退役）；
 * 启用开关拨动即落库（见 VM）。
 *
 * **IME 口径**：骨架在 padding(innerPadding) 之后统一 imePadding（键盘不变量，见骨架 KDoc）——
 * 原「imePadding 只挂配置页、工具页不吃键盘压缩」的局部处理随之退役：工具页零输入框，
 * 键盘本就不会在该页弹出，无需页面级特判。
 */
@Composable
fun McpServerDetailScreen(
    serverId: String,
    viewModel: McpServerDetailViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val tools by viewModel.tools.collectAsStateWithLifecycle()
    val overrides by viewModel.overrides.collectAsStateWithLifecycle()
    val connectionState by viewModel.connectionState.collectAsStateWithLifecycle()
    var selectedTab by rememberSaveable { mutableStateOf(0) }

    LaunchedEffect(serverId) { viewModel.load(serverId) }
    // 进「工具」页签即刷新工具清单（原 pagerState.settledPage 触发逻辑随去 Pager 化迁移）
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
        // 顶栏标题 = 服务器名（未命名回退「MCP」）；图标/已去掉的自建顶栏由骨架统一给
        title = uiState.name.ifBlank { stringResource(R.string.tools_mcp_title) },
        onBack = onBack,
        tabs = listOf(
            stringResource(R.string.tools_mcp_tab_config),
            stringResource(R.string.tools_mcp_tab_tools),
        ),
        selectedTab = selectedTab,
        onTabSelect = onTabSelect,
        // 两页内容各自带 pageSideInset（骨架只给整屏裁剪框，不再叠一层水平边距；
        // 页签形态下 horizontalPadding 默认 false 即不叠）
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
