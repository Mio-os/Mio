package com.mine.mio.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import com.mine.mio.core.designsystem.component.LocalNavAnimatedVisibilityScope
import com.mine.mio.feature.assistant.AssistantAltGreetingsScreen
import com.mine.mio.feature.assistant.AssistantDetailScreen
import com.mine.mio.feature.assistant.AssistantPromptScreen
import com.mine.mio.feature.assistant.AssistantScreen
import com.mine.mio.feature.assistant.navigation.AssistantAltGreetingsRoute
import com.mine.mio.feature.assistant.navigation.AssistantDetailRoute
import com.mine.mio.feature.assistant.navigation.AssistantPromptRoute
import com.mine.mio.feature.assistant.navigation.AssistantRoute
import com.mine.mio.feature.memory.AssistantMemoryScreen
import com.mine.mio.feature.memory.navigation.AssistantMemoryRoute
import com.mine.mio.feature.memory.navigation.MemoryFileEditRoute
import com.mine.mio.feature.regex.navigation.RegexRoute

// 助手 feature 导航装配：列表 → 详情 → 角色卡 / 备用开场白 / 私有正则 / 记忆；运行配置已收归全局与会话二层。
internal fun EntryProviderScope<NavKey>.assistantEntries(
    backStack: NavBackStack<NavKey>,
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
            AssistantDetailScreen(
                assistantId = key.assistantId,
                onBack = { backStack.removeLastOrNull() },
                onCardClick = { a ->
                    slots.assistant.value = a
                    backStack.add(AssistantPromptRoute(a.id))
                },
                onRegexClick = { id -> backStack.add(RegexRoute(ownerAssistantId = id)) },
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
        )
    }
    entry<AssistantAltGreetingsRoute> { key ->
        AssistantAltGreetingsScreen(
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
