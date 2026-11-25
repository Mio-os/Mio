package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.component.DepartureRead
import com.mine.mio.feature.chat.component.HomeChatWindow
import com.mine.mio.feature.chat.component.LocalHomeChatWindow
import com.mine.mio.feature.chat.component.PreparedChatContent
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownDisplayInputs
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceSpan
import com.mine.mio.feature.chat.message.presentation.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// Regression: real production departure resolver and capture effect; no injected UI.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HomeReadCheckpointTest {
    @get:Rule val compose = createComposeRule()

    @Test fun `appending existing thinking preserves the departed source anchor`() {
        val before = assistant(listOf(ChatMessagePart.Thinking("already readable")))
        val current = before.copy(parts = listOf(ChatMessagePart.Thinking("already readable plus background work")))
        val departure = departure(before)
        assertEquals("A same-source prefix append must not select an older neighbouring message", departure.position,
            departure.resolve(listOf(previous(), current)))
    }

    @Test fun `completion of existing tool preserves the departed source anchor`() {
        val pending = ChatMessagePart.Tool("tool", content = "old", arguments = "{}", running = true, toolCallId = "t1")
        val before = assistant(listOf(pending))
        val current = before.copy(parts = listOf(pending.copy(content = "old result", running = false)))
        val departure = departure(before)
        assertEquals("Finishing the same tool is ordinary source growth, not removal of the anchor", departure.position,
            departure.resolve(listOf(previous(), current)))
    }

    @Test fun `leaving after reading another restored body row saves the current block not the original block`() {
        val home = HomeChatWindow()
        val message = assistant(listOf(ChatMessagePart.Text((0..50).joinToString("\n\n") { "body-$it" })))
        val messages = listOf(message)
        val rows = (0..9).map { index -> ChatRow(RowKey("reply", PartKey.Body(0), "block-$index"),
            RowContentType.PARAGRAPH, 1, SourceSpan(index * 10, index * 10 + 10),
            GroupDecoration("reply", SurfaceRole.ASSISTANT_BODY, 0, index == 0, index == 9), RowPayload.PlainTextPayload("body")) }
        val oldBlock = SavedBodyBlock(0, 0, 7, 393, 1f, 1f)
        val restored = SavedScroll("reply", 13, oldBlock, readAnchor = ReadAnchor("reply", PartKey.Body(0), "block-4", rows[4].s1Span))
        val state = MessageTimelineState(ConsumerKey("home-capture", 1), rows, restored, null, 24f, 12f)
        state.cancelRestore()
        val presentation = PagePresentation(TimelinePresentation(messages, emptyMap(), rows, revision = 1), emptyMap(), messages)
        compose.setContent {
            MioTheme {
                SideEffect { home.displayed("s", PreparedChatContent(messages, emptyMap(), emptyMap(), false, 0),
                    false, MarkdownDisplayInputs(false, null, null), null) }
                CompositionLocalProvider(LocalHomeChatWindow provides home) {
                    MessageTimelineEffects(state, "s", rows, presentation, null, false, 0f, null)
                    LazyColumn(Modifier.width(240.dp).height(180.dp).onGloballyPositioned { state.positions.viewport = it }, state = state.list) {
                        itemsIndexed(rows, key = { _, row -> row.key.toString() }) { _, row ->
                            Box(Modifier.width(240.dp).height(100.dp).onGloballyPositioned { state.positions.placeRow(row, it) })
                        }
                    }
                }
            }
        }
        compose.runOnIdle {
            assertEquals("Fixture must really show the later body row", 4, state.list.firstVisibleItemIndex)
            assertEquals(13, state.list.firstVisibleItemScrollOffset)
            val actual = requireNotNull(state.captureRead())
            assertEquals("block-4", actual.readAnchor?.blockSlotId)
            home.leave("s")
            val read = requireNotNull(home.departure?.read)
            assertEquals(rows[4].key.toString(), read.rowKey)
            assertEquals("Home must retain the actual source checkpoint, not the old body ordinal", actual.readAnchor, read.position.readAnchor)
            assertEquals(13, read.position.offset)
            assertEquals(null, read.position.block)
        }
    }

    @Test fun `new explicit read intent prevents an old Home target from restoring following`() {
        val row = ChatRow(RowKey("reply", PartKey.Body(0), "body"), RowContentType.PARAGRAPH, 1,
            SourceSpan(0, 10), GroupDecoration("reply", SurfaceRole.ASSISTANT_BODY, 0, true, true), RowPayload.PlainTextPayload("target"))
        val saved = SavedScroll("reply", 0, readAnchor = ReadAnchor("reply", PartKey.Body(0), "body", row.s1Span))
        val target = assistant(listOf(ChatMessagePart.Text("background target")))
        val departure = DepartureRead(saved, true, row.key.toString(), 0, target)
        val state = MessageTimelineState(ConsumerKey("read-intent", 1), listOf(row), saved, departure,
            24f, 12f, listOf(target))
        state.bridge.beginRecovery("reply", 1, 1, 10, saved.readAnchor, true, mapOf(row.key to 1L))
        assertTrue(state.follow.protectsHomeRead)
        assertTrue(state.restoring)
        state.scroll.read()
        assertFalse(state.follow.protectsHomeRead)
        assertFalse(state.restoring)
        assertFalse(state.bridge.isRecoveryPending)
        assertEquals(null, state.bridge.activeTarget)
        assertFalse(state.follow.resolveReturn(0f))
        state.follow.onLayout(0f)
        assertFalse("Late near-bottom layout cannot revive the overwritten read intent", state.follow.isFollowing)
    }

    @Test fun `Home return source is captured once and future appends cannot move it`() {
        val home = HomeChatWindow()
        val before = assistant(listOf(ChatMessagePart.Text("before")))
        val target = before.copy(parts = listOf(ChatMessagePart.Text("before background")))
        val future = before.copy(parts = listOf(ChatMessagePart.Text("before background future")))
        home.displayed("s", PreparedChatContent(listOf(before), emptyMap(), emptyMap(), false, 0), false,
            MarkdownDisplayInputs(false, null, null), null)
        home.leave("s")
        home.captureReturnSource(listOf(target))
        val recovery = requireNotNull(home.departure?.recovery)
        home.captureReturnSource(listOf(future))
        assertSame(recovery, home.departure?.recovery)
        assertSame(target, recovery.targetTail)
        assertTrue(recovery.contains(target))
        assertFalse(recovery.contains(future))
        home.returned()
        assertSame(recovery, home.returnSource?.recovery)
    }

    private fun departure(source: ChatMessage): DepartureRead {
        val position = SavedScroll("reply", 81, lastVisibleId = "reply", previousId = "previous")
        return DepartureRead(position, false, "reply", 81, source)
    }
    private fun assistant(parts: List<ChatMessagePart>) = ChatMessage("reply", ChatRole.Assistant, parts)
    private fun previous() = ChatMessage("previous", ChatRole.User, listOf(ChatMessagePart.Text("question")))
}
