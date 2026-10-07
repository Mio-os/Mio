package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.tool.McpConnectionState
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.McpTransport
import com.mine.minechat.feature.tools.component.McpServerConfigContent
import com.mine.minechat.feature.tools.component.McpServerToolsContent
import org.koin.androidx.compose.koinViewModel

/**
 * MCP 服务器编辑页：仿提供商详情，底部导航「配置 / 工具」两 tab，左配置右工具。
 * 页签为状态切换 when(tab)（同 SettingsTabsPage 机制），**不用 HorizontalPager**——
 * Pager 的手势方向仲裁会抢走多行框内的垂直拖动，CursorFollowTextField 框内滚失效
 * （角色卡/预设/世界书等能滚的页面均无 Pager 层，实测对照定位）。
 * 2026-10-07 对齐提供商收编：保存入口上移顶栏右上（仅配置 tab 显示，底部大按钮退役）；
 * 删除迁至列表页三点弹层（表单内红色删除按钮退役）；imePadding 下沉配置 tab（工具页
 * 零输入框不吃键盘压缩）；启用开关拨动即落库（见 VM）。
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
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        topBar = {
            McpDetailTopBar(
                name = uiState.name,
                onBack = onBack,
                showSaveAction = selectedTab == 0,
                onSave = onSave,
            )
        },
        bottomBar = { McpServerDetailTabBar(selectedTab = selectedTab, onTabSelect = onTabSelect) },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when (selectedTab) {
                0 -> McpServerConfigContent(
                    uiState = uiState,
                    onTransportChange = onTransportChange,
                    onNameChange = onNameChange,
                    onUrlChange = onUrlChange,
                    onHeadersChange = onHeadersChange,
                    onEnabledChange = onEnabledChange,
                    onLongTaskChange = onLongTaskChange,
                    // imePadding 只挂配置页（有输入框的页，2026-10-07 下沉自共享 Box）：
                    // 键盘弹出仅压缩表单视口；工具页零输入框、主界面不吃键盘压缩
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding(),
                )
                else -> McpServerToolsContent(
                    tools = tools,
                    overrides = overrides,
                    connectionState = connectionState,
                    enabled = uiState.enabled,
                    onDescriptionChange = onDescriptionChange,
                )
            }
        }
    }
}

/**
 * 顶栏：MCP 图标 + 服务器名（未命名回退「MCP」）+ 右上「保存」文字入口
 * （仅配置页显示，对齐提供商 2026-09-18 拍板形态；工具页编辑即时落库、无保存语义）。
 */
@Composable
private fun McpDetailTopBar(
    name: String,
    onBack: () -> Unit,
    showSaveAction: Boolean,
    onSave: () -> Unit,
) {
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(AppIcons.Back, contentDescription = stringResource(R.string.settings_back))
            }
        },
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                Icon(
                    imageVector = AppIcons.Settings_Mcp,
                    contentDescription = null,
                    modifier = Modifier.size(Dimens.iconMedium),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = name.ifBlank { stringResource(R.string.tools_mcp_title) },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        actions = {
            if (showSaveAction) {
                TextButton(onClick = onSave) {
                    Text(stringResource(R.string.tools_mcp_save))
                }
            }
        },
    )
}

/** 底部导航两页：配置 / 工具。 */
@Composable
private fun McpServerDetailTabBar(
    selectedTab: Int,
    onTabSelect: (Int) -> Unit,
) {
    NavigationBar {
        NavigationBarItem(
            selected = selectedTab == 0,
            onClick = { onTabSelect(0) },
            icon = { Icon(AppIcons.Settings_Preference, contentDescription = null) },
            label = { Text(stringResource(R.string.tools_mcp_tab_config)) },
        )
        NavigationBarItem(
            selected = selectedTab == 1,
            onClick = { onTabSelect(1) },
            icon = { Icon(AppIcons.Chat_Tool, contentDescription = null) },
            label = { Text(stringResource(R.string.tools_mcp_tab_tools)) },
        )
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
