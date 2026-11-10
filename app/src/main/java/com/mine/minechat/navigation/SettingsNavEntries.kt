package com.mine.minechat.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.mine.minechat.feature.assistant.navigation.AssistantRoute
import com.mine.minechat.feature.chat.navigation.SubagentChatRoute
import com.mine.minechat.feature.datadetails.AssistantUsageScreen
import com.mine.minechat.feature.datadetails.DataDetailsScreen
import com.mine.minechat.feature.datadetails.navigation.AssistantUsageRoute
import com.mine.minechat.feature.datadetails.navigation.DataDetailsRoute
import com.mine.minechat.feature.datamanage.DataManageScreen
import com.mine.minechat.feature.datamanage.navigation.DataManageRoute
import com.mine.minechat.feature.flow.FlowEditorScreen
import com.mine.minechat.feature.flow.FlowListScreen
import com.mine.minechat.feature.flow.navigation.FlowDetailRoute
import com.mine.minechat.feature.flow.navigation.FlowRoute
import com.mine.minechat.feature.globalconfig.GlobalConfigScreen
import com.mine.minechat.feature.globalconfig.navigation.GlobalConfigRoute

import com.mine.minechat.feature.automation.navigation.AutomationRoute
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
import com.mine.minechat.feature.netcapture.NetworkLogDetailScreen
import com.mine.minechat.feature.netcapture.navigation.NetworkCaptureRoute
import com.mine.minechat.feature.netcapture.navigation.NetworkLogDetailRoute
import com.mine.minechat.feature.preset.navigation.PresetDetailRoute
import com.mine.minechat.feature.preset.navigation.PresetRoute
import com.mine.minechat.feature.provider.navigation.ProviderRoute
import com.mine.minechat.feature.regex.navigation.RegexGroupRoute
import com.mine.minechat.feature.regex.navigation.RegexRoute
import com.mine.minechat.feature.settings.SettingsScreen
import com.mine.minechat.feature.settings.navigation.SettingsPreferencesRoute
import com.mine.minechat.feature.skill.navigation.SkillRoute
import com.mine.minechat.feature.tools.HanimeSettingsScreen
import com.mine.minechat.feature.tools.LocalToolsDetailScreen
import com.mine.minechat.feature.tools.LocalToolsScreen
import com.mine.minechat.feature.tools.McpServerDetailScreen
import com.mine.minechat.feature.tools.McpServersScreen
import com.mine.minechat.feature.tools.navigation.HanimeSettingsRoute
import com.mine.minechat.feature.tools.navigation.LocalToolsDetailRoute
import com.mine.minechat.feature.tools.ToolsHubScreen
import com.mine.minechat.feature.tools.navigation.LocalToolsRoute
import com.mine.minechat.feature.tools.navigation.McpServerDetailRoute
import com.mine.minechat.feature.tools.navigation.McpServersRoute
import com.mine.minechat.feature.tools.navigation.ToolsHubRoute
import com.mine.minechat.feature.tools.navigation.PluginPageRoute
import com.mine.minechat.feature.userprofile.navigation.UserProfileRoute
import com.mine.minechat.feature.voice.VoiceDetailScreen
import com.mine.minechat.feature.voice.VoiceScreen
import com.mine.minechat.feature.voice.navigation.VoiceDetailRoute
import com.mine.minechat.feature.voice.navigation.VoiceRoute
import com.mine.minechat.feature.workenv.WorkEnvDetailScreen
import com.mine.minechat.feature.workenv.WorkEnvScreen
import com.mine.minechat.feature.workenv.navigation.WorkEnvDetailRoute
import com.mine.minechat.feature.workenv.navigation.WorkEnvRoute
import com.mine.minechat.feature.worldbook.navigation.WorldBookDetailRoute
import com.mine.minechat.feature.worldbook.navigation.WorldBookRoute

// 设置家族 entry 装配：偏好/主题/字体/全局配置/工具/知识库/工作环境/数据/提供商/抓包/日志等子页。
// 设置主页本身降为 home 的一个页签，经 HomeSettingsSlot 注入；跳助手/预设/世界书/正则的 entry 在各自文件
internal fun EntryProviderScope<NavKey>.settingsEntries(
    backStack: NavBackStack<NavKey>,
    // 详情页首帧兜底快照槽：各列表点击先写值再 push，对应 entry 读值送屏（首帧即终态）
    slots: DetailSnapshotSlots,
) {
    entry<PromptInjectionRoute> {
        PromptInjectionScreen(
            onBack = { backStack.removeLastOrNull() },
            onPresetClick = { preset ->
                slots.preset.value = preset
                backStack.add(PresetDetailRoute(preset.id))
            },
            onBookClick = { book ->
                slots.worldBook.value = book
                backStack.add(WorldBookDetailRoute(book.id))
            },
            onGroupClick = { id -> backStack.add(RegexRoute(groupId = id)) },
        )
    }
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
        com.mine.minechat.feature.tools.PluginDetailScreen(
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
    entry<KnowledgeRoute> {
        KnowledgeBaseScreen(
            onBack = { backStack.removeLastOrNull() },
            onKnowledgeBaseClick = { kb ->
                slots.knowledgeBase.value = kb
                backStack.add(KnowledgeDetailRoute(kbId = kb.id))
            },
        )
    }
    entry<KnowledgeDetailRoute> { key ->
        KnowledgeDetailScreen(
            kbId = key.kbId,
            fallback = slots.knowledgeBase.value,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    skillEntries(backStack) // 技能三页（列表/详情/文件编辑，见 SkillNavEntries.kt，守 300 硬门拆出）
    entry<MemoryRoute> {
        MemoryScreen(
            onBack = { backStack.removeLastOrNull() },
            onFileClick = { file ->
                slots.memoryFile.value = file
                backStack.add(MemoryFileEditRoute(name = file.name, category = file.category.name.lowercase(), scope = "global"))
            },
            // 点沉淀会话行 → 进该 MEMORY 子会话页（沉淀过程可回看可续话）
            onOpenMemorySession = { id -> backStack.add(SubagentChatRoute(id)) },
        )
    }
    entry<MemoryFileEditRoute> { key ->
        MemoryFileEditScreen(
            name = key.name,
            category = key.category,
            scope = key.scope,
            assistantId = key.assistantId,
            sessionId = key.sessionId,
            fallback = slots.memoryFile.value,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<WorkEnvRoute> {
        WorkEnvScreen(
            onBack = { backStack.removeLastOrNull() },
            onWorkEnvClick = { env ->
                slots.workEnv.value = env
                backStack.add(WorkEnvDetailRoute(envId = env.id))
            },
        )
    }
    entry<WorkEnvDetailRoute> { key ->
        WorkEnvDetailScreen(
            envId = key.envId,
            fallback = slots.workEnv.value,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<FlowRoute> {
        FlowListScreen(
            onBack = { backStack.removeLastOrNull() },
            onFlowClick = { flow ->
                slots.flow.value = flow
                backStack.add(FlowDetailRoute(flowId = flow.id))
            },
        )
    }
    entry<FlowDetailRoute> { key ->
        FlowEditorScreen(
            flowId = key.flowId,
            fallback = slots.flow.value,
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
    entry<GlobalConfigRoute> {
        GlobalConfigScreen(onBack = { backStack.removeLastOrNull() })
    }
    automationEntries(backStack, slots) // 自动化三页（列表/详情/编辑器，见 AutomationNavEntries.kt）
    entry<VoiceRoute> {
        VoiceScreen(
            onBack = { backStack.removeLastOrNull() },
            onOpenProfile = { profile ->
                slots.voiceProfile.value = profile
                backStack.add(VoiceDetailRoute(profileId = profile.id))
            },
        )
    }
    entry<VoiceDetailRoute> { key ->
        VoiceDetailScreen(
            profileId = key.profileId,
            fallback = slots.voiceProfile.value,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<NetworkCaptureRoute> {
        NetworkCaptureScreen(
            onBack = { backStack.removeLastOrNull() },
            onEntryClick = { entry ->
                slots.networkLog.value = entry
                backStack.add(NetworkLogDetailRoute(entryId = entry.id))
            },
        )
    }
    entry<NetworkLogDetailRoute> { key ->
        NetworkLogDetailScreen(
            entryId = key.entryId,
            fallback = slots.networkLog.value,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<LogcatRoute> {
        LogcatScreen(onBack = { backStack.removeLastOrNull() })
    }
    preferenceEntries(backStack) // 偏好域（外观/聊天/布局/通用/调试 + 主题/字体配置与新建，见 SettingsPreferenceNavEntries.kt）
    providerEntries(backStack, slots) // 提供商三页（列表/详情/模型编辑，见 ProviderNavEntries.kt，守 300 硬门）
}

// 设置主页内容注入点：feature/settings 与 feature/home 禁止互依赖，接线必须落 app 壳。
// pushSubPage 由壳层提供（内部先压缩放对闸门再入栈），子页推栈只写一次；无 onBack（进出走 home 底栏）
@Composable
internal fun HomeSettingsSlot(
    pushSubPage: (NavKey) -> Unit,
    bottomOverlayInset: Dp = 0.dp,
) {
    SettingsScreen(
        // 悬浮底栏场景按此值垫滚动末端内衬；0 = 独立预览/无悬浮栏场景
        bottomOverlayInset = bottomOverlayInset,
        onUserProfileClick = { pushSubPage(UserProfileRoute) },
        onPreferencesClick = { pushSubPage(SettingsPreferencesRoute) },
        onGlobalConfigClick = { pushSubPage(GlobalConfigRoute) },
        onProviderClick = { pushSubPage(ProviderRoute) },
        onAssistantClick = { pushSubPage(AssistantRoute) },
        onPresetClick = { pushSubPage(PromptInjectionRoute) },
        onDataUsageClick = { pushSubPage(DataDetailsRoute) },
        onDataManageClick = { pushSubPage(DataManageRoute) },
        onToolsClick = { pushSubPage(ToolsHubRoute) },
        onKnowledgeClick = { pushSubPage(KnowledgeRoute) },
        onSkillClick = { pushSubPage(SkillRoute) },
        onMemoryClick = { pushSubPage(MemoryRoute) },
        onWorkEnvClick = { pushSubPage(WorkEnvRoute) },
        onVoiceClick = { pushSubPage(VoiceRoute) },
        onFlowClick = { pushSubPage(FlowRoute) },
        onAutomationClick = { pushSubPage(AutomationRoute()) },
        onNetcaptureClick = { pushSubPage(NetworkCaptureRoute) },
        onLogcatClick = { pushSubPage(LogcatRoute) },
    )
}
