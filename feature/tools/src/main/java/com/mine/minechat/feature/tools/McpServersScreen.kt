package com.mine.minechat.feature.tools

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
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.EntityActionSheet
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.SheetAction
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.tool.McpConnectionState
import com.mine.minechat.core.model.McpServer
import com.mine.minechat.core.model.McpTransport
import com.mine.minechat.feature.tools.R
import com.mine.minechat.feature.tools.component.McpServerEditorDialog
import com.mine.minechat.feature.tools.component.McpStatusIcon
import org.koin.androidx.compose.koinViewModel
import java.util.UUID

/**
 * MCP 服务器管理：公共 EntityCard 一级列表（对齐提供商/助手/预设形态收编，
 * 原 CardGroup + 行内开关退役）+ 右上「添加」+ 行尾三点弹层（删除动作，公共
 * EntityActionSheet + ConfirmDeleteDialog）；启用开关收进详情页（拨动即落库）；
 * 行首两态图标逻辑不变：**实心 = 启用且已连接，描边 = 其余（未启用/未连上/探测中）**。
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
    var menuFor by remember { mutableStateOf<McpServer?>(null) }
    var deleteTarget by remember { mutableStateOf<McpServer?>(null) }

    LaunchedEffect(Unit) { viewModel.refresh() }

    McpServersContent(
        servers = servers,
        connectionStates = connectionStates,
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

    // 三点动作弹层：取列表实时项（防捕获的旧快照失效，ProviderMenuSheet 同款口径）
    menuFor?.let { target ->
        val server = servers.firstOrNull { it.id == target.id } ?: target
        EntityActionSheet(
            title = server.name,
            actions = listOf(
                SheetAction(
                    icon = AppIcons.Settings_Delete,
                    label = stringResource(R.string.tools_mcp_delete),
                    destructive = true,
                    onClick = {
                        deleteTarget = server
                        menuFor = null
                    },
                ),
            ),
            onDismiss = { menuFor = null },
        )
    }

    // 删除确认（原详情页表单内删除入口收编至此，公共 ConfirmDeleteDialog）
    deleteTarget?.let { server ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.tools_mcp_delete),
            message = stringResource(R.string.tools_mcp_delete_confirm),
            onDismiss = { deleteTarget = null },
            onConfirm = {
                viewModel.delete(server.id)
                deleteTarget = null
            },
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
    onServerClick: (String) -> Unit,
    onMoreClick: (McpServer) -> Unit,
    /** true = 嵌入页签（不套 SettingsPage 骨架，只出列表体）。 */
    embedded: Boolean = false,
) {
    if (embedded) {
        McpServersBody(servers, connectionStates, toolCounts, onAddClick, onServerClick, onMoreClick)
        return
    }
    // 「添加」在顶栏右上角（同提供商列表页 +）；空态走 EmptyStateHint 双轴居中
    // 空态统一批保留）。contentScrollable 恒 false：非空 = LazyColumn 自持滚动（同提供商
    // Reorderable 模式），空 = 骨架高度有界让空态撑满居中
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
        contentScrollable = false,
    ) {
        McpServersBody(servers, connectionStates, toolCounts, onAddClick, onServerClick, onMoreClick)
    }
}

/** MCP 列表体（无骨架，供独立页与「工具集合」页签共用）。 */
@Composable
internal fun McpServersBody(
    servers: List<McpServer>,
    connectionStates: Map<String, McpConnectionState>,
    toolCounts: Map<String, Int>,
    onAddClick: () -> Unit,
    onServerClick: (String) -> Unit,
    onMoreClick: (McpServer) -> Unit,
) {
    if (servers.isEmpty()) {
        EmptyStateHint(
            text = stringResource(R.string.tools_mcp_empty),
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = Dimens.spacingL, bottom = Dimens.segmentTabClearance),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            items(servers, key = { it.id }) { server ->
                // 实心 = 启用且已连接；描边 = 未启用（即使连上）或启用未连上（逻辑不变）
                val connected =
                    server.enabled && connectionStates[server.id] == McpConnectionState.Connected
                EntityCard(
                    title = server.name,
                    subtitle = mcpSubtitle(server, toolCounts),
                    onClick = { onServerClick(server.id) },
                    leading = { McpStatusIcon(connected = connected) },
                    onMore = { onMoreClick(server) },
                )
            }
        }
    }
}

/** 行副标题（对齐提供商「格式名 · 已禁用」口径）：启用且有工具数 = 「格式 · N个工具」；
 *  未启用 = 「格式 · 已禁用」；启用未连上/探测中 = 只显示格式。 */
@Composable
private fun mcpSubtitle(server: McpServer, toolCounts: Map<String, Int>): String {
    if (!server.enabled) {
        val disabled = stringResource(R.string.tools_mcp_state_disabled)
        return "${server.transport.name} · $disabled"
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
            onMoreClick = {},
        )
    }
}
