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
import androidx.compose.ui.unit.Density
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

// Isolated chain audit: real production departure resolver and capture effect; no injected UI.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UiRecheckHomeReadProbeTest {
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
        val rows = (0..9).map { ordinal -> MessageReadRow(0, ReadBodySlice(ReadSlice.Body, 0, ordinal..ordinal)) }
        val oldBlock = SavedBodyBlock(0, 0, 7, 393, 1f, 1f)
        val restored = SavedScroll("reply", 7, oldBlock)
        val list = LazyListState(firstVisibleItemIndex = 4, firstVisibleItemScrollOffset = 13)
        val positions = BodyReadPositions()
        val follow = FollowState(24f, 12f).also { it.holdRead("fixture") }
        val scroll = MessageScrollController(list, follow, ListTouchFlag())
        compose.setContent {
            MioTheme {
                SideEffect { home.displayed("s", PreparedChatContent(messages, emptyMap(), emptyMap(), false, 0),
                    false, MarkdownDisplayInputs(false, null, null), null) }
                CompositionLocalProvider(LocalHomeChatWindow provides home) {
                    MessageListScrollEffects(scroll, "s", null, 0, 0f, null, false,
                        positions = positions, messages = messages, rows = rows, restoredPosition = restored)
                    LazyColumn(Modifier.width(240.dp).height(180.dp).onGloballyPositioned { positions.viewport = it }, state = list) {
                        itemsIndexed(rows, key = { _, row -> row.key(messages) }) { index, _ ->
                            Box(Modifier.width(240.dp).height(100.dp).onGloballyPositioned {
                                positions.place(ReadBlockKey("reply", 0, index), it, 393, Density(1f))
                            })
                        }
                    }
                }
            }
        }
        compose.runOnIdle {
            assertEquals("Fixture must really show the later body row", 4, list.firstVisibleItemIndex)
            assertEquals(13, list.firstVisibleItemScrollOffset)
            val actualBlock = positions.capture("reply", list.layoutInfo.beforeContentPadding)
            assertNotNull(actualBlock)
            assertEquals(4, actualBlock!!.ordinal)
            home.leave("s")
            val read = requireNotNull(home.departure?.read)
            assertEquals(rows[4].key(messages), read.rowKey)
            assertEquals("Home must retain the newly captured block, not the original restore checkpoint", 4, read.position.block?.ordinal)
            assertEquals(actualBlock.offset, read.position.block?.offset)
        }
    }

    @Test fun `new explicit read intent prevents an old Home target from restoring following`() {
        val follow = FollowState(24f, 12f)
        val scroll = MessageScrollController(LazyListState(), follow, ListTouchFlag())
        follow.restoreRead(true)
        scroll.pendingTail = true
        val target = assistant(listOf(ChatMessagePart.Text("background target")))
        val recovery = HomeTextRecovery(null, target)
        scroll.recovery = recovery
        assertTrue(scroll.recoveringHome)
        scroll.read()
        assertFalse(follow.protectsHomeRead)
        assertFalse(scroll.recoveringHome)
        recovery.sourceLaidOut(target)
        assertTrue(recovery.ready)
        assertFalse(follow.resolveReturn(0f))
        follow.onLayout(0f)
        assertFalse("Late delivery and near-bottom layout cannot revive the overwritten read intent", follow.isFollowing)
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
