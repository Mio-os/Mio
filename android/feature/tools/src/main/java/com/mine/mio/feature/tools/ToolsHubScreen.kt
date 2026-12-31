package com.mine.mio.feature.tools

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.EntityActionSheet
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.SettingsTabsPage
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.plugin.InstalledPlugin
import com.mine.mio.feature.tools.component.McpServerEditorDialog
import org.koin.androidx.compose.koinViewModel
import java.util.UUID
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioBaselines

// 「工具集合」页：底部药丸三段 = 本地工具（默认第一位）/ MCP / 插件（D11 三源同构），内容体复用原页面。
// 插件段 2026-11-09 改形：纯工具源——导入/安装链 UI 收拢 PluginImportHost，内容体 = PluginContent 原地展开。
@Composable
fun ToolsHubScreen(
    onBack: () -> Unit = {},
    onToolSetClick: (String) -> Unit = {},
    onServerClick: (McpServer) -> Unit = {},
    onOpenPlugin: (String) -> Unit = {},
    localToolsViewModel: LocalToolsViewModel = koinViewModel(),
    mcpViewModel: McpServersViewModel = koinViewModel(),
    pluginViewModel: PluginViewModel = koinViewModel(),
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val snackbarState = rememberAppSnackbarState()
    val toolSets by localToolsViewModel.toolSetsFlow.collectAsStateWithLifecycle()
    val showPluginsTab by localToolsViewModel.showPluginsTab.collectAsStateWithLifecycle()
    val servers by mcpViewModel.servers.collectAsStateWithLifecycle()
    val mcpLoaded by mcpViewModel.loaded.collectAsStateWithLifecycle()
    val connectionStates by mcpViewModel.connectionStates.collectAsStateWithLifecycle()
    val serverStatuses by mcpViewModel.serverStatuses.collectAsStateWithLifecycle()
    val mcpEditorSaving by mcpViewModel.editorSaving.collectAsStateWithLifecycle()
    val mcpEditorError by mcpViewModel.editorError.collectAsStateWithLifecycle()
    val plugins by pluginViewModel.plugins.collectAsStateWithLifecycle()
    val brokenPlugins by pluginViewModel.brokenPlugins.collectAsStateWithLifecycle()
    var createDraft by remember { mutableStateOf<McpServer?>(null) }
    var menuFor by remember { mutableStateOf<McpServer?>(null) }
    var deleteTarget by remember { mutableStateOf<McpServer?>(null) }
    var showPluginImport by remember { mutableStateOf(false) }
    var pluginMenuFor by remember { mutableStateOf<InstalledPlugin?>(null) }
    var pluginDeleteTarget by remember { mutableStateOf<Pair<String, String>?>(null) }

    LaunchedEffect(mcpLoaded) { if (mcpLoaded) mcpViewModel.refresh() }
    LaunchedEffect(mcpViewModel) { mcpViewModel.events.collect { snackbarState.show(it) } }
    LaunchedEffect(showPluginsTab) { if (!showPluginsTab && tab >= 2) tab = 0 }
    LaunchedEffect(tab) {
        if (tab != 1) {
            createDraft = null
            mcpViewModel.clearEditorError()
        }
        if (tab != 2) showPluginImport = false
    }

    val tabs = if (showPluginsTab) {
        listOf(
            stringResource(R.string.tools_hub_tab_local),
            stringResource(R.string.tools_hub_tab_mcp),
            stringResource(R.string.tools_hub_tab_plugin),
        )
    } else {
        listOf(
            stringResource(R.string.tools_hub_tab_local),
            stringResource(R.string.tools_hub_tab_mcp),
        )
    }

    val iconPack = LocalMioIconPack.current
    SettingsTabsPage(
        title = stringResource(R.string.tools_hub_title),
        onBack = onBack,
        tabs = tabs,
        selectedTab = tab.coerceAtMost(tabs.lastIndex),
        onTabSelect = { tab = it },
        topBarActions = {
            when (tab) {
                1 -> MioIconButton(onClick = {
                    mcpViewModel.clearEditorError()
                    createDraft = McpServer(id = UUID.randomUUID().toString(), name = "")
                }) {
                    Icon(
                        imageVector = iconPack.resolve(MioIconKey.Add),
                        contentDescription = stringResource(R.string.tools_mcp_add),
                    )
                }
                2 -> if (showPluginsTab) MioIconButton(onClick = { showPluginImport = true }) {
                    Icon(
                        imageVector = iconPack.resolve(MioIconKey.Add),
                        contentDescription = stringResource(R.string.tools_plugin_import),
                    )
                }
            }
        },
    ) { animatedTab ->
        // 骨架无框：三段内容体与独立页共用（独立页由 SettingsPage 给框），页签形态由本页统一收口水平边距
        Box(modifier = Modifier.fillMaxSize().padding(horizontal = MaterialTheme.mioBaselines.pageSideInset)) {
            when (animatedTab) {
                0 -> LocalToolsContent(
                    toolSets = toolSets,
                    onToolSetClick = onToolSetClick,
                )
                1 -> McpServersBody(
                    servers = servers,
                    connectionStates = connectionStates,
                    serverStatuses = serverStatuses,
                    toolCounts = mcpViewModel.toolCounts(),
                    onServerClick = onServerClick,
                    onMoreClick = { menuFor = it },
                    loaded = mcpLoaded,
                )
                else -> PluginContent(
                    plugins = plugins,
                    brokenPlugins = brokenPlugins,
                    onOpenPlugin = { onOpenPlugin(it.manifest.id) },
                    onMoreClick = { pluginMenuFor = it },
                    onUninstallBroken = { pluginDeleteTarget = it.id to it.id },
                )
            }
        }
    }

    // 插件导入/安装/失败弹层全链（zip + 生成区）
    PluginImportHost(
        viewModel = pluginViewModel,
        sheetVisible = showPluginImport,
        onDismissSheet = { showPluginImport = false },
    )

    // MCP 新建弹窗：草稿 id 仅在点击「+」时生成，重组/保存失败均保留草稿，仅落库成功后关闭
    createDraft?.let { draft ->
        McpServerEditorDialog(
            initial = draft,
            isCreate = true,
            saving = mcpEditorSaving,
            saveError = mcpEditorError,
            onClearSaveError = mcpViewModel::clearEditorError,
            onSave = { mcpViewModel.upsert(it, onSuccess = { createDraft = null }) },
            onDelete = null,
            onDismiss = {
                mcpViewModel.clearEditorError()
                createDraft = null
            },
        )
    }
    menuFor?.let { target ->
        val server = servers.firstOrNull { it.id == target.id } ?: target
        EntityActionSheet(
            title = server.name,
            actions = listOf(
                SheetAction(
                    icon = iconPack.resolve(MioIconKey.Delete),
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

    // 插件三点动作弹层：取列表实时项（防捕获的旧快照失效）；唯一动作 = 卸载
    pluginMenuFor?.let { target ->
        val plugin = plugins.firstOrNull { it.manifest.id == target.manifest.id } ?: target
        EntityActionSheet(
            title = plugin.manifest.name,
            actions = listOf(
                SheetAction(
                    icon = iconPack.resolve(MioIconKey.Delete),
                    label = stringResource(R.string.tools_plugin_uninstall),
                    destructive = true,
                    onClick = {
                        pluginDeleteTarget = plugin.manifest.id to plugin.manifest.name
                        pluginMenuFor = null
                    },
                ),
            ),
            onDismiss = { pluginMenuFor = null },
        )
    }
    pluginDeleteTarget?.let { (id, name) ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.tools_plugin_uninstall),
            message = stringResource(R.string.tools_plugin_uninstall_confirm, name),
            onDismiss = { pluginDeleteTarget = null },
            onConfirm = {
                pluginViewModel.uninstall(id)
                pluginDeleteTarget = null
            },
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ToolsHubScreenPreview() {
    MioTheme {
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
