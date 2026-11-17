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
        hosts.getOrPut(sessionId) { ScopedHost(selection, build(selection, sessionId)) }

    fun find(sessionId: String?): ChatGenerationHost? = sessionId?.let { hosts[it]?.host }

    private fun build(selection: ChatSelection, sessionId: String): ChatGenerationHost {
        // 外派轮观察面（子代理页）：父代理派发的轮跑在 app 单例内核上（本页自建内核只负责页内发送），
        // 页面订阅那一份才看得到逐字/相位/步进；收口回读时间线走宿主缓存（外派轮落库不经本宿主 writer）。
        var host: ChatGenerationHost? = null
        val kernel = koin.get<com.mine.minechat.core.kernel.AgentKernel>()
        val observed = ObservedTurnLive(
            kernel = kernel,
            sessionId = sessionId,
            onTimelineChanged = { host?.sessions?.reload(sessionId, retryIfWindowChanged = true) },
        )
        return ChatGenerationHost(
            application = koin.get<Application>(),
            foreground = koin.get(),
            viewState = koin.get(),
            selection = selection,
            // 作用域宿主自建独立内核实例（T9.4 起主内核是 app 单例；作用域各持内核是既有语义——
            // 子代理页的发送/排队走自己的内核与执行体接线，互不覆写主宿主）
            turnKernel = createTurnKernel(
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate),
                koin.get<Application>().filesDir,
            ),
            modelRepo = koin.get<ModelRepository>(),
            assistantRepo = koin.get<AssistantRepository>(),
            sessionRepo = koin.get<SessionRepository>(),
            taskResolver = koin.get(),
            contextBudget = koin.get(),
            messageRepo = koin.get<MessageRepository>(),
            settingsRepo = koin.get<SettingsRepository>(),
            postSubagentReceipt = kernel::postSubagentReceipt,
            skinSnapshots = koin.get<DisplaySkinSnapshotStore>(),
            richPreheat = koin.get<RichContentPreheat>(),
            finalMarkdown = koin.get(),
            providerRepo = lazy { koin.get<ProviderRepository>() },
            chatStreamRepo = lazy { koin.get<ChatStreamRepository>() },
            toolCatalog = lazy { koin.get<ToolCatalog>() },
            toolDispatcher = lazy { koin.get<ToolDispatcher>() },
            toolDescriptionRepo = lazy { koin.get<ToolDescriptionRepository>() },
            mcpServerRepo = lazy { koin.get<com.mine.minechat.core.domain.repository.McpServerRepository>() },
            revealRegistry = lazy { koin.get<com.mine.minechat.core.domain.tool.ToolRevealRegistry>() },
            promptAssembler = lazy { koin.get<ChatPromptAssembler>() },
            // 唯一在用事件 = turn_finished（Rounds 触发器的轮次信号）
            automationEvents = lazy { koin.get<com.mine.minechat.core.domain.automation.AutomationEventPort>() },
            sessionRecorder = lazy { koin.get<com.mine.minechat.core.session.SessionRecorder>() },
            observedTurn = observed,
        ).also { host = it }
    }
}
