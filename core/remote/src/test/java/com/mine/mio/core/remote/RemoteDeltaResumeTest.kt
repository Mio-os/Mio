package com.mine.mio.core.remote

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
        assertEquals("你好", (r1.parts.single() as ChatMessagePart.Text).content)

        val r2 = recon.applyDelta(
            ServerEvent.DisplayPartsDelta("s1", "r1", 1L, 2L, listOf(PartPatch.AppendText(0, "世界"))),
        )
        assertIs<RemotePartsReconstructor.DeltaResult.Applied>(r2)
        assertEquals("你好世界", (r2.parts.single() as ChatMessagePart.Text).content)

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
        assertEquals("你好世界完整！", (r6.parts.single() as ChatMessagePart.Text).content)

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
}
