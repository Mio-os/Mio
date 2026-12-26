package com.mine.mio.notify

import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.domain.session.AgentCommands
import com.mine.mio.core.domain.session.AgentDisplayEvent
import com.mine.mio.core.domain.session.AgentInteractions
import com.mine.mio.core.domain.session.AgentLiveView
import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.domain.session.AgentTerminalEvent
import com.mine.mio.core.domain.session.AgentTerminalKind
import com.mine.mio.core.domain.session.InteractionClient
import com.mine.mio.core.domain.tool.ApprovalRememberOption
import com.mine.mio.core.domain.tool.PendingQuestion
import com.mine.mio.core.domain.tool.ToolApprovalRequest
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.PartDelta
import com.mine.mio.core.model.Goal
import com.mine.mio.core.model.PreferenceSettings
import java.lang.reflect.Proxy
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AgentLiveUpdateCoordinatorTest {

    @Test
    fun `后台运行演进阶段并按 800ms 节流，终态切换为完成通知`() = runTest {
        val harness = TestHarness(this)
        harness.isForeground.value = false
        harness.coordinator.ensureStarted()
        runCurrent()

        harness.presentation.eventsFlow.emit(AgentDisplayEvent.Started("s1", "r1"))
        runCurrent()
        assertEquals(LiveStage.PREPARING, harness.sink.postedLive.last().first.stage)

        // 阶段翻转（准备 → 输出）即时刷新
        harness.nowMs += 100L
        harness.presentation.eventsFlow.emit(
            AgentDisplayEvent.Parts("s1", "r1", listOf(ChatMessagePart.Text("你好"))),
        )
        runCurrent()
        assertEquals(LiveStage.WRITING, harness.sink.postedLive.last().first.stage)
        val countAfterStageFlip = harness.sink.postedLive.size

        // 同阶段 200ms 内连续流式更新被节流合并
        harness.nowMs += 200L
        harness.presentation.eventsFlow.emit(
            AgentDisplayEvent.Parts("s1", "r1", listOf(ChatMessagePart.Text("你好，世界"))),
        )
        runCurrent()
        assertEquals(countAfterStageFlip, harness.sink.postedLive.size)

        // 超过节流窗口尾刷新生效
        harness.nowMs += AgentLiveUpdateCoordinator.STREAM_THROTTLE_MS
        advanceTimeBy(AgentLiveUpdateCoordinator.STREAM_THROTTLE_MS)
        runCurrent()
        assertEquals(countAfterStageFlip + 1, harness.sink.postedLive.size)
        assertTrue(harness.sink.postedLive.last().first.bodyText.contains("你好，世界"))

        // 完成态：撤掉进行中胶囊，投递完成通知
        harness.presentation.terminalFlow.emit(
            AgentTerminalEvent("s1", "run-1", AgentTerminalKind.COMPLETED, replyId = "r1"),
        )
        runCurrent()
        assertTrue(harness.sink.cancelLiveCount >= 1)
        assertEquals(1, harness.sink.postedDone.size)
        assertEquals("s1", harness.sink.postedDone.first().first)
        assertTrue(harness.sink.postedDone.first().third.contains("你好，世界"))
    }

    @Test
    fun `前台启动切后台零间隙保持审批宿主并支持流体云就地决议`() = runTest {
        val harness = TestHarness(this)
        harness.isForeground.value = true
        harness.coordinator.ensureStarted()
        runCurrent()

        // 前台启动运行：立即持审批宿主引用，但不弹通知
        harness.presentation.eventsFlow.emit(AgentDisplayEvent.Started("s1", "r1"))
        runCurrent()
        assertEquals(0, harness.sink.postedLive.size)
        val client = harness.interactions.clientFor("s1")
        assertFalse(client.closed)

        // 切后台：审批请求立刻弹出流体云且首推带提醒
        val req = ToolApprovalRequest(
            id = "req-42",
            sessionId = "s1",
            toolName = "workenv_shell",
            displayText = "./gradlew test",
            rememberOption = ApprovalRememberOption("./gradlew:*", "本会话允许"),
        )
        client.approvalsFlow.value = listOf(req)
        harness.isForeground.value = false
        runCurrent()

        val (model, alerted) = harness.sink.postedLive.last()
        assertEquals(LiveStage.AWAITING_APPROVAL, model.stage)
        assertTrue(alerted)

        // 用户在流体云点击「本会话允许」
        harness.coordinator.handleApprovalAction("s1", "req-42", allow = true, rememberPattern = "./gradlew:*")
        runCurrent()
        assertEquals(listOf(Triple("req-42", true, "./gradlew:*")), client.resolved)
        assertEquals(LiveStage.PREPARING, harness.sink.postedLive.last().first.stage)
    }

    @Test
    fun `划掉通知释放后台审批宿主且停止动作转发给内核命令`() = runTest {
        val harness = TestHarness(this)
        harness.isForeground.value = false
        harness.coordinator.ensureStarted()
        runCurrent()

        harness.presentation.eventsFlow.emit(AgentDisplayEvent.Started("s1", "r1"))
        runCurrent()
        val client = harness.interactions.clientFor("s1")
        assertFalse(client.closed)

        harness.coordinator.handleStopAction("s1")
        assertEquals(listOf("s1"), harness.stoppedSessions)

        harness.coordinator.handleDismissed()
        runCurrent()
        assertTrue(client.closed)
    }

    @Test
    fun `关闭流体云偏好开关时立刻清理通知与审批宿主`() = runTest {
        val harness = TestHarness(this)
        harness.isForeground.value = false
        harness.coordinator.ensureStarted()
        runCurrent()

        harness.presentation.eventsFlow.emit(AgentDisplayEvent.Started("s1", "r1"))
        runCurrent()
        val client = harness.interactions.clientFor("s1")
        assertTrue(harness.sink.postedLive.isNotEmpty())
        assertFalse(client.closed)

        harness.prefsFlow.value = PreferenceSettings(liveUpdateNotification = false)
        runCurrent()
        assertTrue(client.closed)
        assertTrue(harness.sink.cancelLiveCount >= 1)
    }

    private class TestHarness(scope: kotlinx.coroutines.test.TestScope) {
        var nowMs: Long = 1_000L
        val isForeground = MutableStateFlow(true)
        val prefsFlow = MutableStateFlow(PreferenceSettings(liveUpdateNotification = true))
        val presentation = FakePresentation()
        val interactions = FakeInteractions()
        val sink = RecordingSink()
        val stoppedSessions = mutableListOf<String>()

        private val commands: AgentCommands = proxyOf { method, args ->
            if (method.name == "stopSession") {
                stoppedSessions += args[0] as String
                Unit
            } else {
                error("Unexpected AgentCommands.${method.name}")
            }
        }

        private val sessions: SessionRepository = proxyOf { method, _ ->
            if (method.name == "getById") {
                ChatSession(id = "s1", title = "测试会话", assistantId = "a1")
            } else {
                error("Unexpected SessionRepository.${method.name}")
            }
        }

        private val assistants: AssistantRepository = proxyOf { method, _ ->
            if (method.name == "getById") {
                Assistant(id = "a1", name = "小澪", avatar = "")
            } else {
                error("Unexpected AssistantRepository.${method.name}")
            }
        }

        private val settings: SettingsRepository = proxyOf { method, _ ->
            when (method.name) {
                "getPreferenceSettings" -> prefsFlow
                "preferenceSettingsSnapshot" -> prefsFlow.value
                else -> error("Unexpected SettingsRepository.${method.name}")
            }
        }

        val coordinator = AgentLiveUpdateCoordinator(
            presentation = presentation,
            interactions = interactions,
            commands = commands,
            sessions = sessions,
            assistants = assistants,
            settings = settings,
            isForeground = isForeground,
            sink = sink,
            scope = scope.backgroundScope,
            clockMs = { nowMs },
        )
    }

    private class FakePresentation : AgentPresentation {
        val eventsFlow = MutableSharedFlow<AgentDisplayEvent>(extraBufferCapacity = 16)
        val terminalFlow = MutableSharedFlow<AgentTerminalEvent>(extraBufferCapacity = 16)
        private val liveFlows = mutableMapOf<String, MutableStateFlow<AgentLiveView?>>()

        override val events: Flow<AgentDisplayEvent> = eventsFlow
        override val terminalEvents: Flow<AgentTerminalEvent> = terminalFlow
        override fun running(sessionId: String): Flow<Boolean> = flowOf(false)
        override fun live(sessionId: String): Flow<AgentLiveView?> =
            liveFlows.getOrPut(sessionId) { MutableStateFlow(null) }

        override fun observeGoal(sessionId: String): StateFlow<Goal?> = MutableStateFlow(null)
    }

    private class FakeInteractionClient(override val rootSessionId: String) : InteractionClient {
        val approvalsFlow = MutableStateFlow<List<ToolApprovalRequest>>(emptyList())
        val questionsFlow = MutableStateFlow<List<PendingQuestion>>(emptyList())
        val resolved = mutableListOf<Triple<String, Boolean, String?>>()
        var closed: Boolean = false

        override val questions: Flow<List<PendingQuestion>> = questionsFlow
        override val approvals: Flow<List<ToolApprovalRequest>> = approvalsFlow
        override fun answer(questionId: String, value: String) = Unit
        override fun resolveApproval(requestId: String, allow: Boolean, rememberPattern: String?) {
            resolved += Triple(requestId, allow, rememberPattern)
        }

        override fun close() {
            closed = true
        }
    }

    private class FakeInteractions : AgentInteractions {
        private val clients = mutableMapOf<String, FakeInteractionClient>()
        override suspend fun attach(sessionId: String): InteractionClient =
            FakeInteractionClient(sessionId).also { clients[sessionId] = it }

        fun clientFor(sessionId: String): FakeInteractionClient = clients.getValue(sessionId)
    }

    private class RecordingSink : AgentLiveUpdateSink {
        var allowed: Boolean = true
        var canNotifyCalls: Int = 0
        val postedLive = mutableListOf<Pair<LiveNotificationModel, Boolean>>()
        val postedDone = mutableListOf<Triple<String, LiveSessionMeta, String>>()
        var cancelLiveCount: Int = 0

        override fun canNotify(): Boolean {
            canNotifyCalls++
            return allowed
        }
        override fun postLive(model: LiveNotificationModel, shouldAlert: Boolean) {
            postedLive += model to shouldAlert
        }

        override fun postCompleted(sessionId: String, meta: LiveSessionMeta, preview: String) {
            postedDone += Triple(sessionId, meta, preview)
        }

        override fun cancelLive() {
            cancelLiveCount++
        }

        override fun cancelCompleted(sessionId: String) = Unit
    }

    @Test
    fun `前台高频流式 PartDeltas 不重复调用 canNotify 且切后台仍能完整渲染`() = runTest {
        val harness = TestHarness(this)
        harness.isForeground.value = true
        harness.coordinator.ensureStarted()
        runCurrent()

        harness.presentation.eventsFlow.emit(AgentDisplayEvent.Started("s1", "r1"))
        runCurrent()
        val callsAfterStart = harness.sink.canNotifyCalls
        assertEquals(1, callsAfterStart)

        harness.presentation.eventsFlow.emit(
            AgentDisplayEvent.PartDeltas("s1", "r1", listOf(PartDelta.AppendPart(ChatMessagePart.Text("字")))),
        )
        for (i in 1 until 50) {
            harness.presentation.eventsFlow.emit(
                AgentDisplayEvent.PartDeltas("s1", "r1", listOf(PartDelta.AppendText(0, "字"))),
            )
        }
        runCurrent()
        assertEquals(
            callsAfterStart,
            harness.sink.canNotifyCalls,
            "Foreground PartDeltas with attached host must not invoke canNotify Binder IPC per token",
        )
        assertEquals(0, harness.sink.postedLive.size)

        // 切到后台时，累计的 50 字立刻渲染到流体云
        harness.isForeground.value = false
        runCurrent()
        assertTrue(harness.sink.postedLive.isNotEmpty())
        assertTrue(harness.sink.postedLive.last().first.bodyText.contains("字".repeat(10)))
    }
}

private inline fun <reified T> proxyOf(
    crossinline handler: (java.lang.reflect.Method, Array<Any?>) -> Any?,
): T = Proxy.newProxyInstance(
    T::class.java.classLoader,
    arrayOf(T::class.java),
) { _, method, args ->
    handler(method, args ?: emptyArray())
} as T
