package com.mine.mio.feature.chat.message

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.message.MessageTimelineIntegrationFixture.Companion.ReplyId
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceSpan
import com.mine.mio.feature.chat.message.parts.richtext.DocumentReasoningMaxHeight
import com.mine.mio.feature.chat.message.presentation.ReadAnchor
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Actual new page, existing process/thinking folds, shared source compiler, inner Lazy and
 * production read-position protocol. State changes only; no UI/input injection. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w480dp-h900dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MessageTimelineThinkingReadTest {
    @get:Rule val compose = createComposeRule()

    @Test fun coldLongThoughtRestoresSourceThenKeepsItAcrossFontAndWidthChanges() {
        val thought = (1..1600).joinToString(" ") { "Reasoning word $it **literal**" }
        val point = thought.indexOf("Reasoning word 700")
        val initial = ReadAnchor(ReplyId, PartKey.Thinking(0), "think", SourceSpan(point, point),
            viewportOffsetPx = 0, innerScrollPx = 80, textPosition = true, expanded = true)
        val fixture = MessageTimelineIntegrationFixture(compose, withTools = false,
            initialSaved = SavedScroll(ReplyId, 0, readAnchor = initial))
        fixture.messages = fixture.messages.map { if (it.id == ReplyId) it.copy(parts = listOf(
            ChatMessagePart.Thinking(thought, createdAt = 1, finishedAt = 2),
            ChatMessagePart.Text(MessageTimelineIntegrationFixture.body(70, "AFTER THOUGHT")))) else it }
        try {
            fixture.mount()
            fixture.await { !fixture.state.restoring && fixture.sourceY(initial) != null }
            assertEquals("Cold recovery must locate an actual distant thought character", 0.0,
                checkNotNull(fixture.sourceY(initial)).toDouble(), 1.0)
            val captured = checkNotNull(fixture.read().readAnchor)
            assertEquals(PartKey.Thinking(0), captured.partKey)
            assertTrue(captured.textPosition)
            assertTrue("The actual inner viewport must read the thought middle, never its first chunk", captured.s1Span.start > 10_000)
            val y = checkNotNull(fixture.sourceY(captured))
            assertBoundedThought(fixture)
            val active = compose.onAllNodesWithText("Reasoning word", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size
            assertTrue("Thought text must really compose", active > 0)
            assertTrue("A long thought must not compose its entire document", active < thought.length / 2048)
            compose.runOnIdle { fixture.width = 300.dp; fixture.fontScale = 1.2f }
            fixture.await { !fixture.state.restoring && fixture.sourceY(captured) != null }
            fixture.settle(1200)
            assertEquals("The same source character survives both inner and outer remeasurement", y.toDouble(),
                checkNotNull(fixture.sourceY(captured)).toDouble(), 1.0)
            assertBoundedThought(fixture)
            compose.runOnIdle {
                assertFalse(fixture.state.follow.isFollowing)
                assertTrue(fixture.processes.step(com.mine.mio.feature.chat.message.presentation.RowKey(
                    ReplyId, PartKey.Thinking(0), "think").toString()).value)
            }
        } finally { fixture.close() }
    }

    @Test fun deletingTheReadMessageRestoresItsRealNeighbourAndEndsTheRequest() {
        val fixture = MessageTimelineIntegrationFixture(compose, withTools = false)
        try {
            fixture.mount()
            fixture.await { fixture.document("history-12") != null }
            val index = compose.runOnIdle { fixture.state.rows.indexOfFirst {
                it.key.messageId == "history-12" && it.payload is com.mine.mio.feature.chat.message.presentation.RowPayload.DocumentBlockPayload } }
            fixture.goto(index, 80)
            val captured = fixture.read()
            assertEquals("history-12", captured.anchorId)
            val neighbour = checkNotNull(captured.previousId)
            compose.runOnIdle { fixture.messages = fixture.messages.filterNot { it.id == captured.anchorId } }
            try {
                fixture.await { fixture.state.rows.none { it.key.messageId == captured.anchorId } && !fixture.state.restoring }
            } catch (failure: Throwable) {
                throw AssertionError(compose.runOnIdle {
                    "deleted=${captured.anchorId} expected=$neighbour rows=${fixture.state.rows.map { it.key }} " +
                        "request=${fixture.state.readRequest} target=${fixture.state.bridge.activeTarget} " +
                        "receipt=${fixture.state.receipt} first=${fixture.state.list.firstVisibleItemIndex}/${fixture.state.list.firstVisibleItemScrollOffset} " +
                        "visible=${fixture.state.list.layoutInfo.visibleItemsInfo.map { "${it.key}:${it.size}" }}"
                }, failure)
            }
            fixture.settle(700)
            assertEquals("The saved surviving neighbour owns the replacement read position", neighbour, fixture.read().anchorId)
            compose.runOnIdle {
                assertFalse(fixture.state.scroll.rowsPending)
                assertFalse(fixture.state.follow.isFollowing)
            }
        } finally { fixture.close() }
    }

    private fun assertBoundedThought(fixture: MessageTimelineIntegrationFixture) = compose.runOnIdle {
        val row = fixture.state.rows.single { it.key.messageId == ReplyId && it.key.partKey == PartKey.Thinking(0) && it.key.blockSlotId == "think" }
        val actualHeight = checkNotNull(fixture.state.positions.rowHeight(row.key))
        val scale = fixture.state.positions.viewport!!.size.width / fixture.width.value
        assertTrue("The real fold has a bounded inner viewport, actual=$actualHeight", actualHeight > 0 &&
            actualHeight <= (DocumentReasoningMaxHeight.value + 96) * scale)
    }
}
