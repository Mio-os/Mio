package com.mine.mio.feature.chat.component

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.SavedScroll
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownDisplayInputs
import com.mine.mio.feature.chat.message.parts.richtext.PreparedMarkdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class HomeChatWindowTest {
    private val inputs = MarkdownDisplayInputs(false, null, null)
    private val a = message("home-window-a")
    private val b = message("home-window-b")
    private val c = message("home-window-c")
    private val rows = listOf(a, b, c)
    private val cached = rows.associate { it.id to PreparedMarkdown(it, it.parts, emptyMap(), 0, inputs) }

    @Test fun tripBelongsToItsSessionAndCanBePreviewedMoreThanOnce() {
        val home = HomeChatWindow()
        home.displayed("main", PreparedChatContent(rows, emptyMap(), cached, false, 0), true, inputs, null)
        assertNull(home.departure)
        home.leave("another")
        assertNull(home.departure)
        home.leave("main")
        val first = home.departure
        assertNotNull(first)
        repeat(2) { assertEquals(rows, first!!.restore(CachedContent(rows, emptyMap()), inputs, true, null, false, 0)?.messages) }
        home.returned()
        assertNull(home.departure)
    }

    @Test fun currentRowsOwnOrderDeletionAndVersions() {
        val edited = b.copy(parts = listOf(ChatMessagePart.Text("new-home-window-b")))
        val latest = listOf(edited, c)
        val versions = mapOf(c.id to listOf(c.id, "alternate"))
        val page = trip().restore(CachedContent(latest, versions), inputs, true, null, true, 0)!!
        assertEquals(listOf(c), page.messages)
        assertEquals(setOf(c.id), page.bodies.keys)
        assertSame(cached[c.id], page.bodies[c.id])
        assertEquals(versions, page.versions)
    }

    @Test fun eachTripCapturesItsOwnPresentedTailAndReturnTarget() {
        val home = HomeChatWindow()
        val page = PreparedChatContent(rows, emptyMap(), cached, false, 0)
        val firstTail = message("first-live")
        home.displayed("main", page, true, inputs, null, firstTail)
        home.leave("main")
        val firstTarget = message("first-target")
        home.captureReturnSource(listOf(firstTarget))
        assertSame(firstTail, home.departure?.recovery?.beforeTail)
        assertSame(firstTarget, home.departure?.recovery?.targetTail)
        home.returned()
        val secondTail = message("second-live")
        home.displayed("main", page, true, inputs, null, secondTail)
        home.leave("main")
        val secondTarget = message("second-target")
        home.captureReturnSource(listOf(secondTarget))
        assertSame(secondTail, home.departure?.recovery?.beforeTail)
        assertSame(secondTarget, home.departure?.recovery?.targetTail)
    }

    @Test fun invalidRowPastReadingAnchorLeavesTheReaderOnThePreparedSegment() {
        val latest = listOf(a, message("home-window-unprepared"), c)
        val page = trip().restore(CachedContent(latest, emptyMap()), inputs, true, SavedScroll(a.id, 5), false, 0)!!
        assertEquals(listOf(a), page.messages)
        assertFalse(page.tailReady)
        assertFalse(page.canLoadNewer)
        assertEquals(2, page.newerCount)
    }

    @Test fun presentationSettingsCannotReuseAnIncompatiblePreparedBody() {
        assertNull(trip().restore(CachedContent(rows, emptyMap()), inputs.copy(latex = true), true, null, false, 0))
        assertNull(trip().restore(CachedContent(rows, emptyMap()), inputs, false, null, false, 0))
    }

    @Test fun onlyLiveReplyUsesCurrentPartsEvenWithNoSettledHistory() {
        val live = message("home-window-live")
        val content = CachedContent(listOf(live), emptyMap(), live.id)
        val base = trip().restore(content, inputs, true, null, false, 0)!!
        val visible = base.withPresentedTail(content, live.id, true, emptyMap())
        assertEquals(listOf(live), visible.messages)
    }

    @Test fun departedRowSurvivesAppendButMovesToASurvivingNeighbourAfterEdit() {
        val position = SavedScroll(b.id, 35, lastVisibleId = c.id, previousId = a.id)
        val read = DepartureRead(position, true, b.id, 35, b)
        val appended = b.copy(parts = listOf(ChatMessagePart.Text("home-window-b with a new tail")))
        assertSame(position, read.resolve(listOf(a, appended, c)))
        val edited = b.copy(parts = listOf(ChatMessagePart.Text("replacement")))
        assertEquals(SavedScroll(a.id, 0), read.resolve(listOf(a, edited, c)))
        assertEquals(SavedScroll(c.id, 0), read.resolve(listOf(c)))
        assertNull(read.resolve(listOf(edited)))
    }

    @Test fun departedRowSurvivesThinkingAppendAndToolCompletion() {
        val pendingTool = ChatMessagePart.Tool("audit", content = "running", arguments = "{}", running = true, toolCallId = "t1")
        val departed = ChatMessage("live", ChatRole.Assistant, listOf(ChatMessagePart.Thinking("step 1"), pendingTool))
        val position = SavedScroll(departed.id, 81, lastVisibleId = departed.id, previousId = a.id)
        val read = DepartureRead(position, false, departed.id, 81, departed)

        val grown = departed.copy(
            parts = listOf(
                ChatMessagePart.Thinking("step 1\nstep 2", finishedAt = 2000L),
                pendingTool.copy(content = "done", running = false),
                ChatMessagePart.Text("answer"),
            ),
        )
        assertSame(position, read.resolve(listOf(a, grown)))

        val rewrittenThinking = departed.copy(parts = listOf(ChatMessagePart.Thinking("unrelated"), pendingTool))
        assertEquals(SavedScroll(a.id, 0), read.resolve(listOf(a, rewrittenThinking)))
    }

    private fun trip(): HomeChatWindow.Window =
        HomeChatWindow.Window("main", PreparedChatContent(rows, emptyMap(), cached, false, 0), true, inputs, null)

    private fun message(text: String) = ChatMessage(text, ChatRole.Assistant, listOf(ChatMessagePart.Text(text)))
}
