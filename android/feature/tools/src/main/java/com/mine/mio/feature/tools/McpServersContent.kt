package com.mine.mio.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.EntityCardSkeletonList
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.tool.McpConnectionState
import com.mine.mio.core.domain.tool.McpServerStatus
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpTransport
import com.mine.mio.feature.tools.component.McpStatusIcon
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing

// MCP 服务器列表内容体：供 ToolsHubScreen「MCP」页签消费。
@Composable
internal fun McpServersBody(
    servers: List<McpServer>,
    connectionStates: Map<String, McpConnectionState>,
    serverStatuses: Map<String, McpServerStatus>,
    toolCounts: Map<String, Int>,
    onServerClick: (McpServer) -> Unit,
    onMoreClick: (McpServer) -> Unit,
    loaded: Boolean = true,
) {
    com.mine.mio.core.designsystem.component.LoadableListContent(
        loaded = loaded,
        isEmpty = servers.isEmpty(),
        emptyText = stringResource(R.string.tools_mcp_empty),
        skeleton = {
            EntityCardSkeletonList(
                scrollable = true,
                contentPadding = PaddingValues(top = MaterialTheme.mioSpacing.l),
            )
        },
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = LocalSettingsTabsTopInset.current + MaterialTheme.mioSpacing.l,
                bottom = MaterialTheme.mioBaselines.segmentTabClearance,
            ),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
        ) {
            items(servers, key = { it.id }) { server ->
                val connected = server.enabled && connectionStates[server.id] == McpConnectionState.Connected
                EntityCard(
                    title = server.name,
                    subtitle = mcpSubtitle(server, toolCounts, serverStatuses[server.id]),
                    onClick = { onServerClick(server) },
                    leading = { McpStatusIcon(connected = connected) },
                    onMore = { onMoreClick(server) },
                )
            }
        }
    }
}

@Composable
private fun mcpSubtitle(server: McpServer, toolCounts: Map<String, Int>, status: McpServerStatus?): String {
    if (!server.enabled) {
        return "${server.transport.name} · ${stringResource(R.string.tools_mcp_state_disabled)}"
    }
    if (status?.authRequired == true) {
        return "${server.transport.name} · ${stringResource(R.string.tools_mcp_state_auth_required)}"
    }
    val count = toolCounts[server.id]
    return if (count != null) {
        stringResource(R.string.tools_mcp_support_with_count, server.transport.name, count)
    } else {
        server.transport.name
    }
}

@Preview(showBackground = true)
@Composable
private fun McpServersBodyPreview() {
    MioTheme {
        McpServersBody(
            servers = listOf(
                McpServer("1", "文件系统", McpTransport.HTTP, url = "https://mcp.example.com/mcp"),
                McpServer("2", "旧式 SSE", McpTransport.SSE, url = "https://mcp.example.com/sse", enabled = false),
            ),
            connectionStates = mapOf("1" to McpConnectionState.Connected),
            serverStatuses = emptyMap(),
            toolCounts = mapOf("1" to 12),
            onServerClick = {},
            onMoreClick = {},
        )
    }
}
