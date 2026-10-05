package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.tool.McpConnectionState
import com.mine.minechat.core.model.McpServer
import com.mine.minechat.core.model.McpTransport
import com.mine.minechat.feature.tools.R
import com.mine.minechat.feature.tools.component.McpServerEditorDialog
import com.mine.minechat.feature.tools.component.McpStatusIcon
import org.koin.androidx.compose.koinViewModel

/**
 * MCP 服务器管理：列表 + 右上「添加」+ 每项启用开关；点条目进入编辑页（配置/工具两 tab）。
 * 仅支持 SSE / Streamable HTTP 两种传输，不做本地 STDIO。
 */
@Composable
fun McpServersScreen(
    viewModel: McpServersViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onServerClick: (String) -> Unit = {},
) {
    val servers by viewModel.servers.collectAsStateWithLifecycle()
    val connectionStates by viewModel.connectionStates.collectAsStateWithLifecycle()
    var showCreate by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { viewModel.refresh() }

    McpServersContent(
        servers = servers,
        connectionStates = connectionStates,
        toolCounts = viewModel.toolCounts(),
        onBack = onBack,
        onAddClick = { showCreate = true },
        onServerClick = onServerClick,
        onToggle = viewModel::toggleServer,
    )

    if (showCreate) {
        McpServerEditorDialog(
            initial = McpServer(id = "mcp${System.currentTimeMillis()}", name = ""),
            isCreate = true,
            onSave = { viewModel.upsert(it); showCreate = false },
            onDelete = null,
            onDismiss = { showCreate = false },
        )
    }
}

@Composable
private fun McpServersContent(
    servers: List<McpServer>,
    connectionStates: Map<String, McpConnectionState>,
    toolCounts: Map<String, Int>,
    onBack: () -> Unit,
    onAddClick: () -> Unit,
    onServerClick: (String) -> Unit,
    onToggle: (String, Boolean) -> Unit,
) {
    // 「添加」在顶栏右上角（同助手列表页 +）；空态走 EmptyStateHint 双轴居中（2026-10-02 空态统一批，
    // 此前无服务器时整页留白无占位）——contentScrollable 随空/非空切换，滚动容器内无法垂直居中
    SettingsPage(
        title = stringResource(R.string.tools_mcp_title),
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = onAddClick) {
                Icon(
                    imageVector = AppIcons.Add,
                    contentDescription = stringResource(R.string.tools_mcp_add),
                )
            }
        },
        contentScrollable = servers.isNotEmpty(),
    ) {
        if (servers.isEmpty()) {
            EmptyStateHint(
                text = stringResource(R.string.tools_mcp_empty),
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            CardGroup(title = { Text(stringResource(R.string.tools_mcp_server_list)) }) {
                servers.forEach { server ->
                    // 实心 = 启用且已连接；描边 = 未启用（即使连上）或启用未连上
                    val connected = server.enabled && connectionStates[server.id] == McpConnectionState.Connected
                    item(
                        onClick = { onServerClick(server.id) },
                        leadingContent = { McpStatusIcon(connected = connected) },
                        headlineContent = { Text(server.name) },
                        // 说明行：启用且试连成功 = 「格式 · N个工具」；其余（未启用/失败/探测中）只显示格式
                        supportingContent = {
                            val count = if (server.enabled) toolCounts[server.id] else null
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
                                checked = server.enabled,
                                onCheckedChange = { onToggle(server.id, it) },
                            )
                        },
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun McpServersPreview() {
    MineChatTheme {
        McpServersContent(
            servers = listOf(
                McpServer("1", "文件系统", McpTransport.SSE, url = "https://mcp.example.com/sse"),
                McpServer("2", "示例 HTTP", McpTransport.HTTP, url = "https://mcp.example.com/mcp", enabled = false),
            ),
            connectionStates = mapOf("1" to McpConnectionState.Connected),
            toolCounts = mapOf("1" to 12),
            onBack = {},
            onAddClick = {},
            onServerClick = {},
            onToggle = { _, _ -> },
        )
    }
}
