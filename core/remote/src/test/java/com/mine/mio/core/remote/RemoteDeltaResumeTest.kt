package com.mine.mio.core.remote

import com.mine.mio.core.domain.session.AgentDisplayEvent
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.PartPatch
import com.mine.mio.core.server.api.ServerEvent
import com.mine.mio.core.server.api.ServerEventEnvelope
import com.mine.mio.core.server.api.ServerNodeProfile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteDeltaResumeTest {

    @Test
    fun reconstructorHandlesContinuousDeltaDuplicateGapAndSnapshotHydration() {
        val recon = RemotePartsReconstructor()

        val r1 = recon.applyDelta(
            ServerEvent.DisplayPartsDelta("s1", "r1", 0L, 1L, listOf(PartPatch.Reset(listOf(ChatMessagePart.Text("你好"))))),
        )
        assertIs<RemotePartsReconstructor.DeltaResult.Applied>(r1)
        assertEquals("你好", (recon.snapshot("s1", "r1")!!.single() as ChatMessagePart.Text).content)

        val r2 = recon.applyDelta(
            ServerEvent.DisplayPartsDelta("s1", "r1", 1L, 2L, listOf(PartPatch.AppendText(0, "世界"))),
        )
        assertIs<RemotePartsReconstructor.DeltaResult.Applied>(r2)
        assertEquals("你好世界", (recon.snapshot("s1", "r1")!!.single() as ChatMessagePart.Text).content)

        // 重放重复帧幂等吞掉
        val dup = recon.applyDelta(
            ServerEvent.DisplayPartsDelta("s1", "r1", 1L, 2L, listOf(PartPatch.AppendText(0, "世界"))),
        )
        assertIs<RemotePartsReconstructor.DeltaResult.Duplicate>(dup)

        // 跳号返回 NeedSnapshot 触发快照自愈
        val gap = recon.applyDelta(
            ServerEvent.DisplayPartsDelta("s1", "r1", 5L, 6L, listOf(PartPatch.AppendText(0, "！"))),
        )
        assertIs<RemotePartsReconstructor.DeltaResult.NeedSnapshot>(gap)

        // 快照水合至 rev=5 后，紧接着 rev 5->6 可无缝接上
        val hydrated = recon.hydrate("s1", "r1", listOf(ChatMessagePart.Text("你好世界完整")), rev = 5L)
        assertEquals("你好世界完整", (hydrated!!.single() as ChatMessagePart.Text).content)
        // 旧 rev 快照不覆盖新状态
        assertNull(recon.hydrate("s1", "r1", listOf(ChatMessagePart.Text("旧")), rev = 3L))

        val r6 = recon.applyDelta(
            ServerEvent.DisplayPartsDelta("s1", "r1", 5L, 6L, listOf(PartPatch.AppendText(0, "！"))),
        )
        assertIs<RemotePartsReconstructor.DeltaResult.Applied>(r6)
        assertEquals("你好世界完整！", (recon.snapshot("s1", "r1")!!.single() as ChatMessagePart.Text).content)

        assertEquals("你好世界完整！", (recon.consumeLatest("s1", "r1").single() as ChatMessagePart.Text).content)
    }

    @Test
    fun streamResumeSeamlessOnExactNextSeqAndFallbacksOnOldServerGapOrRestart() = runBlocking {
        val http = RemoteHttpClient(ServerNodeProfile(id = "n1", name = "test", baseUrl = "http://127.0.0.1:1"), OkHttpClient())
        val stream = ServerEventStream(http, autoStart = false)
        val received = mutableListOf<ServerEventEnvelope>()
        val done = CompletableDeferred<Unit>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            stream.events.collect { env ->
                received += env
                if (received.size >= 5) done.complete(Unit)
            }
        }
        try {
            // 1. 收到 seq=10
            stream.dispatch(ServerEventEnvelope(10L, 1L, ServerEvent.DisplayStarted("s1", "r1")))
            assertEquals(10L, stream.currentLastSeq())

            // 2. 重连后命中回放窗：首条正好是 seq=11 → 零 Invalidate(ALL)
            val afterExact = stream.dispatchFromNetwork(
                ServerEventEnvelope(11L, 2L, ServerEvent.DisplayPartsDelta("s1", "r1", 0L, 1L, listOf(PartPatch.Reset(listOf(ChatMessagePart.Text("ok")))))),
                resumedFromSeq = 10L,
            )
            assertNull(afterExact)
            assertEquals(11L, stream.currentLastSeq())

            // 3. 模拟连到老服务端未回放：重连带 11 却直接收到 seq=15 → 自动补发一次 Invalidate(ALL)
            val afterGap = stream.dispatchFromNetwork(
                ServerEventEnvelope(15L, 3L, ServerEvent.DisplayEnded("s1", "r1")),
                resumedFromSeq = 11L,
            )
            assertNull(afterGap)

            // 4. 模拟老服务端重启 seq 归 1：自动补发一次 Invalidate(ALL)
            stream.dispatchFromNetwork(
                ServerEventEnvelope(1L, 4L, ServerEvent.DisplayStarted("s1", "r2")),
                resumedFromSeq = 15L,
            )
            withTimeout(2_000) { done.await() }

            // 期望序：[seq=10 Started, seq=11 Delta, Invalidate(ALL), seq=15 Ended, Invalidate(ALL), seq=1 Started]
            assertTrue(received[0].event is ServerEvent.DisplayStarted)
            assertTrue(received[1].event is ServerEvent.DisplayPartsDelta)
            assertTrue(received[2].event is ServerEvent.Invalidate && (received[2].event as ServerEvent.Invalidate).scope == InvalidateScopes.ALL)
            assertTrue(received[3].event is ServerEvent.DisplayEnded)
            assertTrue(received[4].event is ServerEvent.Invalidate && (received[4].event as ServerEvent.Invalidate).scope == InvalidateScopes.ALL)
        } finally {
            collector.cancel()
            stream.close()
        }
    }

    // 回归：聊天 UI（KernelEventProjection）与流体云通知（AgentLiveUpdateCoordinator）同时订阅 presentation.events 时，
    // 绝不能互相抢吃 DisplayPartsDelta 导致另一侧连续 5 个工具调用全被判 Duplicate 丢失。
    @Test
    fun multipleDisplayCollectorsAllReceiveEveryToolCallDeltaWithoutTheft() = runBlocking {
        val http = RemoteHttpClient(ServerNodeProfile(id = "n1", name = "test", baseUrl = "http://127.0.0.1:1"), OkHttpClient())
        val stream = ServerEventStream(http, autoStart = false)
        val hub = RemoteSessionHub(http, stream)
        val presentation = RemoteAgentPresentation(http, stream, hub, stream.scope)

        val chatUiParts = mutableListOf<Int>()
        val liveNotifyParts = mutableListOf<Int>()
        val chatDone = CompletableDeferred<Unit>()
        val notifyDone = CompletableDeferred<Unit>()

        val chatBuf = com.mine.mio.core.model.LivePartBuffer()
        val notifyBuf = com.mine.mio.core.model.LivePartBuffer()
        val c1 = launch(start = CoroutineStart.UNDISPATCHED) {
            presentation.events.collect { ev ->
                if (ev is AgentDisplayEvent.PartDeltas) {
                    chatBuf.apply(ev.deltas)
                    chatUiParts += chatBuf.size
                } else if (ev is AgentDisplayEvent.Parts) {
                    chatBuf.reset(ev.parts)
                    chatUiParts += chatBuf.size
                }
                if (ev is AgentDisplayEvent.Ended) chatDone.complete(Unit)
            }
        }
        val c2 = launch(start = CoroutineStart.UNDISPATCHED) {
            presentation.events.collect { ev ->
                if (ev is AgentDisplayEvent.PartDeltas) {
                    notifyBuf.apply(ev.deltas)
                    liveNotifyParts += notifyBuf.size
                } else if (ev is AgentDisplayEvent.Parts) {
                    notifyBuf.reset(ev.parts)
                    liveNotifyParts += notifyBuf.size
                }
                if (ev is AgentDisplayEvent.Ended) notifyDone.complete(Unit)
            }
        }
        try {
            kotlinx.coroutines.delay(30)
            stream.dispatch(ServerEventEnvelope(1L, 1L, ServerEvent.DisplayStarted("s1", "r1")))
            repeat(5) { idx ->
                val tool = ChatMessagePart.Tool("tool_$idx", running = true, toolCallId = "c$idx")
                val ops = if (idx == 0) listOf(PartPatch.Reset(listOf(tool))) else listOf(PartPatch.AppendPart(tool))
                stream.dispatch(
                    ServerEventEnvelope(
                        seq = 2L + idx,
                        timestampMs = 2L + idx,
                        event = ServerEvent.DisplayPartsDelta("s1", "r1", baseRev = idx.toLong(), rev = idx + 1L, ops = ops),
                    ),
                )
                // 模拟真实多轮工具调用间隔，避免紧循环在 10µs 内被队列合帧；两个订阅者必须同步实时收到每一轮
                kotlinx.coroutines.delay(25)
            }
            stream.dispatch(ServerEventEnvelope(7L, 7L, ServerEvent.DisplayEnded("s1", "r1")))

            withTimeout(3_000) {
                chatDone.await()
                notifyDone.await()
            }
            assertEquals(listOf(1, 2, 3, 4, 5), chatUiParts, "聊天 UI 必须实时收到全部 5 次工具调用增量")
            assertEquals(listOf(1, 2, 3, 4, 5), liveNotifyParts, "通知协调器也必须同步收到全部 5 次工具调用增量")
        } finally {
            c1.cancel()
            c2.cancel()
            stream.close()
        }
    }

    @Test
    fun networkInvalidateAllUnconditionallyResetsLastSeqIncludingZeroAndLiveEventsRemainMonotonic() = runBlocking {
        val http = RemoteHttpClient(ServerNodeProfile(id = "n1", name = "test", baseUrl = "http://127.0.0.1:1"), OkHttpClient())
        val stream = ServerEventStream(http, autoStart = false)
        try {
            // 正常推进到 seq=500
            stream.dispatchFromNetwork(
                ServerEventEnvelope(500L, 1L, ServerEvent.DisplayStarted("s1", "r1")),
                resumedFromSeq = null,
            )
            assertEquals(500L, stream.currentLastSeq())

            // 反例：乱序/过期低 seq 绝不能回卷 lastSeq
            stream.dispatchFromNetwork(
                ServerEventEnvelope(42L, 2L, ServerEvent.DisplayEnded("s1", "r1")),
                resumedFromSeq = null,
            )
            assertEquals(500L, stream.currentLastSeq(), "普通事件低 seq 必须保持单调递增不回卷")

            // 心跳 seq=0 不影响 lastSeq
            stream.dispatchFromNetwork(
                ServerEventEnvelope(0L, 3L, ServerEvent.Heartbeat(3L, resumed = true)),
                resumedFromSeq = 500L,
            )
            assertEquals(500L, stream.currentLastSeq())

            // 正例：服务端重启后下发 seq=0 的 Invalidate(ALL)，必须无条件归零 lastSeq（杜绝死循环重连风暴）
            val afterZeroReset = stream.dispatchFromNetwork(
                ServerEventEnvelope(0L, 4L, ServerEvent.Invalidate(InvalidateScopes.ALL)),
                resumedFromSeq = null,
            )
            assertNull(afterZeroReset)
            assertEquals(0L, stream.currentLastSeq(), "网络 Invalidate(ALL, seq=0) 必须无条件归零 lastSeq")

            // 归零后的新事件 seq=1 正常推进
            stream.dispatchFromNetwork(
                ServerEventEnvelope(1L, 5L, ServerEvent.DisplayStarted("s1", "r2")),
                resumedFromSeq = null,
            )
            assertEquals(1L, stream.currentLastSeq())

            // 正例：服务端重启且已有若干事件，重连首帧直接收到 Invalidate(ALL, seq=5)（无 Heartbeat）也要清空 pendingResume 并重置到 5
            stream.dispatchFromNetwork(
                ServerEventEnvelope(200L, 6L, ServerEvent.DisplayEnded("s1", "r2")),
                resumedFromSeq = null,
            )
            assertEquals(200L, stream.currentLastSeq())
            val afterLowerReset = stream.dispatchFromNetwork(
                ServerEventEnvelope(5L, 7L, ServerEvent.Invalidate(InvalidateScopes.ALL)),
                resumedFromSeq = 200L,
            )
            assertNull(afterLowerReset)
            assertEquals(5L, stream.currentLastSeq(), "网络 Invalidate(ALL, seq=5) 必须无条件重置为 5")
        } finally {
            stream.close()
        }
    }
}
