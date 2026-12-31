package com.mine.mio.feature.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.mine.mio.core.contentui.cache.FinalMarkdownDiskStore
import com.mine.mio.core.contentui.render.LocalBodyStreaming
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.domain.session.ActiveBackgroundRun
import com.mine.mio.core.domain.session.AgentCommands
import com.mine.mio.core.domain.session.AgentDisplayEvent
import com.mine.mio.core.domain.session.AgentLiveView
import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.domain.session.AgentTerminalEvent
import com.mine.mio.core.domain.session.RuntimeTimelineUpdate
import com.mine.mio.core.domain.session.RuntimeTimelineUpdates
import com.mine.mio.core.domain.session.SessionSendCommands
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.Goal
import com.mine.mio.core.model.PreferenceSettings
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.model.TimelineWindow
import com.mine.mio.core.model.TimelineWindowRequest
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.MessageStatsLine
import com.mine.mio.feature.chat.message.parts.FoldStepItem
import com.mine.mio.feature.chat.notify.AppForegroundTracker
import com.mine.mio.feature.chat.pipeline.ChainStep
import com.mine.mio.feature.chat.pipeline.DisplaySkinSnapshotStore
import com.mine.mio.feature.chat.pipeline.FinalMarkdownCache
import com.mine.mio.feature.chat.viewstate.ChatViewStateStore
import java.lang.reflect.Proxy
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.os.Looper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = TestStyleBootstrapApp::class)
class StepPersistTimelineUiTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun chatGenerationHostIgnoresInFlightAssistantTimelineUpdateWithoutSettlingLiveReply() {
        val app = RuntimeEnvironment.getApplication()
        val displayEvents = MutableSharedFlow<AgentDisplayEvent>(extraBufferCapacity = 16)
        val timelineUpdatesFlow = MutableSharedFlow<RuntimeTimelineUpdate>(extraBufferCapacity = 16)
        val runningFlow = MutableStateFlow(true)
        val liveFlow = MutableStateFlow<AgentLiveView?>(
            AgentLiveView(replyId = "r-live", phase = AgentLiveView.Phase.STREAMING, flowNode = null, retry = null, runId = "run-1"),
        )
        val userMsg = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("hi")), slotId = "u1", createdAt = 10L)

        val presentation = object : AgentPresentation {
            override val activeAutomationRuns: StateFlow<List<ActiveBackgroundRun>> = MutableStateFlow(emptyList())
            override val events: Flow<AgentDisplayEvent> = displayEvents
            override val terminalEvents: Flow<AgentTerminalEvent> = MutableSharedFlow()
            override fun running(sessionId: String): Flow<Boolean> = runningFlow
            override fun live(sessionId: String): Flow<AgentLiveView?> = liveFlow
            override fun observeGoal(sessionId: String): StateFlow<Goal?> = MutableStateFlow(null)
        }
        val commands = object : AgentCommands by unused() {
            override fun busy(sessionId: String): Boolean = runningFlow.value
            override fun held(sessionId: String): Boolean = false
        }
        val selectionStore = object : SelectionStore by unused() {
            override fun startupSnapshot(): StartupSnapshot = StartupSnapshot(assistantId = "asst", sessionId = "A")
        }
        val sessionRepo = object : SessionRepository by unused() {
            override fun observeById(id: String) = flowOf(null)
        }
        val assistantRepo = object : AssistantRepository by unused() {
            override suspend fun getById(id: String): com.mine.mio.core.model.Assistant? = null
        }
        val modelRepo = unused<ModelRepository>()
        val messageRepo = object : MessageRepository by unused() {
            override fun cachedTailWindow(sessionId: String): TimelineWindow? = null
            override suspend fun getWindow(sessionId: String, request: TimelineWindowRequest): TimelineWindow =
                TimelineWindow(
                    com.mine.mio.core.model.SessionTimeline(listOf(userMsg), emptyMap()),
                    hasOlder = false,
                    newerCount = 0,
                    restoredAnchorId = null,
                )
        }
        val settingsRepo = object : SettingsRepository by unused() {
            override val preferenceSettings: Flow<PreferenceSettings> = flowOf(PreferenceSettings())
            override fun preferenceSettingsSnapshot(): PreferenceSettings = PreferenceSettings()
        }
        val selection = ChatSelection(selectionStore, sessionRepo)
        val host = ChatGenerationHost(
            application = app,
            foreground = AppForegroundTracker(app),
            viewState = ChatViewStateStore(app),
            selection = selection,
            modelRepo = modelRepo,
            assistantRepo = assistantRepo,
            sessionRepo = sessionRepo,
            messageRepo = messageRepo,
            settingsRepo = settingsRepo,
            skinSnapshots = DisplaySkinSnapshotStore(app.cacheDir.resolve("test_skins_step"), kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob())),
            finalMarkdown = FinalMarkdownCache(FinalMarkdownDiskStore(app.cacheDir.resolve("test_md_step"))),
            providerRepo = lazy { unused<ProviderRepository>() },
            presentation = presentation,
            commands = commands,
            sendCommands = unused<SessionSendCommands>(),
            timelineUpdates = object : RuntimeTimelineUpdates {
                override val updates: Flow<RuntimeTimelineUpdate> = timelineUpdatesFlow
            },
            scopedSessionId = "A",
        )
        try {
            shadowOf(Looper.getMainLooper()).idle()

            // 开始流式输出第 1 步
            displayEvents.tryEmit(AgentDisplayEvent.Started("A", "r-live"))
            displayEvents.tryEmit(AgentDisplayEvent.Parts("A", "r-live", listOf(ChatMessagePart.Text("第1步内容"))))
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))

            assertEquals("r-live", host.uiState.value.liveReplyId)
            assertTrue(host.uiState.value.generating)
            assertFalse(host.store.isReplySettled("A", "r-live"))

            // 防御性推入 finishedAt == null 的在飞助手 committedMessage：绝不能提前结算或标记 settled
            val inFlightCommitted = ChatMessage(
                id = "r-live",
                role = ChatRole.Assistant,
                parts = listOf(ChatMessagePart.Text("第1步内容")),
                slotId = "r-live",
                createdAt = 20L,
                finishedAt = null,
            )
            timelineUpdatesFlow.tryEmit(
                RuntimeTimelineUpdate(
                    sessionId = "A",
                    replyId = "r-live",
                    parts = inFlightCommitted.parts,
                    committedMessage = inFlightCommitted,
                    slotVersions = listOf("r-live"),
                ),
            )
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))

            assertFalse("在飞助手快照绝不能提前标记 replyId 为 settled", host.store.isReplySettled("A", "r-live"))
            assertEquals("在飞助手快照绝不能提前清空 liveReplyId", "r-live", host.uiState.value.liveReplyId)
            assertTrue("在飞助手快照绝不能提前归零 generating", host.uiState.value.generating)

            // 后续第 2 步流式增量必须继续落屏，不被 settledReplyIds 拉黑
            displayEvents.tryEmit(AgentDisplayEvent.Parts("A", "r-live", listOf(ChatMessagePart.Text("第1步内容 + 第2步增量"))))
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
            assertEquals(
                "第1步内容 + 第2步增量",
                (host.uiState.value.messages.last().parts.single() as ChatMessagePart.Text).content,
            )

            // 终态（finishedAt != null）正常结算
            runningFlow.value = false
            liveFlow.value = null
            timelineUpdatesFlow.tryEmit(
                RuntimeTimelineUpdate(
                    sessionId = "A",
                    replyId = "r-live",
                    parts = listOf(ChatMessagePart.Text("最终完成")),
                    committedMessage = inFlightCommitted.copy(
                        parts = listOf(ChatMessagePart.Text("最终完成")),
                        finishedAt = 99L,
                    ),
                    slotVersions = listOf("r-live"),
                ),
            )
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
            assertTrue(host.store.isReplySettled("A", "r-live"))
            assertNull(host.uiState.value.liveReplyId)
            assertFalse(host.uiState.value.generating)
        } finally {
            host.scope.cancel()
        }
    }

    @Test
    fun messageStatsLineDisplaysInterruptedSuffixAcrossFlowAndSingleLineModes() {
        val interruptedOneReq = ChatMessage(
            id = "m-int-1",
            role = ChatRole.Assistant,
            parts = listOf(ChatMessagePart.Text("partial")),
            usage = TokenUsage(promptTokens = 100, completionTokens = 20),
            stats = GenerationStats(requestCount = 1, modelTimeMs = 2_000L, ttftSumMs = 1_000L, ttftCount = 1, interrupted = true),
        )
        val interruptedZeroReq = ChatMessage(
            id = "m-int-0",
            role = ChatRole.Assistant,
            parts = listOf(ChatMessagePart.Text("early cancel")),
            usage = TokenUsage(),
            stats = GenerationStats(requestCount = 0, interrupted = true),
        )
        val normalFinished = ChatMessage(
            id = "m-ok",
            role = ChatRole.Assistant,
            parts = listOf(ChatMessagePart.Text("done")),
            usage = TokenUsage(promptTokens = 50, completionTokens = 10),
            stats = GenerationStats(requestCount = 2, modelTimeMs = 2_000L, ttftSumMs = 1_000L, ttftCount = 2, interrupted = false),
        )

        compose.setContent {
            MioTheme(styleKit = MioOriginalPack, darkTheme = false) {
                Column {
                    MessageStatsLine(message = interruptedOneReq, singleLineFixedHeight = false)
                    MessageStatsLine(message = interruptedZeroReq, singleLineFixedHeight = true)
                    MessageStatsLine(message = normalFinished, singleLineFixedHeight = false)
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("1req · 20.0tok/s · 已中断").assertIsDisplayed()
        compose.onNodeWithText("0req · 0.0tok/s · 已中断").assertIsDisplayed()
        compose.onNodeWithText("2req · 10.0tok/s").assertIsDisplayed()
        assertEquals(
            "正常完结消息绝不可误带已中断后缀",
            0,
            compose.onAllNodesWithText("2req · 10.0tok/s · 已中断").fetchSemanticsNodes().size,
        )
    }

    @Test
    fun foldThinkRowDoesNotRunTimerLoopWhenNotStreamingEvenIfFinishedAtIsNull() {
        var streaming by mutableStateOf(false)
        val startCreatedAt = System.currentTimeMillis() - 1_200L
        val unfinishedThink = ChatMessagePart.Thinking(
            content = "崩溃前尚未闭合的思考分片",
            createdAt = startCreatedAt,
            finishedAt = null,
        )

        compose.mainClock.autoAdvance = false
        compose.setContent {
            MioTheme(styleKit = MioOriginalPack, darkTheme = false) {
                CompositionLocalProvider(LocalBodyStreaming provides streaming) {
                    FoldStepItem(
                        step = ChainStep.Think(unfinishedThink),
                        config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false),
                    )
                }
            }
        }
        compose.mainClock.advanceTimeBy(100L)

        fun currentThinkingLabel(): String {
            val node = compose.onNodeWithText("思考了", substring = true).fetchSemanticsNode()
            return node.config[SemanticsProperties.Text].first().text
        }

        val initialNonStreamingLabel = currentThinkingLabel()
        Thread.sleep(260L)
        compose.mainClock.advanceTimeBy(300L)
        assertEquals(
            "LocalBodyStreaming=false 时即使 finishedAt==null 也严禁启动 50ms 死循环计时协程",
            initialNonStreamingLabel,
            currentThinkingLabel(),
        )

        // 对照正向：开启 LocalBodyStreaming=true 后，未闭合思考行实时推进秒数
        compose.runOnIdle { streaming = true }
        compose.mainClock.advanceTimeBy(100L)
        val streamingStartLabel = currentThinkingLabel()
        Thread.sleep(260L)
        compose.mainClock.advanceTimeBy(300L)
        assertTrue(
            "LocalBodyStreaming=true 且 finishedAt==null 时应实时刷新耗时（start=$streamingStartLabel, now=${currentThinkingLabel()}）",
            currentThinkingLabel() != streamingStartLabel,
        )
    }

    @Test
    fun interruptedHooksRenderInterruptedStatusInsteadOfCompletedAndMarkProcessTimelineFailed() {
        val reconciledInterruptedHook = ChatMessagePart.Hook(
            hookId = "plugin.guard",
            stage = "turn/before",
            title = "安全预检钩子",
            detail = "",
            status = "interrupted",
            durationMs = null,
            running = false,
        )
        val legacyUnfinishedHook = ChatMessagePart.Hook(
            hookId = "plugin.legacy",
            stage = "turn/after",
            title = "遗留未完结钩子",
            detail = "",
            status = "running",
            durationMs = null,
            running = false,
        )

        val timelineNew = com.mine.mio.feature.chat.message.parts.extractAssistantProcessTimeline(
            listOf(reconciledInterruptedHook),
            isTurnActive = false,
        )
        val timelineLegacy = com.mine.mio.feature.chat.message.parts.extractAssistantProcessTimeline(
            listOf(legacyUnfinishedHook),
            isTurnActive = false,
        )
        assertTrue("status=interrupted 的已收口钩子必须计入 hasFailedStep=true", timelineNew.hasFailedStep)
        assertTrue("running=false 且 status=running 的遗留中断钩子必须计入 hasFailedStep=true", timelineLegacy.hasFailedStep)

        compose.setContent {
            MioTheme(styleKit = MioOriginalPack, darkTheme = false) {
                Column {
                    FoldStepItem(step = ChainStep.Hook(reconciledInterruptedHook))
                    FoldStepItem(step = ChainStep.Hook(legacyUnfinishedHook))
                }
            }
        }
        compose.waitForIdle()

        assertEquals(
            "两条被中断的 Hook 均应渲染为「已中断」",
            2,
            compose.onAllNodesWithText("已中断").fetchSemanticsNodes().size,
        )
        assertEquals(
            "被中断的 Hook 严禁误渲染为「已完成」",
            0,
            compose.onAllNodesWithText("已完成").fetchSemanticsNodes().size,
        )
    }

    private companion object {
        inline fun <reified T> unused(): T =
            Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
                error("Unexpected ${T::class.simpleName}.${method.name}")
            } as T
    }
}
