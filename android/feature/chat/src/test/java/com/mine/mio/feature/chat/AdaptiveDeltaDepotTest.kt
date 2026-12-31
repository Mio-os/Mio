package com.mine.mio.feature.chat

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.PartDelta
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveDeltaDepotTest {

    @Test
    fun smoothsBurstArrivalAcrossMultipleTicksAndCatchesUpWithoutDataLoss() {
        val queue = ArrayDeque<Pair<Long, () -> Unit>>()
        val deliveredLengths = mutableListOf<Int>()
        var latestText = ""
        val depot = AdaptiveDeltaDepot(
            scheduleFlushDelayed = { delay, block -> queue.addLast(delay to block); null },
            onFlush = { _, parts, _, _ ->
                latestText = (parts.singleOrNull() as? ChatMessagePart.Text)?.content.orEmpty()
                deliveredLengths += latestText.length
            },
        )

        val burst = "Hello world! ".repeat(40) // 520 chars dumped at once (simulates 100-token network burst)
        depot.submitPartDeltas("r1", listOf(PartDelta.AppendPart(ChatMessagePart.Text(""))))
        depot.submitPartDeltas("r1", listOf(PartDelta.AppendText(0, burst)))

        var ticks = 0
        while (queue.isNotEmpty() && ticks < 20) {
            val (delay, block) = queue.removeFirst()
            assertEquals(STREAM_COALESCE_MS, delay)
            block()
            ticks++
        }

        assertEquals(burst, latestText)
        assertEquals(0, depot.pendingBacklogChars("r1"))
        assertTrue("Burst of 520 chars should smooth over 3..10 ticks, took $ticks ($deliveredLengths)", ticks in 3..10)
        // Strictly monotonic non-decreasing delivery
        for (i in 1 until deliveredLengths.size) {
            assertTrue(deliveredLengths[i] >= deliveredLengths[i - 1])
        }
    }

    @Test
    fun thinkingUses50msCadenceAndScrollPauseBuffersLosslessly() {
        val queue = ArrayDeque<Pair<Long, () -> Unit>>()
        val flushes = mutableListOf<String>()
        val depot = AdaptiveDeltaDepot(
            scheduleFlushDelayed = { delay, block -> queue.addLast(delay to block); null },
            onFlush = { _, parts, _, _ ->
                flushes += (parts.singleOrNull() as? ChatMessagePart.Thinking)?.content.orEmpty()
            },
        )

        depot.submitPartDeltas("r1", listOf(PartDelta.AppendPart(ChatMessagePart.Thinking("A", createdAt = 1L))))
        assertEquals(THINKING_STREAM_COALESCE_MS, queue.first().first)

        // User starts scrolling -> pause UI flushes while producer keeps feeding coal
        depot.setScrollPaused(true)
        depot.submitPartDeltas("r1", listOf(PartDelta.AppendThinking(0, "BCD")))
        depot.submitPartDeltas("r1", listOf(PartDelta.AppendThinking(0, "EFG")))
        while (queue.isNotEmpty()) queue.removeFirst().second()
        assertEquals("Scrolling must pause UI flushes", 0, flushes.size)

        // Non-destructive Home snapshot sees all buffered content
        val preview = (depot.snapshotParts("r1")!!.single() as ChatMessagePart.Thinking).content
        assertEquals("ABCDEFG", preview)

        // User stops scrolling -> resumes immediately
        depot.setScrollPaused(false)
        while (queue.isNotEmpty()) queue.removeFirst().second()
        assertEquals("ABCDEFG", flushes.last())
    }

    @Test
    fun flushNowDrainsEntireWarehouseImmediatelyIncludingSurrogatePairs() {
        val queue = ArrayDeque<() -> Unit>()
        var latest = ""
        val depot = AdaptiveDeltaDepot(
            scheduleFlush = { queue.addLast(it) },
            onFlush = { _, parts, _, _ ->
                latest = (parts.singleOrNull() as? ChatMessagePart.Text)?.content.orEmpty()
            },
        )
        val emojis = "🚀✨🌊".repeat(50) // UTF-16 surrogate pairs
        depot.submitPartDeltas("r1", listOf(PartDelta.AppendPart(ChatMessagePart.Text(""))))
        depot.submitPartDeltas("r1", listOf(PartDelta.AppendText(0, emojis)))

        // Tick once to verify surrogate pair is never split
        queue.removeFirst().invoke()
        assertTrue(latest.isNotEmpty() && latest.length < emojis.length)
        assertTrue("Playout chunk must not end with orphan high surrogate", !latest.last().isHighSurrogate())

        // Instant terminal drain
        depot.flushNow("r1")
        assertEquals(emojis, latest)
        assertEquals(0, depot.pendingBacklogChars("r1"))
    }

    @Test
    fun staleDelayedCallbackAfterFlushNowCannotDeleteNewerScheduleOrDoubleTick() {
        val queue = ArrayDeque<() -> Unit>()
        val flushes = mutableListOf<String>()
        val depot = AdaptiveDeltaDepot(
            scheduleFlushDelayed = { _, block -> queue.addLast(block); null },
            onFlush = { _, parts, _, _ ->
                flushes += (parts.singleOrNull() as? ChatMessagePart.Text)?.content.orEmpty()
            },
        )

        depot.submitPartDeltas("r1", listOf(PartDelta.AppendPart(ChatMessagePart.Text(""))))
        depot.submitPartDeltas("r1", listOf(PartDelta.AppendText(0, "First chunk")))
        assertEquals(1, queue.size)
        val staleCallback = queue.removeFirst()

        // flushNow drains immediately and invalidates staleCallback's generation token
        depot.flushNow("r1")
        assertEquals(listOf("First chunk"), flushes)

        // New delta schedules a fresh callback (token #2)
        val secondBurst = "Second ".repeat(10)
        depot.submitPartDeltas("r1", listOf(PartDelta.AppendText(0, secondBurst)))
        assertEquals(1, queue.size)

        // Older delayed coroutine wakes up late: must be a complete no-op (no tick, no deleting newer schedule)
        staleCallback()
        assertEquals(1, flushes.size)

        // A further delta while token #2 is still active must NOT schedule a duplicate callback
        depot.submitPartDeltas("r1", listOf(PartDelta.AppendText(0, "end")))
        assertEquals("Stale callback must not remove newer scheduled token", 1, queue.size)

        // Drain all legitimately scheduled ticks and verify exact full content
        while (queue.isNotEmpty()) queue.removeFirst().invoke()
        assertEquals("First chunk${secondBurst}end", flushes.last())
    }

    @Test
    fun staleDelayedCallbackAfterClearAndScrollUnpauseIsIgnored() {
        val queue = ArrayDeque<() -> Unit>()
        val flushes = mutableListOf<String>()
        val depot = AdaptiveDeltaDepot(
            scheduleFlushDelayed = { _, block -> queue.addLast(block); null },
            onFlush = { _, parts, _, _ ->
                flushes += (parts.singleOrNull() as? ChatMessagePart.Text)?.content.orEmpty()
            },
        )

        // 1) clear + key reuse
        depot.submitPartDeltas("r1", listOf(PartDelta.AppendPart(ChatMessagePart.Text("old"))))
        val staleAfterClear = queue.removeFirst()
        depot.clear("r1")
        depot.submitPartDeltas("r1", listOf(PartDelta.AppendPart(ChatMessagePart.Text("fresh"))))
        staleAfterClear()
        assertEquals(0, flushes.size)
        queue.removeFirst().invoke()
        assertEquals(listOf("fresh"), flushes)

        // 2) scroll pause -> unpause before old delayed callback wakes up
        depot.submitPartDeltas("r1", listOf(PartDelta.AppendText(0, "A".repeat(80))))
        val staleBeforePause = queue.removeFirst()
        depot.setScrollPaused(true)
        depot.submitPartDeltas("r1", listOf(PartDelta.AppendText(0, "B".repeat(80))))
        depot.setScrollPaused(false) // ticks immediately & schedules fresh callback for remaining backlog
        val countAfterResume = flushes.size
        staleBeforePause()
        assertEquals("Stale pre-pause callback must not double-tick after scroll resume", countAfterResume, flushes.size)
    }

    @Test
    fun cancellableJobIsCancelledOnFlushClearScrollResumeAndClearAll() {
        val jobs = mutableListOf<Job>()
        val depot = AdaptiveDeltaDepot(
            scheduleFlushDelayed = { _, _ -> Job().also { jobs += it } },
            onFlush = { _, _, _, _ -> },
        )

        depot.submitPartDeltas("r1", listOf(PartDelta.AppendPart(ChatMessagePart.Text("a"))))
        assertFalse(jobs.last().isCancelled)
        depot.flushNow("r1")
        assertTrue(jobs.last().isCancelled)

        depot.submitPartDeltas("r1", listOf(PartDelta.AppendText(0, "b")))
        assertFalse(jobs.last().isCancelled)
        depot.clear("r1")
        assertTrue(jobs.last().isCancelled)

        depot.submitPartDeltas("r1", listOf(PartDelta.AppendPart(ChatMessagePart.Text("c"))))
        val prePauseJob = jobs.last()
        depot.setScrollPaused(true)
        depot.submitPartDeltas("r1", listOf(PartDelta.AppendText(0, "d")))
        depot.setScrollPaused(false)
        assertTrue(prePauseJob.isCancelled)

        depot.submitPartDeltas("r2", listOf(PartDelta.AppendPart(ChatMessagePart.Text("e"))))
        val r2Job = jobs.last()
        depot.clearAll()
        assertTrue(r2Job.isCancelled)
    }
}
