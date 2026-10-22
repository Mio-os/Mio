package com.mine.minechat.feature.tools

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsPage
import org.koin.androidx.compose.koinViewModel

/**
 * 会话·MCP 工具页（#54 D2）：聊天配置面板「工具 → MCP」的**会话版**——server 级勾选读写本会话
 * config 快照（分流写同 [SessionLocalToolsScreen]），内容复用助手版 [McpToolsContent]
 * （数据面 = 会话快照 vs 助手页 = 出厂合成）。本页改**只影响本会话**。
 */
@Composable
fun SessionMcpToolsScreen(
    onBack: () -> Unit = {},
    viewModel: SessionMcpToolsViewModel = koinViewModel(),
) {
    val config by viewModel.config.collectAsStateWithLifecycle()
    val servers by viewModel.servers.collectAsStateWithLifecycle()
    val connectionStates by viewModel.connectionStates.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.refresh() }

    val hasCheckable = servers.any { it.enabled }
    SettingsPage(
        title = stringResource(R.string.tools_mcp_title_session),
        onBack = onBack,
        contentScrollable = hasCheckable,
    ) {
        McpToolsContent(
            config = config,
            servers = servers,
            connectionStates = connectionStates,
            toolCounts = viewModel.toolCounts(),
            onToggleServer = viewModel::onToggleServer,
        )
    }
}
