package com.mine.mio.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.mine.mio.core.domain.tool.HANIME_TOOL_ID
import com.mine.mio.core.domain.tool.VERCEL_GATEWAY_TOOL_ID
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
import com.mine.mio.feature.tools.McpServerDetailScreen
import com.mine.mio.feature.tools.MobileSettingsScreen
import com.mine.mio.feature.tools.ToolsHubScreen
import com.mine.mio.feature.tools.navigation.HanimeSettingsRoute
import com.mine.mio.feature.tools.navigation.VercelSettingsRoute
import com.mine.mio.feature.tools.navigation.LocalToolsDetailRoute
import com.mine.mio.feature.tools.navigation.MobileSettingsRoute
import com.mine.mio.feature.tools.navigation.McpServerDetailRoute
import com.mine.mio.feature.tools.PluginUiScreen
import com.mine.mio.feature.tools.navigation.PluginPageRoute
import com.mine.mio.feature.tools.navigation.PluginUiRoute
import com.mine.mio.feature.tools.navigation.ToolsHubRoute

// 工具家族 entry 装配（工具集合/插件/本地工具/组详情/组设置/MCP）——自 SettingsNavEntries 拆出守 300 硬门。
internal fun EntryProviderScope<NavKey>.toolsEntries(
    backStack: NavBackStack<NavKey>,
    slots: DetailSnapshotSlots,
) {
    entry<ToolsHubRoute> { key ->
        ToolsHubScreen(
            onBack = { backStack.popIfTop(key) },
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
            onBack = { backStack.popIfTop(key) },
            onOpenPermissions = { backStack.add(PermissionsRoute) },
            onOpenUi = { id -> backStack.add(PluginUiRoute(id)) },
        )
    }
    entry<PluginUiRoute> { key ->
        PluginUiScreen(
            pluginId = key.pluginId,
            onBack = { backStack.popIfTop(key) },
        )
    }
    entry<LocalToolsDetailRoute> { key ->
        if (key.groupId == WEB_SEARCH_TOOL_ID) {
            WebSearchToolsScreen(
                onBack = { backStack.popIfTop(key) },
                onSettings = { backStack.add(WebSearchSettingsRoute) },
            )
        } else LocalToolsDetailScreen(
            groupId = key.groupId,
            onBack = { backStack.popIfTop(key) },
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
    entry<MobileSettingsRoute> { key ->
        MobileSettingsScreen(
            onBack = { backStack.popIfTop(key) },
            onOpenPermissions = { backStack.add(PermissionsRoute) },
        )
    }
    entry<WebSearchSettingsRoute> { key ->
        WebSearchListScreen(
            onBack = { backStack.popIfTop(key) },
            onAdd = { engine -> backStack.add(WebSearchServiceRoute(engine = engine)) },
            onEdit = { id -> backStack.add(WebSearchServiceRoute(id = id)) },
        )
    }
    entry<WebSearchServiceRoute> { key ->
        WebSearchSettingsScreen(id = key.id, engine = key.engine, onBack = { backStack.popIfTop(key) })
    }
    entry<HanimeSettingsRoute> { key ->
        HanimeSettingsScreen(
            onBack = { backStack.popIfTop(key) },
        )
    }
    entry<VercelSettingsRoute> { key ->
        VercelSettingsScreen(onBack = { backStack.popIfTop(key) })
    }
    entry<McpServerDetailRoute> { key ->
        McpServerDetailScreen(
            serverId = key.serverId,
            fallback = slots.mcpServer.value,
            onBack = { backStack.popIfTop(key) },
        )
    }
}
