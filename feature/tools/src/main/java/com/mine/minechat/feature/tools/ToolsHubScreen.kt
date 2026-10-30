package com.mine.minechat.feature.tools

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EntityActionSheet
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.component.SheetAction
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.model.McpServer
import com.mine.minechat.feature.tools.component.McpServerEditorDialog
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.koin.androidx.compose.koinViewModel

/**
 * 「工具集合」页（2026-10-29 用户裁定：把设置里的「本地工具」与「MCP」两入口合并成一页）：
 * 底部药丸两段 = **本地工具（默认第一位）/ MCP（第二位）**，与记忆页同源的 `SegmentTabRow`。
 *
 * 两个原页面各自剥掉顶栏骨架，内容体搬进页签：`LocalToolsContent` / `McpServersContent(embedded)`。
 */
@Composable
fun ToolsHubScreen(
    onBack: () -> Unit = {},
    onToolSetClick: (String) -> Unit = {},
    onServerClick: (String) -> Unit = {},
    localToolsViewModel: LocalToolsViewModel = koinViewModel(),
    mcpViewModel: McpServersViewModel = koinViewModel(),
) {
    // 默认第一位 = 本地工具（用户令）
    var tab by rememberSaveable { mutableIntStateOf(0) }

    val servers by mcpViewModel.servers.collectAsStateWithLifecycle()
    val connectionStates by mcpViewModel.connectionStates.collectAsStateWithLifecycle()
    var showCreate by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<McpServer?>(null) }
    var deleteTarget by remember { mutableStateOf<McpServer?>(null) }

    LaunchedEffect(Unit) { mcpViewModel.refresh() }

    // 顶栏「+」：本地工具段无新建语义（工具集是代码注册的），只在 MCP 段生效
    LaunchedEffect(tab) { if (tab != 1) showCreate = false }

    SettingsTabsPage(
        title = stringResource(R.string.tools_hub_title),
        onBack = onBack,
        tabs = listOf(
            stringResource(R.string.tools_hub_tab_local),
            stringResource(R.string.tools_hub_tab_mcp),
        ),
        selectedTab = tab,
        onTabSelect = { tab = it },
        horizontalPadding = true,
        // 横拖翻页：本地工具与 MCP 都是纯列表（新建/编辑是独立弹窗，不在 Pager 里），
        // 满足手势仲裁红线。横滑落定会回写 selectedTab（SwipeableTabsContent 契约），
        // 故「+ 只在 MCP 段显示」的顶栏逻辑照常正确。
        swipeable = true,
        topBarActions = {
            // MCP 段才显示「+ 添加服务」（本地工具没有用户可新建的东西）
            if (tab == 1) {
                androidx.compose.material3.IconButton(onClick = { showCreate = true }) {
                    androidx.compose.material3.Icon(
                        imageVector = com.mine.minechat.core.designsystem.icon.AppIcons.Add,
                        contentDescription = stringResource(R.string.tools_mcp_add),
                    )
                }
            }
        },
    ) { animatedTab ->
        when (animatedTab) {
            0 -> LocalToolsContent(
                toolSets = localToolsViewModel.toolSets,
                onToolSetClick = onToolSetClick,
            )
            else -> McpServersContent(
                servers = servers,
                connectionStates = connectionStates,
                toolCounts = mcpViewModel.toolCounts(),
                onBack = {},
                onAddClick = { showCreate = true },
                onServerClick = onServerClick,
                onMoreClick = { menuFor = it },
                embedded = true,
            )
        }
    }

    // MCP 的新增/动作/删除弹层（与独立页同源逻辑，页面内局部态）
    if (showCreate) {
        McpServerEditorDialog(
            initial = McpServer(id = java.util.UUID.randomUUID().toString(), name = ""),
            isCreate = true,
            onSave = { mcpViewModel.upsert(it); showCreate = false },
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
                    onClick = {
                        deleteTarget = server
                        menuFor = null
                    },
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
            onConfirm = {
                mcpViewModel.delete(server.id)
                deleteTarget = null
            },
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ToolsHubScreenPreview() {
    MineChatTheme {
        // 预览不注入 VM，仅看骨架（真实页面由 koinViewModel 提供）
        SettingsTabsPage(
            title = "工具集合",
            onBack = {},
            tabs = listOf("本地工具", "MCP"),
            selectedTab = 0,
            onTabSelect = {},
        ) { }
    }
}
