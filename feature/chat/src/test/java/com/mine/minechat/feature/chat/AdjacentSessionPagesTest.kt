package com.mine.minechat.feature.chat

import com.mine.minechat.core.model.SessionTimeline
import com.mine.minechat.core.model.TimelineWindow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AdjacentSessionPagesTest {
    @Test
    fun keepsOnePreparedPagePerEdgeAndStartsTheDragDirectionFirst() = runBlocking {
        withTimeout(3_000) {
            val started = Channel<SessionPageEdge>(Channel.UNLIMITED)
            val release = CompletableDeferred<Unit>()
            val older = SessionPageEdge("session", "start", true)
            val newer = SessionPageEdge("session", "end", false)
            val pages = AdjacentSessionPages(this) { edge ->
                started.send(edge)
                if (edge == newer) release.await()
                TimelineWindow(SessionTimeline(emptyList(), emptyMap()), false, 0, edge.message)
            }
            pages.warm(newer, older)
            assertEquals(newer, started.receive())
            assertEquals(null, started.tryReceive().getOrNull())
            val join = pages.request(newer)
            assertSame(join, pages.request(newer))
            release.complete(Unit)
            assertEquals("end", join.await()?.restoredAnchorId)
            assertEquals(older, started.receive())
            assertEquals("start", pages.request(older).await()?.restoredAnchorId)
            assertEquals(null, started.tryReceive().getOrNull())
            pages.clear()
        }
    }

    @Test
    fun switchingSessionsCancelsTheInFlightPageAndTheQueuedOppositePage() = runBlocking {
        withTimeout(3_000) {
            val started = Channel<SessionPageEdge>(Channel.UNLIMITED)
            val older = SessionPageEdge("session", "start", true)
            val newer = SessionPageEdge("session", "end", false)
            val pages = AdjacentSessionPages(this) { edge ->
                started.send(edge)
                awaitCancellation()
            }
            pages.warm(older, newer)
            assertEquals(older, started.receive())
            val first = pages.request(older)
            val second = pages.request(newer)
            pages.clear()
            first.join()
            second.join()
            assertTrue(first.isCancelled)
            assertTrue(second.isCancelled)
            assertEquals(null, started.tryReceive().getOrNull())
        }
    }
}
