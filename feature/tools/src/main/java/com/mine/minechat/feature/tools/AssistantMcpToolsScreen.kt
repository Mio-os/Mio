package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.tool.McpConnectionState
import com.mine.minechat.core.model.McpServer
import com.mine.minechat.core.model.McpTransport
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.tools.R
import com.mine.minechat.feature.tools.component.McpStatusIcon
import org.koin.androidx.compose.koinViewModel

/**
 * 助手·MCP 工具开关页（纯开关页，无页签）：只列「启用」的服务器，勾选 = 该 server 全部工具可用
 * （server id 写进 [Assistant.enabledMcpTools]，即时 upsert、无保存按钮）。
 * 聊天配置栏「工具」弹窗与助手详情入口直达本页（本地工具姊妹页见 [AssistantLocalToolsScreen]；
 * 旧页签合一页已退役——弹窗本身就是页签）。
 */
@Composable
fun AssistantMcpToolsScreen(
    assistantId: String,
    viewModel: AssistantMcpToolsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val config by viewModel.config.collectAsStateWithLifecycle()
    val servers by viewModel.servers.collectAsStateWithLifecycle()
    val connectionStates by viewModel.connectionStates.collectAsStateWithLifecycle()
    LaunchedEffect(assistantId) { viewModel.load(assistantId) }
    LaunchedEffect(Unit) { viewModel.refresh() }

    // 空态（无启用 server）走 EmptyStateHint 双轴居中：contentScrollable 随之切换（2026-10-02 空态统一批）
    val hasCheckable = servers.any { it.enabled }
    SettingsPage(
        title = stringResource(R.string.tools_mcp_title),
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

/** 内容本体（无状态纯函数，Preview 用）：条目展示与 MCP 管理页一致；无启用 server 时空态占位。助手页与会话页共用（#54 internal）。
 *  [emptyModifier]：空态占位的尺寸（整页 = `fillMaxSize` 双轴居中；弹窗内页签 = 内容高，见 `SessionMcpToolsBody`）。 */
@Composable
internal fun McpToolsContent(
    config: SessionConfig?,
    servers: List<McpServer>,
    connectionStates: Map<String, McpConnectionState>,
    toolCounts: Map<String, Int>,
    onToggleServer: (String, Boolean) -> Unit,
    emptyModifier: Modifier = Modifier.fillMaxSize(),
) {
    val checkable = servers.filter { it.enabled }
    if (checkable.isEmpty()) {
        EmptyStateHint(
            text = stringResource(R.string.tools_mcp_none_enabled),
            modifier = emptyModifier,
        )
        return
    }
    val c = config ?: return
    CardGroup {
        checkable.forEach { server ->
            // 本页只列启用 server：实心 = 已连上（语义同管理页）
            val connected = connectionStates[server.id] == McpConnectionState.Connected
            item(
                leadingContent = { McpStatusIcon(connected = connected) },
                headlineContent = { Text(server.name) },
                // 说明行：已连上 = 「格式 · N个工具」，其余（失败/探测中）只显示格式
                supportingContent = {
                    val count = toolCounts[server.id]
                    Text(
                        if (count != null) {
                            stringResource(
                                R.string.tools_mcp_support_with_count,
                                server.transport.name,
                                count,
                            )
                        } else {
                            server.transport.name
                        },
                    )
                },
                trailingContent = {
                    Switch(
                        checked = c.enabledMcpTools.contains(server.id),
                        onCheckedChange = { onToggleServer(server.id, it) },
                    )
                },
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AssistantMcpToolsPreview() {
    MineChatTheme {
        McpToolsContent(
            config = SessionConfig(enabledMcpTools = listOf("1")),
            servers = listOf(
                McpServer("1", "文件系统", McpTransport.STDIO, command = "npx -y @modelcontextprotocol/server-filesystem"),
                McpServer("2", "未启用的", McpTransport.HTTP, url = "https://x", enabled = false),
            ),
            connectionStates = mapOf("1" to McpConnectionState.Connected),
            toolCounts = mapOf("1" to 12),
            onToggleServer = { _, _ -> },
        )
    }
}
