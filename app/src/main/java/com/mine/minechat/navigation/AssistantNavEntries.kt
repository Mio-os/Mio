package com.mine.minechat.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import com.mine.minechat.core.designsystem.component.LocalNavAnimatedVisibilityScope
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.feature.assistant.AssistantAltGreetingsScreen
import com.mine.minechat.feature.assistant.AssistantCardExtensionsScreen
import com.mine.minechat.feature.assistant.AssistantCardMetaScreen
import com.mine.minechat.feature.assistant.AssistantCardSystemScreen
import com.mine.minechat.feature.assistant.AssistantDetailScreen
import com.mine.minechat.feature.chat.navigation.SubagentChatRoute
import com.mine.minechat.feature.memory.AssistantMemoryScreen
import com.mine.minechat.feature.memory.navigation.AssistantMemoryRoute
import com.mine.minechat.feature.memory.navigation.MemoryFileEditRoute
import com.mine.minechat.feature.assistant.AssistantModelConfigScreen
import com.mine.minechat.feature.assistant.AssistantPromptScreen
import com.mine.minechat.feature.assistant.AssistantScreen
import com.mine.minechat.feature.assistant.AssistantSettingsScreen
import com.mine.minechat.feature.assistant.AssistantTavernBindingScreen
import com.mine.minechat.feature.assistant.navigation.AssistantAltGreetingsRoute
import com.mine.minechat.feature.assistant.navigation.AssistantCardExtensionsRoute
import com.mine.minechat.feature.assistant.navigation.AssistantCardMetaRoute
import com.mine.minechat.feature.assistant.navigation.AssistantCardSystemRoute
import com.mine.minechat.feature.assistant.navigation.AssistantDetailRoute
import com.mine.minechat.feature.assistant.navigation.AssistantModelConfigRoute
import com.mine.minechat.feature.assistant.navigation.AssistantPromptRoute
import com.mine.minechat.feature.assistant.navigation.AssistantRoute
import com.mine.minechat.feature.assistant.navigation.AssistantSettingsRoute
import com.mine.minechat.feature.assistant.navigation.AssistantTavernBindingRoute
import com.mine.minechat.feature.regex.navigation.RegexRoute
import com.mine.minechat.feature.tools.AssistantLocalToolsScreen
import com.mine.minechat.feature.tools.navigation.AssistantLocalToolsRoute
import com.mine.minechat.feature.worldbook.navigation.WorldBookDetailRoute
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

// 助手 feature 导航装配：列表 → 详情 → 模型配置/设置/系统提示词/提示工程/工具/记忆等子页；只有 app 壳认识 feature Screen
internal fun EntryProviderScope<NavKey>.assistantEntries(
    backStack: NavBackStack<NavKey>,
    // 详情页首帧兜底快照槽：AssistantMemoryRoute 点击先写值再 push（entry 渲染在 SettingsNavEntries）
    slots: DetailSnapshotSlots,
) {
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
            // 助手级世界书 = 单内置书：点击处 ensure（无则自动建）后直达书详情，不经列表页
            val scope = rememberCoroutineScope()
            val worldBookRepo = GlobalContext.get().get<WorldBookRepository>()
            AssistantDetailScreen(
                assistantId = key.assistantId,
                onBack = { backStack.removeLastOrNull() },
                onModelConfigClick = { a ->
                    slots.assistant.value = a
                    backStack.add(AssistantModelConfigRoute(a.id))
                },
                onSettingsClick = { a ->
                    slots.assistant.value = a
                    backStack.add(AssistantSettingsRoute(a.id))
                },
                onTavernBindingClick = { a ->
                    slots.assistant.value = a
                    backStack.add(AssistantTavernBindingRoute(a.id))
                },
                onCardClick = { a ->
                    slots.assistant.value = a
                    backStack.add(AssistantPromptRoute(a.id))
                },
                onWorldBookClick = { id ->
                    scope.launch {
                        backStack.add(WorldBookDetailRoute(worldBookRepo.ensurePrivateBook(id)))
                    }
                },
                onRegexClick = { id -> backStack.add(RegexRoute(ownerAssistantId = id)) },
                onToolsClick = { id -> backStack.add(AssistantLocalToolsRoute(id)) },
                onMemoryClick = { id -> backStack.add(AssistantMemoryRoute(assistantId = id)) },
            )
        }
    }
    entry<AssistantMemoryRoute> { key ->
        AssistantMemoryScreen(
            assistantId = key.assistantId,
            onBack = { backStack.removeLastOrNull() },
            onFileClick = { file ->
                slots.memoryFile.value = file
                backStack.add(
                    MemoryFileEditRoute(
                        name = file.name,
                        category = file.category.name.lowercase(),
                        scope = "assistant",
                        assistantId = key.assistantId,
                    ),
                )
            },
            // 点沉淀会话行 → 进该 MEMORY 子会话页（沉淀过程可回看可续话）
            onOpenMemorySession = { id -> backStack.add(SubagentChatRoute(id)) },
        )
    }
    entry<AssistantLocalToolsRoute> { key ->
        AssistantLocalToolsScreen(
            assistantId = key.assistantId,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<AssistantModelConfigRoute> { key ->
        AssistantModelConfigScreen(
            assistantId = key.assistantId,
            fallback = slots.assistant.value,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<AssistantSettingsRoute> { key ->
        SharedTransitionBridge {
            AssistantSettingsScreen(
                assistantId = key.assistantId,
                fallback = slots.assistant.value,
                onBack = { backStack.removeLastOrNull() },
            )
        }
    }
    entry<AssistantTavernBindingRoute> { key ->
        AssistantTavernBindingScreen(
            assistantId = key.assistantId,
            fallback = slots.assistant.value,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<AssistantPromptRoute> { key ->
        AssistantPromptScreen(
            assistantId = key.assistantId,
            fallback = slots.assistant.value,
            onBack = { backStack.removeLastOrNull() },
            onAltGreetingsClick = { a ->
                slots.assistant.value = a
                backStack.add(AssistantAltGreetingsRoute(a.id))
            },
            onExtensionsClick = { a ->
                slots.assistant.value = a
                backStack.add(AssistantCardExtensionsRoute(a.id))
            },
            onSystemClick = { a ->
                slots.assistant.value = a
                backStack.add(AssistantCardSystemRoute(a.id))
            },
            onMetaClick = { a ->
                slots.assistant.value = a
                backStack.add(AssistantCardMetaRoute(a.id))
            },
        )
    }
    entry<AssistantAltGreetingsRoute> { key ->
        AssistantAltGreetingsScreen(
            assistantId = key.assistantId,
            fallback = slots.assistant.value,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<AssistantCardExtensionsRoute> { key ->
        AssistantCardExtensionsScreen(
            assistantId = key.assistantId,
            fallback = slots.assistant.value,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<AssistantCardSystemRoute> { key ->
        AssistantCardSystemScreen(
            assistantId = key.assistantId,
            fallback = slots.assistant.value,
            onBack = { backStack.removeLastOrNull() },
        )
    }
    entry<AssistantCardMetaRoute> { key ->
        AssistantCardMetaScreen(
            assistantId = key.assistantId,
            fallback = slots.assistant.value,
            onBack = { backStack.removeLastOrNull() },
        )
    }
}

// 共享元素作用域桥：把 nav3 的 LocalNavAnimatedContentScope 注入 designsystem，
// 页面共享元素转场才能与全局 scope 配对飞行；只包用到共享元素的 entry
@Composable
internal fun SharedTransitionBridge(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalNavAnimatedVisibilityScope provides LocalNavAnimatedContentScope.current,
    ) {
        content()
    }
}
