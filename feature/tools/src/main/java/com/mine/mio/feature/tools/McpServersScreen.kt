package com.mine.mio.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.EntityActionSheet
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.tool.McpConnectionState
import com.mine.mio.core.domain.tool.McpServerStatus
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpTransport
import com.mine.mio.feature.tools.component.McpServerEditorDialog
import com.mine.mio.feature.tools.component.McpStatusIcon
import org.koin.androidx.compose.koinViewModel
import java.util.UUID

// MCP 服务器管理页：EntityCard 一级列表 + 右上「添加」+ 行尾三点弹层删除。
@Composable
fun McpServersScreen(
    viewModel: McpServersViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onServerClick: (McpServer) -> Unit = {},
) {
    val servers by viewModel.servers.collectAsStateWithLifecycle()
    val loaded by viewModel.loaded.collectAsStateWithLifecycle()
    val connectionStates by viewModel.connectionStates.collectAsStateWithLifecycle()
    val serverStatuses by viewModel.serverStatuses.collectAsStateWithLifecycle()
    var showCreate by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<McpServer?>(null) }
    var deleteTarget by remember { mutableStateOf<McpServer?>(null) }

    LaunchedEffect(Unit) { viewModel.refresh() }

    McpServersContent(
        servers = servers,
        loaded = loaded,
        connectionStates = connectionStates,
        serverStatuses = serverStatuses,
        toolCounts = viewModel.toolCounts(),
        onBack = onBack,
        onAddClick = { showCreate = true },
        onServerClick = onServerClick,
        onMoreClick = { menuFor = it },
    )

    if (showCreate) {
        McpServerEditorDialog(
            initial = McpServer(id = UUID.randomUUID().toString(), name = ""),
            isCreate = true,
            onSave = { viewModel.upsert(it); showCreate = false },
            onDelete = null,
            onDismiss = { showCreate = false },
        )
    }
    menuFor?.let { target ->
        val server = servers.firstOrNull { it.id == target.id } ?: target
        EntityActionSheet(
            title = server.name,
            actions = listOf(
                SheetAction(
                    icon = AppIcons.Settings_Delete,
                    label = stringResource(R.string.tools_mcp_delete),
                    destructive = true,
                    onClick = { deleteTarget = server; menuFor = null },
                ),
            ),
            onDismiss = { menuFor = null },
        )
    }
    deleteTarget?.let { server ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.tools_mcp_delete),
            message = stringResource(R.string.tools_mcp_delete_confirm),
            onDismiss = { deleteTarget = null },
            onConfirm = { viewModel.delete(server.id); deleteTarget = null },
        )
    }
}

@Composable
internal fun McpServersContent(
    servers: List<McpServer>,
    connectionStates: Map<String, McpConnectionState>,
    toolCounts: Map<String, Int>,
    onBack: () -> Unit,
    onAddClick: () -> Unit,
    onServerClick: (McpServer) -> Unit,
    onMoreClick: (McpServer) -> Unit,
    serverStatuses: Map<String, McpServerStatus> = emptyMap(),
    embedded: Boolean = false,
    loaded: Boolean = true,
) {
    if (embedded) {
        McpServersBody(servers, connectionStates, serverStatuses, toolCounts, onServerClick, onMoreClick, loaded = loaded)
        return
    }
    SettingsPage(
        title = stringResource(R.string.tools_mcp_title),
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = onAddClick) {
                Icon(imageVector = AppIcons.Add, contentDescription = stringResource(R.string.tools_mcp_add))
            }
        },
        contentScrollable = false,
    ) {
        McpServersBody(servers, connectionStates, serverStatuses, toolCounts, onServerClick, onMoreClick, loaded = loaded)
    }
}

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
    if (!loaded) {
        com.mine.mio.core.designsystem.component.EntityCardSkeletonList(
            scrollable = true,
            contentPadding = PaddingValues(top = Dimens.spacingL),
        )
    } else if (servers.isEmpty()) {
        EmptyStateHint(
            text = stringResource(R.string.tools_mcp_empty),
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = LocalSettingsTabsTopInset.current + Dimens.spacingL, bottom = Dimens.segmentTabClearance),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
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
private fun McpServersPreview() {
    MioTheme {
        McpServersContent(
            servers = listOf(
                McpServer("1", "文件系统", McpTransport.HTTP, url = "https://mcp.example.com/mcp"),
                McpServer("2", "旧式 SSE", McpTransport.SSE, url = "https://mcp.example.com/sse", enabled = false),
            ),
            connectionStates = mapOf("1" to McpConnectionState.Connected),
            toolCounts = mapOf("1" to 12),
            onBack = {},
            onAddClick = {},
            onServerClick = {},
            onMoreClick = {},
        )
    }
}
