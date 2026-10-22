package com.mine.minechat.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import com.mine.minechat.core.designsystem.component.LocalNavAnimatedVisibilityScope
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.feature.assistant.AssistantAltGreetingsScreen
import com.mine.minechat.feature.assistant.AssistantCardExtensionsScreen
import com.mine.minechat.feature.assistant.AssistantCardMetaScreen
import com.mine.minechat.feature.assistant.AssistantCardSystemScreen
import com.mine.minechat.feature.assistant.AssistantDetailScreen
import com.mine.minechat.feature.memory.AssistantMemoryScreen
import com.mine.minechat.feature.memory.SessionMemoryScreen
import com.mine.minechat.feature.memory.navigation.AssistantMemoryRoute
import com.mine.minechat.feature.memory.navigation.MemoryFileEditRoute
import com.mine.minechat.feature.memory.navigation.SessionMemoryRoute
import com.mine.minechat.feature.assistant.AssistantModelConfigScreen
import com.mine.minechat.feature.assistant.AssistantPromptScreen
import com.mine.minechat.feature.assistant.AssistantScreen
import com.mine.minechat.feature.assistant.AssistantSettingsScreen
import com.mine.minechat.feature.assistant.AssistantSystemPromptScreen
import com.mine.minechat.feature.assistant.AssistantTavernBindingScreen
import com.mine.minechat.feature.assistant.AssistantThinkingScreen
import com.mine.minechat.feature.assistant.navigation.AssistantAltGreetingsRoute
import com.mine.minechat.feature.assistant.navigation.AssistantCardExtensionsRoute
import com.mine.minechat.feature.assistant.navigation.AssistantCardMetaRoute
import com.mine.minechat.feature.assistant.navigation.AssistantCardSystemRoute
import com.mine.minechat.feature.assistant.navigation.AssistantDetailRoute
import com.mine.minechat.feature.assistant.navigation.AssistantModelConfigRoute
import com.mine.minechat.feature.assistant.navigation.AssistantPromptRoute
import com.mine.minechat.feature.assistant.navigation.AssistantRoute
import com.mine.minechat.feature.assistant.navigation.AssistantSettingsRoute
import com.mine.minechat.feature.assistant.navigation.AssistantSystemPromptRoute
import com.mine.minechat.feature.assistant.navigation.AssistantTavernBindingRoute
import com.mine.minechat.feature.assistant.navigation.AssistantThinkingRoute
import com.mine.minechat.feature.regex.navigation.RegexRoute
import com.mine.minechat.feature.tools.AssistantLocalToolsScreen
import com.mine.minechat.feature.tools.AssistantMcpToolsScreen
import com.mine.minechat.feature.tools.SessionLocalToolsScreen
import com.mine.minechat.feature.tools.SessionMcpToolsScreen
import com.mine.minechat.feature.tools.navigation.AssistantLocalToolsRoute
import com.mine.minechat.feature.tools.navigation.AssistantMcpToolsRoute
import com.mine.minechat.feature.tools.navigation.SessionLocalToolsRoute
import com.mine.minechat.feature.tools.navigation.SessionMcpToolsRoute
import com.mine.minechat.feature.worldbook.navigation.WorldBookDetailRoute
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

/**
 * 助手 feature 导航装配：列表 → 详情 → 模型配置（→ 思考）/ 助手设置 / 系统提示词 /
 * 提示工程（角色卡 V2 四子页 + 备选问候语）/ 工具（本地工具 / MCP 页签合一页，深链 initialTab）。
 * 从 AppNavHost 拆出（300 行硬上限）；红线不变：只有 app 壳认识 feature Screen。
 */
internal fun EntryProviderScope<NavKey>.assistantEntries(backStack: NavBackStack<NavKey>) {
    entry<AssistantRoute> {
        SharedTransitionBridge {
            AssistantScreen(
                onBack = { backStack.removeLastOrNull() },
                onCreateClick = { backStack.add(AssistantDetailRoute()) },
                onAssistantClick = { id -> backStack.add(AssistantDetailRoute(assistantId = id)) },
            )
        }
    }
    entry<AssistantDetailRoute> { key ->
        SharedTransitionBridge {
            // 助手级世界书 = 单内置书（对齐 ST 一卡一书）：点击处 ensure（无则自动建）
            // 后直达书详情，不经列表页；正则仍复用全局 entry（ownerAssistantId 非 null = 私有）
            val scope = rememberCoroutineScope()
            val worldBookRepo = GlobalContext.get().get<WorldBookRepository>()
            AssistantDetailScreen(
                assistantId = key.assistantId,
                onBack = { backStack.removeLastOrNull() },
                onModelConfigClick = { id -> backStack.add(AssistantModelConfigRoute(id)) },
                onSettingsClick = { id -> backStack.add(AssistantSettingsRoute(id)) },
                onTavernBindingClick = { id -> backStack.add(AssistantTavernBindingRoute(id)) },
                onSystemPromptClick = { id -> backStack.add(AssistantSystemPromptRoute(id)) },
                onCardClick = { id -> backStack.add(AssistantPromptRoute(id)) },
                onWorldBookClick = { id ->
                    scope.launch {
                        backStack.add(WorldBookDetailRoute(worldBookRepo.ensurePrivateBook(id)))
                    }
                },
                onRegexClick = { id -> backStack.add(RegexRoute(ownerAssistantId = id)) },
                onToolsClick = { id -> backStack.add(AssistantLocalToolsRoute(id)) },
                onMcpClick = { id -> backStack.add(AssistantMcpToolsRoute(id)) },
                onMemoryClick = { id -> backStack.add(AssistantMemoryRoute(assistantId = id)) },
            )
        }
    }
    entry<AssistantMemoryRoute> { key ->
        AssistantMemoryScreen(
            assistantId = key.assistantId,
            onBack = { backStack.removeLastOrNull() },
            onFileClick = { name, category ->
                backStack.add(
                    MemoryFileEditRoute(
                        name = name,
                        category = category.name.lowercase(),
                        scope = "assistant",
                        assistantId = key.assistantId,
                    ),
                )
            },
        )
    }
    // 会话记忆页（#55）：入口 = 聊天配置面板记忆 tile；文件编辑走 scope="session"（sessionId 由页面上抛）
    entry<SessionMemoryRoute> {
        SessionMemoryScreen(
            onBack = { backStack.removeLastOrNull() },
            onFileClick = { sessionId, name, category ->
                backStack.add(
                    MemoryFileEditRoute(
                        name = name,
                        category = category.name.lowercase(),
                        scope = "session",
                        sessionId = sessionId,
                    ),
                )
            },
        )
    }
    entry<AssistantLocalToolsRoute> { key ->
        AssistantLocalToolsScreen(
            assistantId = key.assistantId,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<AssistantMcpToolsRoute> { key ->
        AssistantMcpToolsScreen(
            assistantId = key.assistantId,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    // 会话版工具两页（#54）：读写当前会话 config 快照，入口 = 聊天配置面板「工具」两胶囊
    entry<SessionLocalToolsRoute> {
        SessionLocalToolsScreen(onBack = { backStack.removeLastOrNull() })
    }
    entry<SessionMcpToolsRoute> {
        SessionMcpToolsScreen(onBack = { backStack.removeLastOrNull() })
    }
    entry<AssistantModelConfigRoute> { key ->
        AssistantModelConfigScreen(
            assistantId = key.assistantId,
            onBack = { backStack.removeLastOrNull() },
            onThinkingClick = { id -> backStack.add(AssistantThinkingRoute(id)) },
        )
    }
    entry<AssistantThinkingRoute> { key ->
        AssistantThinkingScreen(
            assistantId = key.assistantId,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<AssistantSettingsRoute> { key ->
        SharedTransitionBridge {
            AssistantSettingsScreen(
                assistantId = key.assistantId,
                onBack = { backStack.removeLastOrNull() },
            )
        }
    }
    entry<AssistantTavernBindingRoute> { key ->
        AssistantTavernBindingScreen(
            assistantId = key.assistantId,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<AssistantSystemPromptRoute> { key ->
        AssistantSystemPromptScreen(
            assistantId = key.assistantId,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<AssistantPromptRoute> { key ->
        AssistantPromptScreen(
            assistantId = key.assistantId,
            onBack = { backStack.removeLastOrNull() },
            onAltGreetingsClick = { id -> backStack.add(AssistantAltGreetingsRoute(id)) },
            onExtensionsClick = { id -> backStack.add(AssistantCardExtensionsRoute(id)) },
            onSystemClick = { id -> backStack.add(AssistantCardSystemRoute(id)) },
            onMetaClick = { id -> backStack.add(AssistantCardMetaRoute(id)) },
        )
    }
    entry<AssistantAltGreetingsRoute> { key ->
        AssistantAltGreetingsScreen(
            assistantId = key.assistantId,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<AssistantCardExtensionsRoute> { key ->
        AssistantCardExtensionsScreen(
            assistantId = key.assistantId,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<AssistantCardSystemRoute> { key ->
        AssistantCardSystemScreen(
            assistantId = key.assistantId,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<AssistantCardMetaRoute> { key ->
        AssistantCardMetaScreen(
            assistantId = key.assistantId,
            onBack = { backStack.removeLastOrNull() },
        )
    }
}

/**
 * 共享元素作用域桥：把当前 Nav 页面的 AnimatedVisibilityScope（nav3 的
 * [LocalNavAnimatedContentScope]）注入 designsystem 的 [LocalNavAnimatedVisibilityScope]，
 * 页面里的 sharedElementTransition / sharedBoundsTransition 才能与全局 scope 配对飞行。
 * 只包用了共享元素的 entry（助手列表 / 详情 / 设定三页 + 主页 / 用户资料页，后两页在 AppNavHost
 * 装配；主页桥 2026-09-24 自聊天页迁入——设置页签用户头 ↔ 资料页飞行，聊天页 UserBar 已迁出），
 * 其余 entry 不付桥接成本。
 */
@Composable
internal fun SharedTransitionBridge(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalNavAnimatedVisibilityScope provides LocalNavAnimatedContentScope.current,
    ) {
        content()
    }
}
