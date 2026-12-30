package com.mine.mio.feature.chat

import com.mine.mio.core.domain.session.AgentActivity
import com.mine.mio.core.domain.session.AgentLiveView
import com.mine.mio.core.domain.session.AgentRetry
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.composer.PendingTaskSection
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChatTimelineStoreTest {

    private fun storeFor(sessionId: String? = "A", immediateFlush: Boolean = true): Pair<ChatTimelineStore, MutableList<() -> Unit>> {
        val queued = mutableListOf<() -> Unit>()
        val store = ChatTimelineStore(
            _uiState = MutableStateFlow(ChatUiState(sessionId = sessionId)),
            scheduleFlush = { block -> if (immediateFlush) block() else queued += block },
        )
        return store to queued
    }

    @Test
    fun switchingSessionsNeverMixesOldReplyOrControlsIntoNewState() {
        val (store, _) = storeFor("A")
        val turnA = AgentLiveView(
            replyId = "a1",
            phase = AgentLiveView.Phase.AWAITING_FIRST,
            flowNode = "node-A",
            retry = AgentRetry(1, 2, "busy", 100),
            runId = "run-A",
            activity = AgentActivity("plugin.research", "BEFORE_TURN", "前置检索"),
        )
        store.onReplyStarted("A", "a1")
        store.submitParts("A", "a1", listOf(ChatMessagePart.Text("hi")))
        store.applyObservedTurn("A", running = true, live = turnA)

        assertTrue(store.uiState.value.awaitingFirstToken)
        assertEquals("run-A", store.uiState.value.activeRunId)
        assertEquals("前置检索", store.uiState.value.activityLabel)
        assertEquals("a1", store.uiState.value.messages.single().id)

        store.applySessionSwitchPlaceholder("B", placeholder = null, draft = "", coldRestore = false, keepSentId = false)
        val b = store.uiState.value
        assertEquals("B", b.sessionId)
        assertTrue(b.messages.isEmpty())
        assertNull(b.liveReplyId)
        assertNull(b.activeRunId)
        assertFalse(b.generating || b.awaitingFirstToken)
        assertNull(b.flowNode)
        assertNull(b.activityLabel)
        assertNull(b.retrying)
    }

    @Test
    fun beginSendAppendsOnlyUserMessageWithoutFakeAssistantBubbleAndCommitsAtomically() {
        val (store, _) = storeFor("A")
        val userMsg = ChatMessage("user_r1", ChatRole.User, listOf(ChatMessagePart.Text("hello")), createdAt = 10L)
        store.beginSend("A", PendingSend("r1", userMsg, assistantId = "asst1", modelId = "m1", createdAt = 10L))

        val afterSend = store.uiState.value
        assertEquals(listOf("user_r1"), afterSend.messages.map { it.id }, "发送瞬间绝不插入空壳假助手消息")
        assertTrue(afterSend.generating)
        assertTrue(afterSend.awaitingFirstToken)
        assertNull(afterSend.liveReplyId)

        // 首事件到来后原地建立真实助手消息并继承 modelId
        store.onReplyStarted("A", "r1")
        store.submitParts("A", "r1", listOf(ChatMessagePart.Text("world")))
        val streaming = store.uiState.value
        assertEquals(listOf("user_r1", "r1"), streaming.messages.map { it.id })
        assertEquals("m1", streaming.messages.last().modelId)
        assertEquals("r1", streaming.liveReplyId)
        assertTrue(streaming.generating)

        // 0ms 原位升格：单帧原子更新 messages + liveReplyId=null + generating=false，晚到 running=true 绝不反弹
        val committed = ChatMessage(
            id = "r1",
            role = ChatRole.Assistant,
            parts = listOf(ChatMessagePart.Text("world!")),
            slotId = "r1",
            createdAt = 10L,
            finishedAt = 20L,
            modelId = "m1",
        )
        store.commitReply("A", committed, listOf("r1"))
        val done = store.uiState.value
        assertEquals(listOf("user_r1", "r1"), done.messages.map { it.id })
        assertEquals("world!", (done.messages.last().parts.single() as ChatMessagePart.Text).content)
        assertNull(done.liveReplyId)
        assertFalse(done.generating)
        assertFalse(done.awaitingFirstToken)

        // 迟到旧帧与旧 running=true 均不能复活或拉回 generating
        store.submitParts("A", "r1", listOf(ChatMessagePart.Text("stale")))
        store.applyObservedTurn("A", running = true, live = AgentLiveView("r1", AgentLiveView.Phase.STREAMING, null, null, runId = "run1"))
        assertEquals("world!", (store.uiState.value.messages.last().parts.single() as ChatMessagePart.Text).content)
        assertFalse(store.uiState.value.generating)
    }

    @Test
    fun openUserQueueRemainsBoundToItsRunAcrossReplySegmentsAndExpiresOnHandoff() {
        val (store, _) = storeFor("A")
        val oldTurn = AgentLiveView("a1", AgentLiveView.Phase.AWAITING_FIRST, "node-A", null, runId = "run-A")
        store.applyObservedTurn("A", true, oldTurn)
        val queue = PendingTaskSection.User
        val openedPanel = queue.panelKey(store.uiState.value.activeRunId)

        store.applyObservedTurn("A", true, oldTurn.copy(replyId = "a2"))
        assertEquals(openedPanel, queue.panelKey(store.uiState.value.activeRunId))

        store.applyObservedTurn("A", false, null)
        assertNull(store.uiState.value.activeRunId)
        assertNotEquals(openedPanel, queue.panelKey(store.uiState.value.activeRunId))

        store.applyObservedTurn("A", true, oldTurn.copy(runId = "run-C", replyId = "c1"))
        assertEquals("run-C", store.uiState.value.activeRunId)
        assertNotEquals(openedPanel, queue.panelKey(store.uiState.value.activeRunId))
    }

    @Test
    fun regenerateTruncatesDownstreamImmediatelyAndRestoresSnapshotOnRollback() {
        val (store, _) = storeFor("A")
        val u1 = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("q1")), createdAt = 1L)
        val a1 = ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Text("old answer")), slotId = "a1", createdAt = 2L, finishedAt = 3L)
        val u2 = ChatMessage("u2", ChatRole.User, listOf(ChatMessagePart.Text("q2")), createdAt = 4L)
        val a2 = ChatMessage("a2", ChatRole.Assistant, listOf(ChatMessagePart.Text("tail answer")), slotId = "a2", createdAt = 5L, finishedAt = 6L)
        store.applyWindow("A", SessionCache(listOf(u1, a1, u2, a2), mapOf("a1" to listOf("a1")), newerCount = 3))

        // 单轨中段重试 a1：立刻截断 u2/a2 并归零 newerCount，同时保留 a1 于链尾至首字到达防跳空
        store.beginRegenerate(
            "A",
            PendingRegenerate("a_new", replacedId = "a1", targetId = "a1", truncateInclusive = true, assistantId = "asst", modelId = "m2", createdAt = 7L),
        )
        assertEquals(listOf("u1", "a1"), store.uiState.value.messages.map { it.id })
        assertEquals(0, store.uiState.value.newerCount)
        assertTrue(store.uiState.value.generating)

        // 反例：若服务端拒收，rollbackRegenerate 必须完整恢复截断前快照与 newerCount
        store.rollbackRegenerate("A", "a_new")
        assertEquals(listOf("u1", "a1", "u2", "a2"), store.uiState.value.messages.map { it.id })
        assertEquals(3, store.uiState.value.newerCount)
        assertFalse(store.uiState.value.generating)

        // 正例：确认接受后首字到达，新回复原位替换链尾 a1
        store.beginRegenerate(
            "A",
            PendingRegenerate("a_new2", replacedId = "a1", targetId = "a1", truncateInclusive = true, assistantId = "asst", modelId = "m2", createdAt = 8L),
        )
        store.onReplyStarted("A", "a_new2")
        store.submitParts("A", "a_new2", listOf(ChatMessagePart.Text("new answer")))
        assertEquals(listOf("u1", "a_new2"), store.uiState.value.messages.map { it.id })
        assertEquals("m2", store.uiState.value.messages.last().modelId)
    }

    @Test
    fun beginSendCollapsesGreetingVersionsImmediatelyAndRestoresOnRollback() {
        val (store, _) = storeFor("A")
        val g1 = ChatMessage("g1", ChatRole.Assistant, listOf(ChatMessagePart.Text("欢迎")), slotId = "g1")
        store.applyWindow("A", SessionCache(listOf(g1), mapOf("g1" to listOf("g1", "g2"))))
        assertEquals(listOf("g1", "g2"), store.uiState.value.versions["g1"])

        val u1 = ChatMessage("user_1", ChatRole.User, listOf(ChatMessagePart.Text("hi")), createdAt = 10L)
        store.beginSend("A", PendingSend("1", u1, assistantId = "a", modelId = null, createdAt = 10L))
        assertEquals(listOf("g1"), store.uiState.value.versions["g1"], "发出首条用户消息即刻锁死开场白多版本")

        store.rollbackSend("A", "1")
        assertEquals(listOf("g1", "g2"), store.uiState.value.versions["g1"], "发送回滚后还原开场白多版本")
    }

    @Test
    fun applyWindowPreservesInFlightReplyOnNormalReloadAndClearsOnReconcileIdle() {
        val (store, _) = storeFor("A")
        val u1 = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("q")), createdAt = 1L)
        store.applyWindow("A", SessionCache(listOf(u1), emptyMap()))
        store.onReplyStarted("A", "r1")
        store.submitParts("A", "r1", listOf(ChatMessagePart.Text("streaming")))

        // 普通消息失效（如用户消息刚落库）：绝不误杀在飞气泡
        store.applyWindow("A", SessionCache(listOf(u1), emptyMap()), reconcileIdle = false)
        assertEquals(listOf("u1", "r1"), store.uiState.value.messages.map { it.id })
        assertTrue(store.uiState.value.generating)

        // 重连权威空闲快照：彻底清场
        store.applyWindow("A", SessionCache(listOf(u1), emptyMap()), reconcileIdle = true)
        assertEquals(listOf("u1"), store.uiState.value.messages.map { it.id })
        assertFalse(store.uiState.value.generating)
    }

    @Test
    fun virtualGreetingSurvivesOptimisticBeginSend() {
        val (store, _) = storeFor(null)
        val vg = ChatMessage("vg", ChatRole.Assistant, listOf(ChatMessagePart.Text("你好喵")), slotId = "vg")
        store.applyVirtualGreeting({ it.startsWith("vg") }, vg, listOf("vg", "vg1"))
        assertEquals(listOf("vg"), store.uiState.value.messages.map { it.id })

        val u1 = ChatMessage("user_1", ChatRole.User, listOf(ChatMessagePart.Text("hi")))
        store.beginSend(null, PendingSend("1", u1, "asst", null, 100L))
        assertEquals(listOf("vg", "user_1"), store.uiState.value.messages.map { it.id })
    }

    @Test
    fun runningHookInsideBubbleSuppressesBottomSpinnerWhileRetryStillShows() {
        val (store, _) = storeFor("A")
        store.onReplyStarted("A", "r1")
        store.applyObservedTurn(
            "A",
            running = true,
            live = AgentLiveView("r1", AgentLiveView.Phase.AWAITING_FIRST, null, null, runId = "run-1"),
        )
        assertTrue(store.uiState.value.awaitingFirstToken)

        // 钩子在气泡内运行中：底部纯转圈让位，避免双加载
        store.submitParts(
            "A",
            "r1",
            listOf(ChatMessagePart.Hook("plugin.review", "turn/before", "并行分析", status = "running", running = true)),
        )
        assertFalse(store.uiState.value.awaitingFirstToken)

        // 钩子完成后模型仍在等首字：底部纯转圈恢复
        store.submitParts(
            "A",
            "r1",
            listOf(ChatMessagePart.Hook("plugin.review", "turn/before", "并行分析", "注入 1 段上下文", "completed", 40L, running = false)),
        )
        assertTrue(store.uiState.value.awaitingFirstToken)

        // 网络重试时底部重试提示始终可见
        store.applyObservedTurn(
            "A",
            running = true,
            live = AgentLiveView("r1", AgentLiveView.Phase.AWAITING_FIRST, null, AgentRetry(1, 3, "429 请求过频", 1000L), runId = "run-1"),
        )
        assertTrue(store.uiState.value.awaitingFirstToken)
        assertEquals("429 请求过频", store.uiState.value.retrying?.reason)
    }

    @Test
    fun awaitingFirstTokenNeverDipsBetweenBeginSendReplyStartedAssemblingAndAwaitingFirst() {
        val (store, _) = storeFor(null)
        val userMsg = ChatMessage("user_r1", ChatRole.User, listOf(ChatMessagePart.Text("hi")), createdAt = 1L)
        store.beginSend(null, PendingSend("r1", userMsg, assistantId = "asst", modelId = "m1", createdAt = 1L))
        assertTrue(store.uiState.value.awaitingFirstToken, "发送瞬间应显示加载指示器")

        store.adoptNullSession("s-real", listOf(userMsg))
        assertTrue(store.uiState.value.awaitingFirstToken, "懒创建会话转正瞬间加载指示器不能闪断")

        // onReplyStarted 清掉 pendingSend 且 turn 尚未进入 AWAITING_FIRST：绝不能掉回 false
        store.onReplyStarted("s-real", "r1")
        assertTrue(store.uiState.value.awaitingFirstToken, "onReplyStarted 后首字未到前加载指示器不能暗掉")

        // 进入 ASSEMBLING（拼装提示词/上下文）：必须保持 true
        store.applyObservedTurn("s-real", running = true, live = AgentLiveView("r1", AgentLiveView.Phase.ASSEMBLING, null, null, runId = "run-1"))
        assertTrue(store.uiState.value.awaitingFirstToken, "ASSEMBLING 期间加载指示器不能暗掉")

        // 进入 AWAITING_FIRST（模型请求在途）：继续保持 true
        store.applyObservedTurn("s-real", running = true, live = AgentLiveView("r1", AgentLiveView.Phase.AWAITING_FIRST, null, null, runId = "run-1"))
        assertTrue(store.uiState.value.awaitingFirstToken, "AWAITING_FIRST 期间加载指示器持续显示")

        // 首字落地 + STREAMING：只在这里干净退场一次
        store.submitParts("s-real", "r1", listOf(ChatMessagePart.Text("hello")))
        store.applyObservedTurn("s-real", running = true, live = AgentLiveView("r1", AgentLiveView.Phase.STREAMING, null, null, runId = "run-1"))
        assertFalse(store.uiState.value.awaitingFirstToken, "首字落地进入 STREAMING 后退场")
    }

    @Test
    fun userMessageCommitReplacesOptimisticInPlaceWithoutDuplicateOrStoppingTurn() {
        val (store, _) = storeFor("A")
        val optimistic = ChatMessage("user_req-1", ChatRole.User, listOf(ChatMessagePart.Text("你好")), createdAt = 10L)
        store.beginSend("A", PendingSend("req-1", optimistic, assistantId = "asst", modelId = "m1", createdAt = 10L))
        assertEquals(listOf("user_req-1"), store.uiState.value.messages.map { it.id })
        assertTrue(store.uiState.value.generating)

        // 服务端按协议回传 user_{requestId} 落库事件：必须原位替换，绝不产生两条 user 气泡，也不能把 generating 误清为 false
        val persisted = ChatMessage("user_req-1", ChatRole.User, listOf(ChatMessagePart.Text("你好")), slotId = "user_req-1", createdAt = 12L)
        val committed = store.commitUserMessage("A", persisted)
        assertNotNull(committed)
        assertEquals(listOf("user_req-1"), store.uiState.value.messages.map { it.id })
        assertEquals(12L, store.uiState.value.messages.single().createdAt)
        assertTrue(store.uiState.value.generating, "用户消息落库不应提前结束回合态")
        assertTrue(store.uiState.value.awaitingFirstToken)
    }

    @Test
    fun fastFailureClearsPendingSendInExistingAndNewSessionRaceWithoutStuckGenerating() {
        // 1) 已有会话：未触发 DisplayStarted 即快速报错（DisplayFailed + DisplayEnded）
        val (store, _) = storeFor("A")
        val u1 = ChatMessage("user_req-fast-1", ChatRole.User, listOf(ChatMessagePart.Text("boom")), createdAt = 10L)
        store.beginSend("A", PendingSend("req-fast-1", u1, assistantId = "asst", modelId = "m1", createdAt = 10L))
        store.commitUserMessage("A", u1.copy(createdAt = 11L))
        store.clearPendingOnFailure("A")
        store.finishReply("A", "req-fast-1")
        assertFalse(store.uiState.value.generating, "快速报错后 generating 必须立即清零，不得卡死无法取消")
        assertFalse(store.uiState.value.awaitingFirstToken)
        assertEquals(listOf("user_req-fast-1"), store.uiState.value.messages.map { it.id })
        // 后续重载窗口不能把已清理的 pendingSend 重新拼回第二条重复气泡
        store.applyWindow("A", SessionCache(listOf(u1.copy(createdAt = 11L)), emptyMap()))
        assertEquals(listOf("user_req-fast-1"), store.uiState.value.messages.map { it.id })

        // 2) 全新会话竞态：POST /sessions/send 返回前 SSE 已推送用户落库 + 快速报错结束，adoptNullSession 绝不能诈尸 pendingSend
        val (newStore, _) = storeFor(null)
        val u2 = ChatMessage("user_req-fast-2", ChatRole.User, listOf(ChatMessagePart.Text("first")), createdAt = 20L)
        newStore.beginSend(null, PendingSend("req-fast-2", u2, assistantId = "asst", modelId = "m1", createdAt = 20L))
        newStore.commitUserMessage("s-new", u2.copy(createdAt = 21L))
        newStore.clearPendingOnFailure("s-new")
        newStore.finishReply("s-new", "req-fast-2")

        val merged = newStore.adoptNullSession("s-new", listOf(u2))
        assertEquals(listOf("user_req-fast-2"), merged.map { it.id })
        assertEquals(listOf("user_req-fast-2"), newStore.uiState.value.messages.map { it.id })
        assertFalse(newStore.uiState.value.generating, "新会话转正时绝不能把已结束的 pendingSend 复活")
        assertFalse(newStore.uiState.value.awaitingFirstToken)
    }

    @Test
    fun clearSessionLoadingResetsStuckSkeletonFlagOnFetchFailure() {
        val (store, _) = storeFor(null)
        store.applySessionSwitchPlaceholder("S1", placeholder = null, draft = "", coldRestore = false, keepSentId = false)
        assertTrue(store.uiState.value.sessionLoading, "无占位切换进入会话时应置 sessionLoading=true")

        store.clearSessionLoading("S1")
        assertFalse(store.uiState.value.sessionLoading, "拉窗失败兜底清理后 sessionLoading 必须归 false，避免永久卡骨架")
    }

    @Test
    fun commitReplyEarlyNullReturnsClearGeneratingAndAllowDisplayEndedFallback() {
        // 1) messages 为空且 baseCache == null 时提前返回 null：仍必须发布 generating=false，且不提前标记 settled
        val (emptyStore, _) = storeFor("A")
        emptyStore.onReplyStarted("A", "r1")
        emptyStore.applyObservedTurn(
            "A",
            running = true,
            live = AgentLiveView("r1", AgentLiveView.Phase.STREAMING, null, null, runId = "run-1"),
        )
        assertTrue(emptyStore.uiState.value.generating)

        val finished1 = ChatMessage("r1", ChatRole.Assistant, listOf(ChatMessagePart.Text("done")), createdAt = 1L, finishedAt = 2L)
        assertNull(emptyStore.commitReply("A", finished1, baseCache = null))
        assertFalse(emptyStore.uiState.value.generating, "early-null 返回不得让 uiState.generating 卡死为 true")
        assertFalse(emptyStore.uiState.value.awaitingFirstToken)
        assertFalse(emptyStore.isReplySettled("A", "r1"), "未实际提交前不应标记 settled，以便 DisplayEnded 兜底 reload")

        // 2) 用户停留在历史页（newerCount > 0）时提前返回 null：同样必须发布 generating=false 且允许兜底
        val (pagedStore, _) = storeFor("A")
        val u1 = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("q")), createdAt = 1L)
        pagedStore.applyWindow("A", SessionCache(listOf(u1), emptyMap(), newerCount = 2))
        pagedStore.onReplyStarted("A", "r2")
        pagedStore.applyObservedTurn(
            "A",
            running = true,
            live = AgentLiveView("r2", AgentLiveView.Phase.STREAMING, null, null, runId = "run-2"),
        )
        assertTrue(pagedStore.uiState.value.generating)

        val finished2 = ChatMessage("r2", ChatRole.Assistant, listOf(ChatMessagePart.Text("done2")), createdAt = 2L, finishedAt = 3L)
        assertNull(pagedStore.commitReply("A", finished2, baseCache = SessionCache(listOf(u1), emptyMap(), newerCount = 2)))
        assertFalse(pagedStore.uiState.value.generating, "分页态 early-null 返回也必须清掉 uiState.generating")
        assertFalse(pagedStore.isReplySettled("A", "r2"))
    }

    @Test
    fun applySessionSwitchPlaceholderNullPreservesActiveStreamingBubble() {
        val (store, _) = storeFor("S1")
        store.onReplyStarted("S1", "r-live")
        store.submitParts("S1", "r-live", listOf(ChatMessagePart.Text("streaming...")))
        assertEquals(listOf("r-live"), store.uiState.value.messages.map { it.id })
        assertEquals("r-live", store.uiState.value.liveReplyId)

        // 切到空会话 S2，再无缓存切回仍在流式的 S1
        store.applySessionSwitchPlaceholder("S2", placeholder = null, draft = "", coldRestore = false, keepSentId = false)
        assertTrue(store.uiState.value.messages.isEmpty())
        assertNull(store.uiState.value.liveReplyId)

        store.applySessionSwitchPlaceholder("S1", placeholder = null, draft = "", coldRestore = false, keepSentId = false)
        assertEquals("S1", store.uiState.value.sessionId)
        assertEquals("r-live", store.uiState.value.liveReplyId)
        assertEquals(listOf("r-live"), store.uiState.value.messages.map { it.id }, "切回在飞会话时不得清空在飞气泡导致 liveReplyId 悬空")
        assertEquals("streaming...", (store.uiState.value.messages.single().parts.single() as ChatMessagePart.Text).content)
        assertTrue(store.uiState.value.generating)
    }

    @Test
    fun applyWindowWithPersistedFinishedReplyClearsTurnRunningAndGenerating() {
        val (store, _) = storeFor("A")
        val u1 = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("q")), createdAt = 1L)
        store.applyWindow("A", SessionCache(listOf(u1), emptyMap()))
        store.onReplyStarted("A", "r1")
        store.submitParts("A", "r1", listOf(ChatMessagePart.Text("partial")))
        store.applyObservedTurn(
            "A",
            running = true,
            live = AgentLiveView("r1", AgentLiveView.Phase.STREAMING, null, null, runId = "run-1"),
        )
        assertTrue(store.uiState.value.generating)

        // LiveState(running=false) 丢帧或竞态时，重载窗口包含 finishedAt != null 的终态消息必须同步清掉 turn.running
        val persisted = ChatMessage("r1", ChatRole.Assistant, listOf(ChatMessagePart.Text("final")), createdAt = 2L, finishedAt = 99L)
        store.applyWindow("A", SessionCache(listOf(u1, persisted), emptyMap()), reconcileIdle = false)
        assertFalse(store.uiState.value.generating, "终态消息落窗后 generating 不得因旧 turn.running 卡死为 true")
        assertNull(store.uiState.value.liveReplyId)
        assertTrue(store.isReplySettled("A", "r1"))
    }

    @Test
    fun adoptNullSessionCleansOrphanedDraftActiveReplyWithoutDisturbingSameId() {
        // 1) 不同 replyId：draft 遗留的 activeReply 必须从 replyToSession 与 coalescer 彻底清理
        val (store, _) = storeFor(null, immediateFlush = false)
        store.onReplyStarted("", "draft-orphan")
        store.submitParts("", "draft-orphan", listOf(ChatMessagePart.Text("orphan")))
        store.onReplyStarted("real-1", "sse-live")
        store.submitParts("real-1", "sse-live", listOf(ChatMessagePart.Text("real")))
        assertTrue(store.hasTrackedReplyForTest("draft-orphan"))
        assertTrue(store.hasTrackedReplyForTest("sse-live"))

        store.adoptNullSession("real-1", emptyList())
        assertFalse(store.hasTrackedReplyForTest("draft-orphan"), "被丢弃的 draft activeReply 必须清理 replyToSession 与 coalescer")
        assertTrue(store.hasTrackedReplyForTest("sse-live"), "真实会话已有 SSE activeReply 不得被误清")

        // 2) 相同 replyId：绝不能误清正在运行的同 ID 映射与缓冲
        val (sameStore, _) = storeFor(null, immediateFlush = false)
        sameStore.onReplyStarted("", "shared-id")
        sameStore.submitParts("", "shared-id", listOf(ChatMessagePart.Text("part")))
        sameStore.onReplyStarted("real-2", "shared-id")
        sameStore.adoptNullSession("real-2", emptyList())
        assertTrue(sameStore.hasTrackedReplyForTest("shared-id"))
    }

    @Test
    fun inactiveSessionsAreLruBoundedWhilePreservingActiveAndRunningSessions() {
        val (store, _) = storeFor("active")
        store.applyWindow("active", SessionCache(emptyList(), emptyMap()))
        store.onReplyStarted("running-active-reply", "r-bg-1")
        store.applyObservedTurn(
            "running-turn-only",
            running = true,
            live = AgentLiveView("r-bg-2", AgentLiveView.Phase.STREAMING, null, null, runId = "run-bg"),
        )

        for (i in 1..40) {
            store.applyWindow("idle-$i", SessionCache(emptyList(), emptyMap()))
        }

        val tracked = store.trackedSessionIdsForTest()
        assertTrue("active" in tracked, "当前活跃会话绝不能被逐出")
        assertTrue("running-active-reply" in tracked, "持有 activeReply 的后台会话绝不能被逐出")
        assertTrue("running-turn-only" in tracked, "turn.running=true 的后台会话绝不能被逐出")
        val remainingIdle = tracked.filter { it.startsWith("idle-") }
        assertEquals(MAX_INACTIVE_TIMELINE_SESSIONS, remainingIdle.size, "非活跃空闲会话必须受 LRU 上限约束")
        assertFalse("idle-1" in tracked, "最旧的空闲会话应被 LRU 逐出")
        assertTrue("idle-40" in tracked, "最新的空闲会话应被保留")
    }

    @Test
    fun inFlightPersistedReplyMergesInPlaceAcrossBothArrivalOrdersWithoutFlickerOrMetadataLoss() {
        val u1 = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("请分步执行")), createdAt = 100L)

        // 顺序 A：GET /messages 先落窗（含 finishedAt == null 的第 1 步快照），随后 /watch 或 SSE 触发 onReplyStarted（16ms coalescer 尚未刷帧）
        val (storeA, queuedA) = storeFor("A", immediateFlush = false)
        val persistedStepA = ChatMessage(
            id = "r1",
            role = ChatRole.Assistant,
            parts = listOf(ChatMessagePart.Text("第1步已完成")),
            slotId = "slot-r1",
            createdAt = 1234L,
            finishedAt = null,
            modelId = "claude-sonnet-4-6",
        )
        storeA.applyWindow("A", SessionCache(listOf(u1, persistedStepA), mapOf("slot-r1" to listOf("r1"))))
        storeA.onReplyStarted("A", "r1")

        val stateBeforeFlushA = storeA.uiState.value
        assertEquals(listOf("u1", "r1"), stateBeforeFlushA.messages.map { it.id }, "同 ID 在飞库行必须保持单气泡")
        assertEquals("r1", stateBeforeFlushA.liveReplyId, "16ms coalescer 刷帧前在飞库行已预热气泡，liveReplyId 不得为空")
        assertFalse(stateBeforeFlushA.awaitingFirstToken, "已有在飞库行分片时不得闪出 awaitingFirstToken 加载圈")
        assertFalse(storeA.isReplySettled("A", "r1"), "finishedAt == null 的库行绝不能被标记为 settled")

        storeA.submitParts("A", "r1", listOf(ChatMessagePart.Text("第1步已完成 + 第2步流式")))
        queuedA.toList().also { queuedA.clear() }.forEach { it() }
        val afterStreamA = storeA.uiState.value.messages.last()
        assertEquals(listOf("u1", "r1"), storeA.uiState.value.messages.map { it.id })
        assertEquals("第1步已完成 + 第2步流式", (afterStreamA.parts.single() as ChatMessagePart.Text).content)
        assertEquals("claude-sonnet-4-6", afterStreamA.modelId, "onReplyStarted 必须继承在飞库行的 modelId")
        assertEquals("slot-r1", afterStreamA.slotId, "onReplyStarted 必须继承在飞库行的 slotId")
        assertEquals(1234L, afterStreamA.createdAt, "onReplyStarted 必须继承在飞库行的真实 createdAt，防时间戳跳变")

        // 顺序 B：SSE DisplayStarted + submitParts 先入队（16ms 尚未刷出，hasBubble=false），随后 GET /messages 落窗含 finishedAt == null 快照
        val (storeB, queuedB) = storeFor("B", immediateFlush = false)
        storeB.onReplyStarted("B", "r2")
        storeB.submitParts("B", "r2", listOf(ChatMessagePart.Text("第1步快照 + 第2步增量")))
        val persistedStepB = ChatMessage(
            id = "r2",
            role = ChatRole.Assistant,
            parts = listOf(ChatMessagePart.Text("第1步快照")),
            slotId = "slot-r2",
            createdAt = 5678L,
            finishedAt = null,
            modelId = "gemini-2.5-pro",
        )
        storeB.applyWindow("B", SessionCache(listOf(u1, persistedStepB), mapOf("slot-r2" to listOf("r2"))))

        val stateBeforeFlushB = storeB.uiState.value
        assertEquals(listOf("u1", "r2"), stateBeforeFlushB.messages.map { it.id })
        assertEquals("r2", stateBeforeFlushB.liveReplyId, "applyWindow 必须用 persisted.parts 预热 activeReply 并置 hasBubble=true")
        assertFalse(stateBeforeFlushB.awaitingFirstToken, "16ms 刷帧前必须消除 awaitingFirstToken 闪空")
        assertFalse(storeB.isReplySettled("B", "r2"))

        // 16ms 后 coalescer 刷出第 2 步增量：必须保持单气泡且保留补齐的 slotId / modelId / createdAt
        queuedB.toList().also { queuedB.clear() }.forEach { it() }
        val afterStreamB = storeB.uiState.value.messages.last()
        assertEquals(listOf("u1", "r2"), storeB.uiState.value.messages.map { it.id })
        assertEquals("第1步快照 + 第2步增量", (afterStreamB.parts.single() as ChatMessagePart.Text).content)
        assertEquals("gemini-2.5-pro", afterStreamB.modelId, "mergeWindowIntoTimeline 必须补齐空缺的 modelId")
        assertEquals("slot-r2", afterStreamB.slotId, "mergeWindowIntoTimeline 必须补齐空缺的 slotId")
        assertEquals(5678L, afterStreamB.createdAt, "mergeWindowIntoTimeline 必须补齐空缺的真实 createdAt")

        // 终态 commitReply 正常落定
        storeB.commitReply(
            "B",
            persistedStepB.copy(parts = listOf(ChatMessagePart.Text("全部完成")), finishedAt = 9999L),
            listOf("r2"),
        )
        assertFalse(storeB.uiState.value.generating)
        assertNull(storeB.uiState.value.liveReplyId)
        assertTrue(storeB.isReplySettled("B", "r2"))
    }
}
