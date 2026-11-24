package com.mine.mio.navigation

import android.app.Activity
import android.media.projection.MediaProjectionManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.mine.mio.core.domain.tool.HANIME_TOOL_ID
import com.mine.mio.core.domain.tool.VERCEL_GATEWAY_TOOL_ID
import com.mine.mio.core.mobile.MobileCaptureController
import com.mine.mio.feature.settings.navigation.PermissionsRoute
import com.mine.mio.feature.tools.HanimeSettingsScreen
import com.mine.mio.feature.tools.VercelSettingsScreen
import com.mine.mio.feature.tools.WebSearchSettingsScreen
import com.mine.mio.feature.tools.WebSearchListScreen
import com.mine.mio.feature.tools.WebSearchToolsScreen
import com.mine.mio.feature.tools.navigation.WebSearchServiceRoute
import com.mine.mio.feature.tools.navigation.WebSearchSettingsRoute
import com.mine.mio.core.domain.tool.WEB_SEARCH_TOOL_ID
import com.mine.mio.feature.tools.LocalToolsDetailScreen
import com.mine.mio.feature.tools.LocalToolsScreen
import com.mine.mio.feature.tools.McpServerDetailScreen
import com.mine.mio.feature.tools.McpServersScreen
import com.mine.mio.feature.tools.MobileSettingsScreen
import com.mine.mio.feature.tools.ToolsHubScreen
import com.mine.mio.feature.tools.navigation.HanimeSettingsRoute
import com.mine.mio.feature.tools.navigation.VercelSettingsRoute
import com.mine.mio.feature.tools.navigation.LocalToolsDetailRoute
import com.mine.mio.feature.tools.navigation.LocalToolsRoute
import com.mine.mio.feature.tools.navigation.MobileSettingsRoute
import com.mine.mio.feature.tools.navigation.McpServerDetailRoute
import com.mine.mio.feature.tools.navigation.McpServersRoute
import com.mine.mio.feature.tools.PluginUiScreen
import com.mine.mio.feature.tools.navigation.PluginPageRoute
import com.mine.mio.feature.tools.navigation.PluginUiRoute
import com.mine.mio.feature.tools.navigation.ToolsHubRoute

// 工具家族 entry 装配（工具集合/插件/本地工具/组详情/组设置/MCP）——自 SettingsNavEntries 拆出守 300 硬门。
internal fun EntryProviderScope<NavKey>.toolsEntries(
    backStack: NavBackStack<NavKey>,
    slots: DetailSnapshotSlots,
) {
    entry<ToolsHubRoute> {
        ToolsHubScreen(
            onBack = { backStack.removeLastOrNull() },
            onToolSetClick = { groupId -> backStack.add(LocalToolsDetailRoute(groupId)) },
            onServerClick = { server ->
                slots.mcpServer.value = server
                backStack.add(McpServerDetailRoute(server.id))
            },
            onOpenPlugin = { pluginId -> backStack.add(PluginPageRoute(pluginId)) },
        )
    }
    entry<PluginPageRoute> { key ->
        com.mine.mio.feature.tools.PluginDetailScreen(
            pluginId = key.pluginId,
            onBack = { backStack.removeLastOrNull() },
            onOpenPermissions = { backStack.add(PermissionsRoute) },
            onOpenUi = { id -> backStack.add(PluginUiRoute(id)) },
        )
    }
    entry<PluginUiRoute> { key ->
        PluginUiScreen(
            pluginId = key.pluginId,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<LocalToolsRoute> {
        LocalToolsScreen(
            onBack = { backStack.removeLastOrNull() },
            onToolSetClick = { groupId -> backStack.add(LocalToolsDetailRoute(groupId)) },
        )
    }
    entry<LocalToolsDetailRoute> { key ->
        if (key.groupId == WEB_SEARCH_TOOL_ID) {
            WebSearchToolsScreen(
                onBack = { backStack.removeLastOrNull() },
                onSettings = { backStack.add(WebSearchSettingsRoute) },
            )
        } else LocalToolsDetailScreen(
            groupId = key.groupId,
            onBack = { backStack.removeLastOrNull() },
            // 详情页设置按钮按工具组进入对应配置页。
            onSettingsClick = {
                backStack.add(
                    when (key.groupId) {
                        HANIME_TOOL_ID -> HanimeSettingsRoute
                        VERCEL_GATEWAY_TOOL_ID -> VercelSettingsRoute
                        else -> MobileSettingsRoute
                    },
                )
            },
        )
    }
    entry<MobileSettingsRoute> {
        // 视觉通道授权流（M2）：系统确认框 + 授权结果都由 app 壳承载——feature:tools 不依赖 core:mobile
        val context = LocalContext.current
        val captureLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                MobileCaptureController.start(context, result.resultCode, result.data!!)
            }
        }
        MobileSettingsScreen(
            onBack = { backStack.removeLastOrNull() },
            onEnableCaptureClick = {
                context.getSystemService(MediaProjectionManager::class.java)
                    ?.let { captureLauncher.launch(it.createScreenCaptureIntent()) }
            },
        )
    }
    entry<WebSearchSettingsRoute> {
        WebSearchListScreen(
            onBack = { backStack.removeLastOrNull() },
            onAdd = { engine -> backStack.add(WebSearchServiceRoute(engine = engine)) },
            onEdit = { id -> backStack.add(WebSearchServiceRoute(id = id)) },
        )
    }
    entry<WebSearchServiceRoute> { key ->
        WebSearchSettingsScreen(id = key.id, engine = key.engine, onBack = { backStack.removeLastOrNull() })
    }
    entry<HanimeSettingsRoute> {
        HanimeSettingsScreen(
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<VercelSettingsRoute> {
        VercelSettingsScreen(onBack = { backStack.removeLastOrNull() })
    }
    entry<McpServersRoute> {
        McpServersScreen(
            onBack = { backStack.removeLastOrNull() },
            onServerClick = { server ->
                slots.mcpServer.value = server
                backStack.add(McpServerDetailRoute(server.id))
            },
        )
    }
    entry<McpServerDetailRoute> { key ->
        McpServerDetailScreen(
            serverId = key.serverId,
            fallback = slots.mcpServer.value,
            onBack = { backStack.removeLastOrNull() },
        )
    }
}
