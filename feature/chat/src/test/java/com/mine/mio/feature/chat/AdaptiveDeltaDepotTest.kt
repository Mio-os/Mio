package com.mine.mio.feature.chat

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.PartDelta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveDeltaDepotTest {

    @Test
    fun smoothsBurstArrivalAcrossMultipleTicksAndCatchesUpWithoutDataLoss() {
        val queue = ArrayDeque<Pair<Long, () -> Unit>>()
        val deliveredLengths = mutableListOf<Int>()
        var latestText = ""
        val depot = AdaptiveDeltaDepot(
            scheduleFlushDelayed = { delay, block -> queue.addLast(delay to block) },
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
            scheduleFlushDelayed = { delay, block -> queue.addLast(delay to block) },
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
}
