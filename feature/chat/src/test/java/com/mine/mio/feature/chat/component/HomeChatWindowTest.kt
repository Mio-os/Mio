package com.mine.mio.feature.chat.component

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.SavedScroll
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownDisplayInputs
import com.mine.mio.feature.chat.message.parts.richtext.PreparedMarkdown
import org.junit.Assert.assertEquals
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
        repeat(2) { assertEquals(rows, first!!.page.messages) }
        home.returned()
        assertNull(home.departure)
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

    private fun message(text: String) = ChatMessage(text, ChatRole.Assistant, listOf(ChatMessagePart.Text(text)))
}
