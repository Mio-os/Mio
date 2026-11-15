package com.mine.minechat.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.mine.minechat.feature.assistant.navigation.AssistantRoute
import com.mine.minechat.feature.automation.navigation.AutomationRoute
import com.mine.minechat.feature.flow.navigation.FlowRoute
import com.mine.minechat.feature.globalconfig.navigation.GlobalConfigRoute
import com.mine.minechat.feature.knowledge.KnowledgeBaseScreen
import com.mine.minechat.feature.knowledge.navigation.KnowledgeDetailRoute
import com.mine.minechat.feature.memory.MemoryScreen
import com.mine.minechat.feature.memory.navigation.MemoryFileEditRoute
import com.mine.minechat.feature.provider.navigation.ProviderRoute
import com.mine.minechat.feature.settings.AssistantConfigScreen
import com.mine.minechat.feature.settings.ExecutionScreen
import com.mine.minechat.feature.settings.KnowledgeMemoryScreen
import com.mine.minechat.feature.settings.KnowledgeMemoryViewModel
import com.mine.minechat.feature.settings.ModelServicesScreen
import com.mine.minechat.feature.settings.navigation.AssistantConfigRoute
import com.mine.minechat.feature.settings.navigation.ExecutionRoute
import com.mine.minechat.feature.settings.navigation.KnowledgeMemoryRoute
import com.mine.minechat.feature.settings.navigation.ModelServicesRoute
import com.mine.minechat.feature.voice.navigation.VoiceRoute
import com.mine.minechat.feature.chat.navigation.SubagentChatRoute
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

internal fun EntryProviderScope<NavKey>.configurationHubEntries(
    backStack: NavBackStack<NavKey>,
    slots: DetailSnapshotSlots,
) {
    entry<ModelServicesRoute> {
        ModelServicesScreen(
            onBack = { backStack.removeLastOrNull() },
            onProviderClick = { backStack.add(ProviderRoute) },
            onVoiceClick = { backStack.add(VoiceRoute) },
        )
    }
    entry<AssistantConfigRoute> {
        AssistantConfigScreen(
            onBack = { backStack.removeLastOrNull() },
            onAssistantClick = { backStack.add(AssistantRoute) },
            onGlobalConfigClick = { backStack.add(GlobalConfigRoute) },
            onPresetClick = { backStack.add(PromptInjectionRoute) },
        )
    }
    entry<ExecutionRoute> {
        ExecutionScreen(
            onBack = { backStack.removeLastOrNull() },
            onAutomationClick = { backStack.add(AutomationRoute()) },
            onFlowClick = { backStack.add(FlowRoute) },
        )
    }
    entry<KnowledgeMemoryRoute> { route ->
        KnowledgeMemoryEntry(route, backStack, slots)
    }
}

@Composable
private fun KnowledgeMemoryEntry(
    route: KnowledgeMemoryRoute,
    backStack: NavBackStack<NavKey>,
    slots: DetailSnapshotSlots,
) {
    val model: KnowledgeMemoryViewModel = koinViewModel { parametersOf(route.initialTab) }
    val state by model.uiState.collectAsStateWithLifecycle()
    KnowledgeBaseScreen(
        onKnowledgeBaseClick = { knowledge ->
            slots.knowledgeBase.value = knowledge
            backStack.add(KnowledgeDetailRoute(knowledge.id))
        },
        page = { createKnowledge, knowledgeContent ->
            MemoryScreen(
                onFileClick = { file ->
                    slots.memoryFile.value = file
                    backStack.add(MemoryFileEditRoute(file.name, file.category.name.lowercase(), scope = "global"))
                },
                onOpenMemorySession = { backStack.add(SubagentChatRoute(it)) },
                page = { createMemory, memoryContent ->
                    KnowledgeMemoryScreen(
                        state = state,
                        onTabSelect = model::selectTab,
                        onBack = { backStack.removeLastOrNull() },
                        onCreateKnowledge = createKnowledge,
                        onCreateMemory = createMemory,
                        knowledgeContent = knowledgeContent,
                        memoryContent = memoryContent,
                    )
                },
            )
        },
    )
}
