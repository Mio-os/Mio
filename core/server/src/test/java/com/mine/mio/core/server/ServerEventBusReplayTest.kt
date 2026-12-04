package com.mine.mio.core.server

import com.mine.mio.core.domain.session.AgentDisplayEvent
import com.mine.mio.core.domain.session.AgentLiveView
import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.domain.session.AgentTerminalEvent
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.Goal
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.PartPatchCodec
import com.mine.mio.core.server.api.ServerEvent
import com.mine.mio.core.server.api.ServerEventEnvelope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServerEventBusReplayTest {

    @Test
    fun lastEventIdReplaysMissedWindowExactlyWithoutDuplicatesAndContinuesLive() = runBlocking {
        val bus = ServerEventBus(replayCapacity = 64)
        try {
            val e1 = bus.publish(ServerEvent.DisplayStarted("s1", "r1"))
            val e2 = bus.publish(ServerEvent.DisplayPartsDelta("s1", "r1", 0L, 1L, listOf(com.mine.mio.core.server.api.PartPatch.Reset(listOf(ChatMessagePart.Text("A"))))))
            val e3 = bus.publish(ServerEvent.DisplayPartsDelta("s1", "r1", 1L, 2L, listOf(com.mine.mio.core.server.api.PartPatch.AppendText(0, "B"))))

            val received = mutableListOf<ServerEventEnvelope>()
            val done = CompletableDeferred<Unit>()
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                bus.events(afterSeq = e1.seq).collect { env ->
                    received += env
                    if (env.event is ServerEvent.DisplayEnded) done.complete(Unit)
                }
            }
            val e4 = bus.publish(ServerEvent.DisplayEnded("s1", "r1"))
            withTimeout(3_000) { done.await() }
            collector.cancel()

            // 回放区自动合并 e2+e3 为连续 delta(0->2) 并在其后无缝续接实时 e4(Ended)，零漏字、零重复、零 Invalidate(ALL)
            assertTrue(received.none { it.event is ServerEvent.Invalidate })
            assertEquals(e4.seq, received.last().seq)
            assertTrue(received.last().event is ServerEvent.DisplayEnded)
            val deltas = received.mapNotNull { it.event as? ServerEvent.DisplayPartsDelta }
            assertEquals(0L, deltas.first().baseRev)
            assertEquals(2L, deltas.last().rev)
            val buf = com.mine.mio.core.model.LivePartBuffer()
            for (d in deltas) assertTrue(buf.apply(PartPatchCodec.toDeltas(d.ops)))
            val rebuilt = buf.snapshot()
            assertEquals("AB", (rebuilt.single() as ChatMessagePart.Text).content)
        } finally {
            bus.close()
        }
    }

    @Test
    fun replayMissOrServerRestartEmitsInvalidateAll() = runBlocking {
        val bus = ServerEventBus(replayCapacity = 4)
        try {
            repeat(10) { i ->
                bus.publish(ServerEvent.Invalidate(InvalidateScopes.SESSIONS, "s$i"))
            }
            // afterSeq=2 已被 4 槽环形窗挤出 → 必须发 Invalidate(ALL)
            val overflowFirst = CompletableDeferred<ServerEventEnvelope>()
            val c1 = launch(start = CoroutineStart.UNDISPATCHED) {
                bus.events(afterSeq = 2L).collect { overflowFirst.complete(it) }
            }
            val gotOverflow = withTimeout(2_000) { overflowFirst.await() }
            c1.cancel()
            assertTrue(gotOverflow.event is ServerEvent.Invalidate && (gotOverflow.event as ServerEvent.Invalidate).scope == InvalidateScopes.ALL)

            // afterSeq=999 > currentSeq(10) 说明服务端重启 → 必须发 Invalidate(ALL)
            val restartFirst = CompletableDeferred<ServerEventEnvelope>()
            val c2 = launch(start = CoroutineStart.UNDISPATCHED) {
                bus.events(afterSeq = 999L).collect { restartFirst.complete(it) }
            }
            val gotRestart = withTimeout(2_000) { restartFirst.await() }
            c2.cancel()
            assertTrue(gotRestart.event is ServerEvent.Invalidate && (gotRestart.event as ServerEvent.Invalidate).scope == InvalidateScopes.ALL)
        } finally {
            bus.close()
        }
    }

    @Test
    fun bridgePresentationEmitsContinuousDeltaChainCoalescesBackpressureAndTracksSnapshot() = runBlocking {
        val bus = ServerEventBus(replayCapacity = 256)
        val displayFlow = MutableSharedFlow<AgentDisplayEvent>(extraBufferCapacity = 64)
        val presentation = object : AgentPresentation {
            override val events: Flow<AgentDisplayEvent> = displayFlow
            override val terminalEvents: Flow<AgentTerminalEvent> = emptyFlow()
            override fun running(sessionId: String): Flow<Boolean> = emptyFlow()
            override fun live(sessionId: String): Flow<AgentLiveView?> = emptyFlow()
            override fun observeGoal(sessionId: String): StateFlow<Goal?> = MutableStateFlow(null)
        }
        val jobs = bus.bridgePresentation(presentation, this)
        val gate = CompletableDeferred<Unit>()
        val received = mutableListOf<ServerEventEnvelope>()
        val done = CompletableDeferred<Unit>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            bus.events.collect { env ->
                if (received.isEmpty()) gate.await()
                received += env
                if (env.event is ServerEvent.DisplayEnded) done.complete(Unit)
            }
        }
        try {
            delay(20)
            displayFlow.tryEmit(AgentDisplayEvent.Started("s1", "r1"))
            val text = StringBuilder()
            repeat(50) { i ->
                text.append("字$i")
                displayFlow.tryEmit(AgentDisplayEvent.Parts("s1", "r1", listOf(ChatMessagePart.Text(text.toString()))))
            }
            delay(30)
            val snap = bus.activePartsSnapshot("s1")
            assertNotNull(snap)
            assertEquals("r1", snap.replyId)
            assertEquals(50L, snap.rev)
            assertEquals(text.toString(), (snap.parts.single() as ChatMessagePart.Text).content)

            displayFlow.tryEmit(AgentDisplayEvent.Ended("s1", "r1"))
            gate.complete(Unit)
            withTimeout(3_000) { done.await() }

            // 合并后的 DisplayPartsDelta 必须保持 baseRev -> rev 严格连续，且完整重建出最终 50 段拼接正文
            val deltas = received.mapNotNull { it.event as? ServerEvent.DisplayPartsDelta }
            assertTrue(deltas.isNotEmpty())
            assertEquals(0L, deltas.first().baseRev)
            assertEquals(50L, deltas.last().rev)
            assertTrue(deltas.zipWithNext().all { (a, b) -> a.rev == b.baseRev })

            val buf = com.mine.mio.core.model.LivePartBuffer()
            for (d in deltas) {
                assertTrue(buf.apply(PartPatchCodec.toDeltas(d.ops)))
            }
            val rebuilt = buf.snapshot()
            assertEquals(text.toString(), (rebuilt.single() as ChatMessagePart.Text).content)
            assertNull(bus.activePartsSnapshot("s1"), "Ended 后应释放差量追踪条目")
        } finally {
            collector.cancel()
            jobs.forEach { it.cancel() }
            bus.close()
        }
    }

    // 回归：回合中途发生非终态 Invalidate(MESSAGES, id=s1, replyId=null)（如用户行落库/压缩/回执）
    // 绝不能清空 ServerPartsDeltaTracker 导致服务端 rev 归零、后续工具帧被客户端误判 Duplicate 丢弃。
    @Test
    fun nonTerminalMessagesInvalidateNeverResetsActiveDeltaRev() = runBlocking {
        val bus = ServerEventBus(replayCapacity = 64)
        val displayFlow = MutableSharedFlow<AgentDisplayEvent>(extraBufferCapacity = 16)
        val presentation = object : AgentPresentation {
            override val events: Flow<AgentDisplayEvent> = displayFlow
            override val terminalEvents: Flow<AgentTerminalEvent> = emptyFlow()
            override fun running(sessionId: String): Flow<Boolean> = emptyFlow()
            override fun live(sessionId: String): Flow<AgentLiveView?> = emptyFlow()
            override fun observeGoal(sessionId: String): StateFlow<Goal?> = MutableStateFlow(null)
        }
        val jobs = bus.bridgePresentation(presentation, this)
        val deltas = mutableListOf<ServerEvent.DisplayPartsDelta>()
        val done = CompletableDeferred<Unit>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            bus.events.collect { env ->
                val d = env.event as? ServerEvent.DisplayPartsDelta ?: return@collect
                deltas += d
                if (deltas.size == 2) done.complete(Unit)
            }
        }
        try {
            delay(20)
            val t1 = ChatMessagePart.Tool("workenv_grep", running = true, toolCallId = "c1")
            val t2 = ChatMessagePart.Tool("workenv_read_file", running = true, toolCallId = "c2")
            displayFlow.tryEmit(AgentDisplayEvent.Started("s1", "r1"))
            displayFlow.tryEmit(AgentDisplayEvent.Parts("s1", "r1", listOf(t1)))
            delay(20)
            // 模拟中途非终态 MESSAGES 刷新（replyId = null）
            bus.invalidate(InvalidateScopes.MESSAGES, id = "s1", replyId = null)
            displayFlow.tryEmit(AgentDisplayEvent.Parts("s1", "r1", listOf(t1, t2)))
            withTimeout(3_000) { done.await() }

            assertEquals(0L, deltas[0].baseRev)
            assertEquals(1L, deltas[0].rev)
            assertEquals(1L, deltas[1].baseRev, "非终态 Invalidate 后 rev 不得归零")
            assertEquals(2L, deltas[1].rev)
        } finally {
            collector.cancel()
            jobs.forEach { it.cancel() }
            bus.close()
        }
    }
}
