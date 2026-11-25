package com.mine.mio.feature.chat.message

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.message.MessageTimelineIntegrationFixture.Companion.ReplyId
import com.mine.mio.feature.chat.message.document.DisplayOptions
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.presentation.ChatPresentationProjector
import com.mine.mio.feature.chat.message.presentation.RowPayload
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w480dp-h900dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MessageTimelineThinkingStreamTest {
    @get:Rule val compose = createComposeRule()

    @Test fun aFreshLongThoughtAdvancesItsPlacedPrefixAndShowsTheTerminalTailWithoutAnotherToken() {
        val initial = "Fresh thought begins. "
        val end = "THOUGHT LIVE END"
        val source = initial + (1..700).joinToString(" ") { "Fresh reasoning word $it **literal**" } + " $end"
        val fixture = MessageTimelineIntegrationFixture(compose, withTools = false)
        val started = ChatMessagePart.Thinking(initial, createdAt = System.currentTimeMillis())
        fixture.messages = fixture.messages.takeLast(1).map { it.copy(parts = listOf(started, ChatMessagePart.Text("Answer pending."))) }
        fixture.generating = true
        fun visibleSource(): String? = (fixture.state.rows.firstOrNull {
            it.key.messageId == ReplyId && it.key.partKey == PartKey.Thinking(0) && it.key.blockSlotId == "think"
        }?.payload as? RowPayload.PartPayload)?.part.let { (it as? ChatMessagePart.Thinking)?.content }
        try {
            fixture.mount()
            val consumer = fixture.state.consumer
            fixture.await { visibleSource() == initial }
            compose.runOnIdle {
                fixture.messages = fixture.messages.map { it.copy(parts = listOf(started.copy(content = source), ChatMessagePart.Text("Answer pending."))) }
            }
            fixture.await { visibleSource()?.let { it.length > initial.length && it.length < source.length } == true }
            compose.runOnIdle {
                assertEquals(consumer, fixture.state.consumer)
                assertNull("No Home snapshot can stand in for actual progressive source placement", fixture.home.departure)
                fixture.generating = false
                fixture.messages = fixture.messages.map { it.copy(parts = listOf(started.copy(content = source, finishedAt = System.currentTimeMillis()),
                    ChatMessagePart.Text("Answer pending."))) }
            }
            fixture.await { visibleSource() == source }
            fixture.await { tailVisible(end) }
            fixture.settle(1200)
            compose.runOnIdle {
                assertEquals(consumer, fixture.state.consumer)
                assertEquals(source, visibleSource())
                assertTrue(fixture.state.follow.isFollowing)
                assertFalse(fixture.state.restoring)
                assertNotNull("Terminal source drains through the shared plain compiler", ChatPresentationProjector.Shared.getCached(source,
                    DisplayOptions(markdownEnabled = false, latexEnabled = false, htmlEnabled = false)))
            }
            assertTrue("The actual final thought baseline must remain inside its clipped readable viewport", tailVisible(end))
        } finally { fixture.close() }
    }
    private fun tailVisible(end: String): Boolean = compose.onAllNodesWithText(end, substring = true, useUnmergedTree = true)
        .fetchSemanticsNodes().any { node ->
            val results = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
            val layout = results.firstOrNull() ?: return@any false
            val text = layout.layoutInput.text.text
            if (!text.endsWith(end)) return@any false
            val line = layout.getLineForOffset(text.lastIndex)
            val baseline = node.layoutInfo.coordinates.localToRoot(Offset(0f, layout.getLineBaseline(line))).y
            val visible = node.boundsInRoot
            visible.width > 0f && visible.height > 0f && baseline in visible.top..visible.bottom
        }

}
