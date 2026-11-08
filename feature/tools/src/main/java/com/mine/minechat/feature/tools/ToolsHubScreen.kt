package com.mine.minechat.feature.tools

import androidx.compose.material3.Text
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

// 「工具集合」页：底部药丸三段 = 本地工具（默认第一位）/ MCP / 插件（D11 三源同构），内容体复用原页面。
@Composable
fun ToolsHubScreen(
    onBack: () -> Unit = {},
    onToolSetClick: (String) -> Unit = {},
    onServerClick: (String) -> Unit = {},
    onOpenPage: (pluginId: String, pageId: String) -> Unit = { _, _ -> },
    localToolsViewModel: LocalToolsViewModel = koinViewModel(),
    mcpViewModel: McpServersViewModel = koinViewModel(),
    pluginViewModel: PluginViewModel = koinViewModel(),
) {
    // 默认第一位 = 本地工具
    var tab by rememberSaveable { mutableIntStateOf(0) }

    val servers by mcpViewModel.servers.collectAsStateWithLifecycle()
    val connectionStates by mcpViewModel.connectionStates.collectAsStateWithLifecycle()
    val plugins by pluginViewModel.plugins.collectAsStateWithLifecycle()
    val staged by pluginViewModel.staged.collectAsStateWithLifecycle()
    val pluginError by pluginViewModel.error.collectAsStateWithLifecycle()
    var showCreate by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<McpServer?>(null) }
    var deleteTarget by remember { mutableStateOf<McpServer?>(null) }

    // 插件导入：SAF 选 zip → 暂存预检 → 授权弹窗（D6 安装门）
    val context = androidx.compose.ui.platform.LocalContext.current
    val zipPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()?.let(pluginViewModel::importZip)
        }
    }

    LaunchedEffect(Unit) { mcpViewModel.refresh() }

    // 顶栏「+」：MCP 段 = 添加服务；插件段 = 导入 zip；本地工具段无新建语义
    LaunchedEffect(tab) { if (tab != 1 && tab != 2) showCreate = false }

    SettingsTabsPage(
        title = stringResource(R.string.tools_hub_title),
        onBack = onBack,
        tabs = listOf(
            stringResource(R.string.tools_hub_tab_local),
            stringResource(R.string.tools_hub_tab_mcp),
            stringResource(R.string.tools_hub_tab_plugin),
        ),
        selectedTab = tab,
        onTabSelect = { tab = it },
        horizontalPadding = true,
        topBarActions = {
            when (tab) {
                1 -> {
                    androidx.compose.material3.IconButton(onClick = { showCreate = true }) {
                        androidx.compose.material3.Icon(
                            imageVector = com.mine.minechat.core.designsystem.icon.AppIcons.Add,
                            contentDescription = stringResource(R.string.tools_mcp_add),
                        )
                    }
                }
                2 -> {
                    androidx.compose.material3.IconButton(onClick = { zipPicker.launch(arrayOf("application/zip", "application/octet-stream")) }) {
                        androidx.compose.material3.Icon(
                            imageVector = com.mine.minechat.core.designsystem.icon.AppIcons.Add,
                            contentDescription = stringResource(R.string.tools_plugin_import),
                        )
                    }
                }
            }
        },
    ) { animatedTab ->
        when (animatedTab) {
            0 -> LocalToolsContent(
                toolSets = localToolsViewModel.toolSets,
                onToolSetClick = onToolSetClick,
            )
            1 -> McpServersContent(
                servers = servers,
                connectionStates = connectionStates,
                toolCounts = mcpViewModel.toolCounts(),
                onBack = {},
                onAddClick = { showCreate = true },
                onServerClick = onServerClick,
                onMoreClick = { menuFor = it },
                embedded = true,
            )
            else -> PluginContent(
                plugins = plugins,
                onEnabledChange = pluginViewModel::setEnabled,
                onUninstall = pluginViewModel::uninstall,
                onOpenPage = onOpenPage,
            )
        }
    }

    // 插件授权安装弹窗（D6）与导入失败提示
    staged?.let { pending ->
        PluginInstallDialog(
            staged = pending,
            onConfirm = pluginViewModel::confirmInstall,
            onCancel = pluginViewModel::cancelInstall,
        )
    }
    pluginError?.let { message ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = pluginViewModel::dismissError,
            title = { Text(stringResource(R.string.tools_plugin_error_title)) },
            text = { Text(message) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = pluginViewModel::dismissError) {
                    Text(stringResource(R.string.tools_plugin_cancel))
                }
            },
        )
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
