package com.mine.mio.navigation

import android.app.Activity
import android.media.projection.MediaProjectionManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.mine.mio.core.editor.source.EditorSessionRegistry
import com.mine.mio.core.editor.ui.EditorSourcePage
import com.mine.mio.core.mobile.MobileCaptureController
import com.mine.mio.feature.assistant.navigation.AssistantRoute
import com.mine.mio.feature.datadetails.AssistantUsageScreen
import com.mine.mio.feature.datadetails.DataDetailsScreen
import com.mine.mio.feature.datadetails.navigation.AssistantUsageRoute
import com.mine.mio.feature.datadetails.navigation.DataDetailsRoute
import com.mine.mio.feature.datadetails.navigation.ImageGalleryRoute
import com.mine.mio.feature.datamanage.DataManageScreen
import com.mine.mio.feature.datamanage.navigation.DataManageRoute
import com.mine.mio.feature.settings.MediaSettingsRouteContent
import com.mine.mio.feature.settings.NodeSecurityScreen
import com.mine.mio.feature.settings.ServerNodesScreen
import com.mine.mio.feature.settings.navigation.MediaSettingsRoute
import com.mine.mio.feature.settings.navigation.NodeSecurityRoute
import com.mine.mio.feature.settings.navigation.ServerNodesRoute
import com.mine.mio.feature.globalconfig.GlobalConfigScreen
import com.mine.mio.feature.globalconfig.navigation.GlobalConfigRoute

import com.mine.mio.feature.automation.navigation.AutomationRoute
import com.mine.mio.feature.knowledge.KnowledgeBaseScreen
import com.mine.mio.feature.knowledge.KnowledgeDetailScreen
import com.mine.mio.feature.knowledge.KnowledgeDocumentScreen
import com.mine.mio.feature.knowledge.navigation.KnowledgeDetailRoute
import com.mine.mio.feature.knowledge.navigation.KnowledgeDocumentRoute
import com.mine.mio.feature.knowledge.navigation.KnowledgeRoute
import com.mine.mio.feature.logcat.LogcatScreen
import com.mine.mio.feature.logcat.navigation.LogcatRoute
import com.mine.mio.feature.memory.MemoryFileEditScreen
import com.mine.mio.feature.memory.MemoryScreen
import com.mine.mio.feature.memory.WorkspaceMemoryScreen
import com.mine.mio.feature.memory.navigation.MemoryFileEditRoute
import com.mine.mio.feature.memory.navigation.MemoryRoute
import com.mine.mio.feature.memory.navigation.WorkspaceMemoryRoute
import com.mine.mio.feature.netcapture.NetworkCaptureScreen
import com.mine.mio.feature.netcapture.NetworkLogDetailScreen
import com.mine.mio.feature.netcapture.navigation.NetworkCaptureRoute
import com.mine.mio.feature.netcapture.navigation.NetworkLogDetailRoute
import com.mine.mio.feature.preset.navigation.PresetDetailRoute
import com.mine.mio.feature.provider.navigation.ProviderRoute
import com.mine.mio.feature.regex.navigation.RegexRoute
import com.mine.mio.feature.settings.PermissionsScreen
import com.mine.mio.feature.settings.SettingsScreen
import com.mine.mio.feature.settings.navigation.PermissionsRoute
import com.mine.mio.feature.settings.navigation.SettingsPreferencesRoute
import com.mine.mio.feature.skill.navigation.SkillRoute
import com.mine.mio.feature.tools.navigation.ToolsHubRoute
import com.mine.mio.feature.userprofile.navigation.UserProfileRoute
import com.mine.mio.feature.container.ContainerDetailScreen
import com.mine.mio.feature.container.ContainerFileEditScreen
import com.mine.mio.feature.container.ContainerScreen
import com.mine.mio.feature.container.navigation.ContainerDetailRoute
import com.mine.mio.feature.container.navigation.ContainerFileEditRoute
import com.mine.mio.feature.container.navigation.ContainerRoute

// 设置家族 entry 装配：偏好/主题/字体/全局配置/工具/知识库/工作环境/数据/提供商/抓包/日志等子页。
// 设置主页本身降为 home 的一个页签，经 HomeSettingsSlot 注入；跳助手/预设/显示正则的 entry 在各自文件
internal fun EntryProviderScope<NavKey>.settingsEntries(
    backStack: NavBackStack<NavKey>,
    // 详情页首帧兜底快照槽：各列表点击先写值再 push，对应 entry 读值送屏（首帧即终态）
    slots: DetailSnapshotSlots,
    // NavHost 级编辑会话注册表（输入框放大 → 全屏编辑器跨 Entry 取源）
    editorSessions: EditorSessionRegistry,
) {
    entry<PromptInjectionRoute> { key ->
        PromptInjectionScreen(
            onBack = { backStack.popIfTop(key) },
            onPresetClick = { preset ->
                slots.preset.value = preset
                backStack.add(PresetDetailRoute(preset.id))
            },
            onGroupClick = { id -> backStack.add(RegexRoute(groupId = id)) },
        )
    }
    toolsEntries(backStack, slots) // 工具家族（工具集合/插件/本地工具/组设置/MCP，见 ToolsNavEntries.kt，守 300 硬门拆出）
    entry<KnowledgeRoute> { key ->
        KnowledgeBaseScreen(
            onBack = { backStack.popIfTop(key) },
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
            onBack = { backStack.popIfTop(key) },
            onOpenDocument = { doc -> backStack.add(KnowledgeDocumentRoute(doc.id, doc.name)) },
        )
    }
    entry<KnowledgeDocumentRoute> { key ->
        KnowledgeDocumentScreen(
            docId = key.docId,
            name = key.name,
            onBack = { backStack.popIfTop(key) },
        )
    }
    skillEntries(backStack) // 技能三页（列表/详情/文件编辑，见 SkillNavEntries.kt，守 300 硬门拆出）
    entry<MemoryRoute> { key ->
        MemoryScreen(
            onBack = { backStack.popIfTop(key) },
            onFileClick = { file ->
                slots.memoryFile.value = file
                backStack.add(MemoryFileEditRoute(name = file.name, category = file.category.name.lowercase(), scope = "global"))
            },
            // 点沉淀会话行 → 进该 MEMORY 子会话页（沉淀过程可回看可续话）
        )
    }
    entry<WorkspaceMemoryRoute> { key ->
        WorkspaceMemoryScreen(
            workspaceId = key.workspaceId,
            onBack = { backStack.popIfTop(key) },
            onFileClick = { file ->
                slots.memoryFile.value = file
                backStack.add(
                    MemoryFileEditRoute(
                        name = file.name,
                        category = file.category.name.lowercase(),
                        scope = "workspace",
                        workspaceId = key.workspaceId,
                    ),
                )
            },
        )
    }
    entry<MemoryFileEditRoute> { key ->
        MemoryFileEditScreen(
            name = key.name,
            category = key.category,
            scope = key.scope,
            workspaceId = key.workspaceId,
            fallback = slots.memoryFile.value,
            onBack = { backStack.popIfTop(key) },
        )
    }
    entry<ContainerRoute> { key ->
        ContainerScreen(
            onBack = { backStack.popIfTop(key) },
            onContainerClick = { container ->
                slots.container.value = container
                backStack.add(ContainerDetailRoute(envId = container.id))
            },
        )
    }
    entry<ContainerDetailRoute> { key ->
        ContainerDetailScreen(
            envId = key.envId,
            fallback = slots.container.value,
            onBack = { backStack.popIfTop(key) },
            // 文件页点文本文件 → 高级文本编辑页（不再走底部预览弹层）
            onOpenFile = { envId, relPath -> backStack.add(ContainerFileEditRoute(envId = envId, relPath = relPath)) },
        )
    }
    entry<ContainerFileEditRoute> { key ->
        ContainerFileEditScreen(
            envId = key.envId,
            relPath = key.relPath,
            onBack = { backStack.popIfTop(key) },
        )
    }
    // 通用文本编辑页（输入框放大入口）：从 NavHost 级注册表取源，编辑实时写回宿主。
    // 本页 Pop 只退出编辑器，不触发宿主页保存逻辑（宿主仍在栈里）。
    entry<TextEditorRoute> { key ->
        val source = remember(key.sessionId) { editorSessions.get(key.sessionId) }
        if (source == null) {
            // 源不在 = 会话已被清理（宿主已 Pop，或进程重建丢了内存会话）。
            // 不提供无归属的空白编辑面：直接退回，交由宿主原有机制处理。
            LaunchedEffect(key.sessionId) { backStack.popIfTop(key) }
        } else {
            EditorSourcePage(source = source, onBack = { backStack.popIfTop(key) })
        }
    }
    entry<DataDetailsRoute> { key ->
        DataDetailsScreen(
            onBack = { backStack.popIfTop(key) },
            onAssistantUsageClick = { backStack.add(AssistantUsageRoute) },
            onImagesClick = { backStack.add(ImageGalleryRoute) },
        )
    }
    entry<AssistantUsageRoute> { key ->
        AssistantUsageScreen(onBack = { backStack.popIfTop(key) })
    }
    imageGalleryEntries(backStack, slots)
    entry<MediaSettingsRoute> { key -> MediaSettingsRouteContent(onBack = { backStack.popIfTop(key) }) }
    entry<ServerNodesRoute> { key -> ServerNodesScreen(onBack = { backStack.popIfTop(key) }) }
    entry<NodeSecurityRoute> { key -> NodeSecurityScreen(onBack = { backStack.popIfTop(key) }) }
    entry<PermissionsRoute> { key ->
        val context = LocalContext.current
        val captureLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                result.data?.let { MobileCaptureController.start(context, result.resultCode, it) }
            }
        }
        PermissionsScreen(
            onBack = { backStack.popIfTop(key) },
            onEnableCaptureClick = {
                context.getSystemService(MediaProjectionManager::class.java)
                    ?.let { captureLauncher.launch(it.createScreenCaptureIntent()) }
            },
        )
    }
    entry<DataManageRoute> { key ->
        DataManageScreen(onBack = { backStack.popIfTop(key) })
    }
    entry<GlobalConfigRoute> { key ->
        GlobalConfigScreen(onBack = { backStack.popIfTop(key) })
    }
    automationEntries(backStack, slots)
    entry<NetworkCaptureRoute> { key ->
        NetworkCaptureScreen(
            onBack = { backStack.popIfTop(key) },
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
            onBack = { backStack.popIfTop(key) },
        )
    }
    entry<LogcatRoute> { key ->
        LogcatScreen(onBack = { backStack.popIfTop(key) })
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
        onServerNodesClick = { pushSubPage(ServerNodesRoute) },
        onNodeSecurityClick = { pushSubPage(NodeSecurityRoute) },
        onDataUsageClick = { pushSubPage(DataDetailsRoute) },
        onDataManageClick = { pushSubPage(DataManageRoute) },
        onMediaClick = { pushSubPage(MediaSettingsRoute) },
        onToolsClick = { pushSubPage(ToolsHubRoute) },
        onKnowledgeClick = { pushSubPage(KnowledgeRoute) },
        onSkillClick = { pushSubPage(SkillRoute) },
        onMemoryClick = { pushSubPage(MemoryRoute) },
        onContainerClick = { pushSubPage(ContainerRoute) },
        onAutomationClick = { pushSubPage(AutomationRoute()) },
        onPermissionsClick = { pushSubPage(PermissionsRoute) },
        onNetcaptureClick = { pushSubPage(NetworkCaptureRoute) },
        onLogcatClick = { pushSubPage(LogcatRoute) },
    )
}
