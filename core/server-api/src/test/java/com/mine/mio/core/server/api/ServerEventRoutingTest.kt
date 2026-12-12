package com.mine.mio.core.server.api

import com.mine.mio.core.model.ChatMessagePart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServerEventRoutingTest {

    @Test
    fun sessionIdOrNullRoutesSessionEventsAndIgnoresNonSessionInvalidates() {
        assertEquals("s1", ServerEvent.DisplayStarted("s1", "r1").sessionIdOrNull())
        assertEquals("s1", ServerEvent.SessionSnapshot(SessionSnapshotDto(sessionId = "s1")).sessionIdOrNull())
        assertEquals("s1", ServerEvent.Invalidate(InvalidateScopes.MESSAGES, id = "s1").sessionIdOrNull())
        assertEquals("s1", ServerEvent.Invalidate(InvalidateScopes.SESSIONS, id = "s1").sessionIdOrNull())
        assertNull(ServerEvent.Invalidate(InvalidateScopes.PROVIDERS, id = "p1").sessionIdOrNull())
        assertNull(ServerEvent.Invalidate(InvalidateScopes.ALL).sessionIdOrNull())
        assertNull(ServerEvent.Heartbeat(0L).sessionIdOrNull())
    }

    @Test
    fun coalesceMergesAdjacentDeltasAndStopsAtSessionSnapshotOrInvalidateAll() {
        val q = ArrayDeque<ServerEventEnvelope>()
        q.addLast(env(1, ServerEvent.DisplayPartsDelta("s1", "r1", 0L, 1L, listOf(PartPatch.AppendText(0, "a")))))
        assertTrue(coalesceServerEventTail(q, env(2, ServerEvent.DisplayPartsDelta("s1", "r1", 1L, 2L, listOf(PartPatch.AppendText(0, "b"))))))
        assertEquals(1, q.size)
        val merged = q.single().event as ServerEvent.DisplayPartsDelta
        assertEquals(0L, merged.baseRev)
        assertEquals(2L, merged.rev)

        // SessionSnapshot for same session must act as barrier
        q.addLast(env(3, ServerEvent.SessionSnapshot(SessionSnapshotDto(sessionId = "s1"))))
        assertFalse(coalesceServerEventTail(q, env(4, ServerEvent.DisplayPartsDelta("s1", "r1", 2L, 3L, listOf(PartPatch.AppendText(0, "c"))))))

        // Invalidate(ALL) must act as barrier for any session
        q.clear()
        q.addLast(env(1, ServerEvent.DisplayParts("s1", "r1", listOf(ChatMessagePart.Text("a")))))
        q.addLast(env(2, ServerEvent.Invalidate(InvalidateScopes.ALL)))
        assertFalse(coalesceServerEventTail(q, env(3, ServerEvent.DisplayParts("s1", "r1", listOf(ChatMessagePart.Text("ab"))))))
    }

    @Test
    fun coalesceAcrossInterleavedEventsPreservesStrictMonotonicSeqOrder() {
        val q = ArrayDeque<ServerEventEnvelope>()
        q.addLast(env(10, ServerEvent.DisplayPartsDelta("s1", "r1", 0L, 1L, listOf(PartPatch.AppendText(0, "a")))))
        q.addLast(env(11, ServerEvent.LiveState("s1", running = true)))
        assertTrue(coalesceServerEventTail(q, env(12, ServerEvent.DisplayPartsDelta("s1", "r1", 1L, 2L, listOf(PartPatch.AppendText(0, "b"))))))
        assertEquals(listOf(11L, 12L), q.map { it.seq })
        val tail = q.last().event as ServerEvent.DisplayPartsDelta
        assertEquals(0L, tail.baseRev)
        assertEquals(2L, tail.rev)
    }

    private fun env(seq: Long, event: ServerEvent) = ServerEventEnvelope(seq = seq, timestampMs = seq, event = event)
}
