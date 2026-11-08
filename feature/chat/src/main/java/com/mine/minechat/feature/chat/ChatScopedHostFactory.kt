package com.mine.minechat.feature.chat

import android.app.Application
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.domain.repository.ToolDescriptionRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.domain.tool.ToolDispatcher
import com.mine.minechat.feature.chat.message.DisplaySkinSnapshotStore
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentPreheat
import org.koin.core.Koin

// 按会话创建页面作用域的 ChatGenerationHost（子代理页专用）：子代理页不抢全局选中，
// 用同一套生成管线装配独立宿主只服务当前子代理会话；依赖复用 Koin 单例，仅宿主/选中态是新的。
internal class ChatScopedHostFactory(private val koin: Koin) {

    // 按子会话缓存：页面退出再进不重开宿主，在飞生成与结算不被页面生命周期带走。
    internal data class ScopedHost(val selection: ChatSelection, val host: ChatGenerationHost)

    private val hosts = mutableMapOf<String, ScopedHost>()

    fun create(sessionId: String, selection: ChatSelection): ScopedHost =
        hosts.getOrPut(sessionId) { ScopedHost(selection, build(selection)) }

    private fun build(selection: ChatSelection): ChatGenerationHost = ChatGenerationHost(
        application = koin.get<Application>(),
        foreground = koin.get(),
        viewState = koin.get(),
        selection = selection,
        modelRepo = koin.get<ModelRepository>(),
        assistantRepo = koin.get<AssistantRepository>(),
        sessionRepo = koin.get<SessionRepository>(),
        messageRepo = koin.get<MessageRepository>(),
        settingsRepo = koin.get<SettingsRepository>(),
        agentEvents = koin.get(),
        skinSnapshots = koin.get<DisplaySkinSnapshotStore>(),
        richPreheat = koin.get<RichContentPreheat>(),
        providerRepo = lazy { koin.get<ProviderRepository>() },
        chatStreamRepo = lazy { koin.get<ChatStreamRepository>() },
        toolCatalog = lazy { koin.get<ToolCatalog>() },
        toolDispatcher = lazy { koin.get<ToolDispatcher>() },
        toolDescriptionRepo = lazy { koin.get<ToolDescriptionRepository>() },
        mcpServerRepo = lazy { koin.get<com.mine.minechat.core.domain.repository.McpServerRepository>() },
        revealRegistry = lazy { koin.get<com.mine.minechat.core.domain.tool.ToolRevealRegistry>() },
        promptAssembler = lazy { koin.get<ChatPromptAssembler>() },
        toolSettingsRepo = lazy { koin.get<com.mine.minechat.core.domain.repository.ToolSettingsRepository>() },
        consolidationScheduler = lazy { koin.get<MemoryConsolidationScheduler>() },
        sessionRecorder = lazy { koin.get<com.mine.minechat.core.session.SessionRecorder>() },
        feed = koin.get(),
    )
}