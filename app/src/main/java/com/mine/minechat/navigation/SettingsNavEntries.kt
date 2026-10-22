package com.mine.minechat.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.mine.minechat.feature.assistant.navigation.AssistantRoute
import com.mine.minechat.feature.datadetails.AssistantUsageScreen
import com.mine.minechat.feature.datadetails.DataDetailsScreen
import com.mine.minechat.feature.datadetails.navigation.AssistantUsageRoute
import com.mine.minechat.feature.datadetails.navigation.DataDetailsRoute
import com.mine.minechat.feature.datamanage.DataManageScreen
import com.mine.minechat.feature.datamanage.navigation.DataManageRoute
import com.mine.minechat.feature.knowledge.KnowledgeBaseScreen
import com.mine.minechat.feature.knowledge.KnowledgeDetailScreen
import com.mine.minechat.feature.knowledge.navigation.KnowledgeDetailRoute
import com.mine.minechat.feature.knowledge.navigation.KnowledgeRoute
import com.mine.minechat.feature.logcat.LogcatScreen
import com.mine.minechat.feature.logcat.navigation.LogcatRoute
import com.mine.minechat.feature.memory.MemoryFileEditScreen
import com.mine.minechat.feature.memory.MemoryScreen
import com.mine.minechat.feature.memory.navigation.MemoryFileEditRoute
import com.mine.minechat.feature.memory.navigation.MemoryRoute
import com.mine.minechat.feature.netcapture.NetworkCaptureScreen
import com.mine.minechat.feature.netcapture.navigation.NetworkCaptureRoute
import com.mine.minechat.feature.preset.navigation.PresetRoute
import com.mine.minechat.feature.provider.ProviderDetailScreen
import com.mine.minechat.feature.provider.ProviderScreen
import com.mine.minechat.feature.provider.navigation.ProviderDetailRoute
import com.mine.minechat.feature.provider.navigation.ProviderRoute
import com.mine.minechat.feature.regex.navigation.RegexGroupRoute
import com.mine.minechat.feature.settings.PreferenceChatScreen
import com.mine.minechat.feature.settings.PreferenceDebugScreen
import com.mine.minechat.feature.settings.PreferenceGeneralScreen
import com.mine.minechat.feature.settings.PreferenceVisualScreen
import com.mine.minechat.feature.settings.SettingsFontConfigScreen
import com.mine.minechat.feature.settings.SettingsFontCreateScreen
import com.mine.minechat.feature.settings.SettingsPreferencesScreen
import com.mine.minechat.feature.settings.SettingsScreen
import com.mine.minechat.feature.settings.SettingsThemeConfigScreen
import com.mine.minechat.feature.settings.SettingsThemeCreateScreen
import com.mine.minechat.feature.settings.navigation.PreferenceChatRoute
import com.mine.minechat.feature.settings.navigation.PreferenceDebugRoute
import com.mine.minechat.feature.settings.navigation.PreferenceGeneralRoute
import com.mine.minechat.feature.settings.navigation.PreferenceVisualRoute
import com.mine.minechat.feature.settings.navigation.SettingsFontConfigRoute
import com.mine.minechat.feature.settings.navigation.SettingsFontCreateRoute
import com.mine.minechat.feature.settings.navigation.SettingsPreferencesRoute
import com.mine.minechat.feature.settings.navigation.SettingsThemeConfigRoute
import com.mine.minechat.feature.settings.navigation.SettingsThemeCreateRoute
import com.mine.minechat.feature.tools.HanimeSettingsScreen
import com.mine.minechat.feature.tools.LocalToolsDetailScreen
import com.mine.minechat.feature.tools.LocalToolsScreen
import com.mine.minechat.feature.tools.McpServerDetailScreen
import com.mine.minechat.feature.tools.McpServersScreen
import com.mine.minechat.feature.tools.navigation.HanimeSettingsRoute
import com.mine.minechat.feature.tools.navigation.LocalToolsDetailRoute
import com.mine.minechat.feature.tools.navigation.LocalToolsRoute
import com.mine.minechat.feature.tools.navigation.McpServerDetailRoute
import com.mine.minechat.feature.tools.navigation.McpServersRoute
import com.mine.minechat.feature.userprofile.navigation.UserProfileRoute
import com.mine.minechat.feature.workenv.ContainerDetailScreen
import com.mine.minechat.feature.workenv.LinuxEnvScreen
import com.mine.minechat.feature.workenv.WorkEnvDetailScreen
import com.mine.minechat.feature.workenv.WorkEnvScreen
import com.mine.minechat.feature.workenv.navigation.WorkEnvContainerRoute
import com.mine.minechat.feature.workenv.navigation.WorkEnvDetailRoute
import com.mine.minechat.feature.workenv.navigation.WorkEnvLinuxRoute
import com.mine.minechat.feature.workenv.navigation.WorkEnvRoute
import com.mine.minechat.feature.worldbook.navigation.WorldBookRoute

/**
 * 设置家族 entry 装配（自 AppNavHost 拆出，300 行硬上限；拆分模式同 [assistantEntries]）：
 * 个性化四子页（偏好外观/聊天/通用/调试）+ 主题/字体配置与新建 + 本地工具/MCP + 知识库两页 + 工作环境三页 + 数据详情两页 + 提供商两页 +
 * 抓包/日志两调试页。设置主页跳助手/预设/世界书/正则的落点 entry 在 [assistantEntries] /
 * [tavernEntries]，此处只引用其路由对象。
 *
 * **设置主页自 2026-09-23 起不再是一条 entry**（用户拍板「setting 归 home」第二步）：它降为 home 的
 * 一个页签，页面内容经 [HomeSettingsSlot] 注入 home 容器（app 壳是唯一同时认识两边的模块）。
 * 上面那批子页仍是独立 entry，推出去时整幅盖住 home 底栏。
 */
internal fun EntryProviderScope<NavKey>.settingsEntries(backStack: NavBackStack<NavKey>) {
    entry<LocalToolsRoute> {
        LocalToolsScreen(
            onBack = { backStack.removeLastOrNull() },
            onToolSetClick = { groupId -> backStack.add(LocalToolsDetailRoute(groupId)) },
        )
    }
    entry<LocalToolsDetailRoute> { key ->
        LocalToolsDetailScreen(
            groupId = key.groupId,
            onBack = { backStack.removeLastOrNull() },
            // 设置按钮仅 Hanime1 组显示（页面内按 groupId 判断），跳工具级配置页（Cookie）
            onSettingsClick = { backStack.add(HanimeSettingsRoute) },
        )
    }
    entry<HanimeSettingsRoute> {
        HanimeSettingsScreen(
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<McpServersRoute> {
        McpServersScreen(
            onBack = { backStack.removeLastOrNull() },
            onServerClick = { id -> backStack.add(McpServerDetailRoute(id)) },
        )
    }
    entry<McpServerDetailRoute> { key ->
        McpServerDetailScreen(
            serverId = key.serverId,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<KnowledgeRoute> {
        KnowledgeBaseScreen(
            onBack = { backStack.removeLastOrNull() },
            onKnowledgeBaseClick = { id -> backStack.add(KnowledgeDetailRoute(kbId = id)) },
        )
    }
    entry<KnowledgeDetailRoute> { key ->
        KnowledgeDetailScreen(
            kbId = key.kbId,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<MemoryRoute> {
        MemoryScreen(
            onBack = { backStack.removeLastOrNull() },
            onFileClick = { name, category ->
                backStack.add(MemoryFileEditRoute(name = name, category = category.name.lowercase(), scope = "global"))
            },
        )
    }
    entry<MemoryFileEditRoute> { key ->
        MemoryFileEditScreen(
            name = key.name,
            category = key.category,
            scope = key.scope,
            assistantId = key.assistantId,
            sessionId = key.sessionId,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<WorkEnvRoute> {
        WorkEnvScreen(
            onBack = { backStack.removeLastOrNull() },
            onWorkEnvClick = { id -> backStack.add(WorkEnvDetailRoute(envId = id)) },
            onLinuxEnvClick = { backStack.add(WorkEnvLinuxRoute) },
        )
    }
    entry<WorkEnvDetailRoute> { key ->
        WorkEnvDetailScreen(
            envId = key.envId,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<WorkEnvLinuxRoute> {
        LinuxEnvScreen(
            onBack = { backStack.removeLastOrNull() },
            onContainerClick = { id -> backStack.add(WorkEnvContainerRoute(imageId = id)) },
        )
    }
    entry<WorkEnvContainerRoute> { key ->
        ContainerDetailScreen(
            imageId = key.imageId,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<DataDetailsRoute> {
        DataDetailsScreen(
            onBack = { backStack.removeLastOrNull() },
            onAssistantUsageClick = { backStack.add(AssistantUsageRoute) },
        )
    }
    entry<AssistantUsageRoute> {
        AssistantUsageScreen(onBack = { backStack.removeLastOrNull() })
    }
    entry<DataManageRoute> {
        DataManageScreen(onBack = { backStack.removeLastOrNull() })
    }
    entry<NetworkCaptureRoute> {
        NetworkCaptureScreen(onBack = { backStack.removeLastOrNull() })
    }
    entry<LogcatRoute> {
        LogcatScreen(onBack = { backStack.removeLastOrNull() })
    }
    entry<SettingsPreferencesRoute> {
        SettingsPreferencesScreen(
            onBack = { backStack.removeLastOrNull() },
            onVisualClick = { backStack.add(PreferenceVisualRoute) },
            onChatClick = { backStack.add(PreferenceChatRoute) },
            onGeneralClick = { backStack.add(PreferenceGeneralRoute) },
            onDebugClick = { backStack.add(PreferenceDebugRoute) },
        )
    }
    entry<PreferenceVisualRoute> {
        PreferenceVisualScreen(
            onBack = { backStack.removeLastOrNull() },
            onThemeConfigClick = { backStack.add(SettingsThemeConfigRoute) },
            onFontConfigClick = { backStack.add(SettingsFontConfigRoute) },
        )
    }
    entry<PreferenceChatRoute> {
        PreferenceChatScreen(onBack = { backStack.removeLastOrNull() })
    }
    entry<PreferenceGeneralRoute> {
        PreferenceGeneralScreen(onBack = { backStack.removeLastOrNull() })
    }
    entry<PreferenceDebugRoute> {
        PreferenceDebugScreen(onBack = { backStack.removeLastOrNull() })
    }
    entry<SettingsThemeConfigRoute> {
        SettingsThemeConfigScreen(
            onBack = { backStack.removeLastOrNull() },
            onCreateClick = { mode -> backStack.add(SettingsThemeCreateRoute(colorMode = mode)) },
            onEditClick = { id -> backStack.add(SettingsThemeCreateRoute(themeId = id)) },
        )
    }
    entry<SettingsThemeCreateRoute> { key ->
        SettingsThemeCreateScreen(
            themeId = key.themeId,
            colorMode = key.colorMode,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<SettingsFontConfigRoute> {
        SettingsFontConfigScreen(
            onBack = { backStack.removeLastOrNull() },
            onCreateClick = { backStack.add(SettingsFontCreateRoute()) },
            onEditClick = { id -> backStack.add(SettingsFontCreateRoute(fontGroupId = id)) },
        )
    }
    entry<SettingsFontCreateRoute> { key ->
        SettingsFontCreateScreen(
            fontGroupId = key.fontGroupId,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<ProviderRoute> {
        ProviderScreen(
            onBack = { backStack.removeLastOrNull() },
            onProviderClick = { id -> backStack.add(ProviderDetailRoute(providerId = id)) },
        )
    }
    entry<ProviderDetailRoute> { key ->
        ProviderDetailScreen(
            providerId = key.providerId,
            onBack = { backStack.removeLastOrNull() },
        )
    }
}

/**
 * 设置主页内容注入点（2026-09-23 用户拍板「setting 归 home」第二步）。
 *
 * home 的双页签容器（[com.mine.minechat.feature.home.HomeScreen]）通过 `settingsSlot` 收下本函数
 * 渲染出的内容 —— 这是**架构接缝**而非普通装配：设置页实现在 feature/settings，home 在 feature/home，
 * 二者**禁止互相依赖**（CLAUDE.md 架构铁律），只有 app 壳同时认识两边，故接线必须落在这里。
 *
 * [pushSubPage] 由 app 壳提供（内部先压「缩放转场对」闸门再入栈），**刻意不收 backStack**：
 * 子页推在 home 之上属非缩放对，若让本函数自己 `backStack.add`，闸门就得在这 14 个入口各写一遍
 * ——收成一个入参后只写一次，将来新增入口自动正确（协议见 AppNavHost 类 KDoc）。
 *
 * 顶部用户头（2026-09-24 自 chat 抽屉迁入 feature/settings）也经 [pushSubPage] 推资料页
 * （[UserProfileRoute]，feature/userprofile）——资料页自此唯一入口在设置页签，chat 不再直达。
 *
 * 无 `onBack`：设置页签没有顶栏返回键，进出走 home 底栏左右两槽。
 */
@Composable
internal fun HomeSettingsSlot(
    pushSubPage: (NavKey) -> Unit,
    bottomOverlayInset: Dp = 0.dp,
) {
    SettingsScreen(
        // 2026-10-19 ③悬浮：home 底栏已改悬浮盖板（内容全出血从栏底滚过）——设置页签按此值
        // 垫滚动末端内衬（最后一项滚出栏顶之上）；0 = 独立预览/无悬浮栏场景
        bottomOverlayInset = bottomOverlayInset,
        onUserProfileClick = { pushSubPage(UserProfileRoute) },
        onPreferencesClick = { pushSubPage(SettingsPreferencesRoute) },
        onProviderClick = { pushSubPage(ProviderRoute) },
        onAssistantClick = { pushSubPage(AssistantRoute) },
        onPresetClick = { pushSubPage(PresetRoute) },
        onWorldBookClick = { pushSubPage(WorldBookRoute) },
        onRegexClick = { pushSubPage(RegexGroupRoute) },
        onDataUsageClick = { pushSubPage(DataDetailsRoute) },
        onDataManageClick = { pushSubPage(DataManageRoute) },
        onToolsClick = { pushSubPage(LocalToolsRoute) },
        onMcpClick = { pushSubPage(McpServersRoute) },
        onKnowledgeClick = { pushSubPage(KnowledgeRoute) },
        onMemoryClick = { pushSubPage(MemoryRoute) },
        onWorkEnvClick = { pushSubPage(WorkEnvRoute) },
        onNetcaptureClick = { pushSubPage(NetworkCaptureRoute) },
        onLogcatClick = { pushSubPage(LogcatRoute) },
    )
}
