package com.mine.minechat.feature.tools

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsPage
import org.koin.androidx.compose.koinViewModel

/**
 * 会话·MCP 工具页（#54 D2）：聊天配置面板「工具 → MCP」的**会话版**——server 级勾选读写本会话
 * config 快照（分流写同 [SessionLocalToolsScreen]），内容复用 [McpToolsContent]
 * （数据面 = 会话快照 vs 助手页 = 出厂合成）。本页改**只影响本会话**。
 *
 * 2026-10-26：内容本体抽到 [SessionMcpToolsBody]（无页壳版），供弹窗内「MCP」页签复用；
 * `contentScrollable` 仍按「有无可勾 server」切（无则内容不自滚，空态才能在整页双轴居中）。
 */
@Composable
fun SessionMcpToolsScreen(
    onBack: () -> Unit = {},
    viewModel: SessionMcpToolsViewModel = koinViewModel(),
) {
    val servers by viewModel.servers.collectAsStateWithLifecycle()
    SettingsPage(
        title = stringResource(R.string.tools_mcp_title_session),
        onBack = onBack,
        contentScrollable = servers.any { it.enabled },
    ) {
        SessionMcpToolsBody(viewModel = viewModel)
    }
}
