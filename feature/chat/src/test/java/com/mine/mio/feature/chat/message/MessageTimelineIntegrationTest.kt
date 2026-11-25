package com.mine.mio.feature.chat.message

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import com.mine.mio.feature.chat.message.MessageTimelineIntegrationFixture.Companion.ReplyId
import com.mine.mio.feature.chat.message.MessageTimelineIntegrationFixture.Companion.ToolPrefix
import com.mine.mio.feature.chat.message.MessageTimelineIntegrationFixture.Companion.body
import com.mine.mio.feature.chat.message.MessageTimelineIntegrationFixture.Companion.history
import com.mine.mio.feature.chat.message.MessageTimelineIntegrationFixture.Companion.toolKey
import com.mine.mio.feature.chat.message.document.CompletionMode
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.presentation.RowContentType
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** Public MessageList forwards to this exact page. Tests use state and layout, never user input. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w480dp-h900dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MessageTimelineIntegrationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun expandedThirtyOneToolsFollowRealBodyThroughTerminalSilenceAndWidthReflow() {
        val fixture = MessageTimelineIntegrationFixture(compose)
        try {
            fixture.mount()
            assertExpandedAndVirtual(fixture)
            compose.runOnIdle { fixture.state.scroll.requestBottom() }
            fixture.await { fixture.state.follow.isFollowing && atTail(fixture) }
            val first = body(50, "FIRST END")
            compose.runOnIdle { fixture.setBody(first) }
            fixture.await { fixture.document()?.s1Source == first }
            val terminal = body(90, "TERMINAL END")
            compose.runOnIdle { fixture.setBody(terminal); fixture.generating = false }
            fixture.await { fixture.document()?.let { it.s1Source == terminal && it.stamp.completionMode == CompletionMode.TERMINAL } == true && atTail(fixture) }
            for (silence in listOf(599L, 1L, 1L, 1201L)) {
                fixture.settle(silence)
                compose.runOnIdle { assertTrue(fixture.state.follow.isFollowing); assertTrue(atTail(fixture)) }
            }
            compose.runOnIdle { fixture.width = 320.dp }
            fixture.await { !fixture.state.list.isScrollInProgress && atTail(fixture) }
            fixture.settle(1200)
            compose.runOnIdle {
                assertTrue(fixture.state.follow.isFollowing)
                assertTrue(atTail(fixture))
                assertEquals(31, fixture.state.rows.count { it.contentType == RowContentType.TOOL_ITEM })
                repeat(31) { assertTrue(fixture.processes.step(toolKey(it).toString()).value) }
            }
        } finally { fixture.close() }
    }

    @Test fun expandedThirtyOneToolsDetachedReadDoesNotFollowLaterBodyOrTerminal() {
        val fixture = MessageTimelineIntegrationFixture(compose)
        try {
            fixture.mount()
            assertExpandedAndVirtual(fixture)
            val index = compose.runOnIdle { fixture.state.rows.indexOfFirst { it.key == toolKey(15) } }
            assertTrue(index >= 0)
            fixture.goto(index, 17)
            fixture.await { fixture.state.rowReady(fixture.state.rows[index]) }
            val saved = fixture.read()
            val anchor = checkNotNull(saved.readAnchor)
            val y = checkNotNull(fixture.sourceY(anchor))
            compose.runOnIdle { assertFalse(fixture.state.follow.isFollowing); assertEquals(true, anchor.expanded) }
            val target = body(90, "DETACHED END")
            compose.runOnIdle { fixture.setBody(target); fixture.generating = false }
            fixture.await { fixture.document()?.s1Source == target && !fixture.state.restoring }
            fixture.settle(1500)
            compose.runOnIdle {
                assertFalse(fixture.state.follow.isFollowing)
                assertTrue(fixture.processes.step(toolKey(15).toString()).value)
            }
            assertEquals(y.toDouble(), checkNotNull(fixture.sourceY(anchor)).toDouble(), 1.0)
            assertEquals(anchor.partKey, fixture.read().readAnchor?.partKey)
        } finally { fixture.close() }
    }

    @Test fun homeUsesCapturedSourceCheckpointWhileFutureAppendPreservesTheSameReadCharacter() {
        val fixture = MessageTimelineIntegrationFixture(compose)
        try {
            fixture.mount()
            val before = body(70, "BEFORE HOME")
            compose.runOnIdle { fixture.setBody(before) }
            fixture.await { fixture.document()?.s1Source == before }
            val index = compose.runOnIdle { fixture.state.rows.indexOfFirst { it.key.messageId == ReplyId && it.contentType == RowContentType.PARAGRAPH } }
            fixture.goto(index, 80)
            val saved = fixture.read()
            val anchor = checkNotNull(saved.readAnchor)
            assertTrue("fixture must capture a real source character", anchor.textPosition)
            val y = checkNotNull(fixture.sourceY(anchor))
            fixture.depart()
            val target = before + body(40, "CAPTURED HOME TARGET")
            compose.runOnIdle { fixture.setBody(target) }
            val future = target + body(30, "AFTER CHECKPOINT")
            fixture.returnWithFixedTarget(future)
            fixture.await { !fixture.state.restoring && fixture.sourceY(anchor) != null }
            fixture.settle(1500)
            val id = DocumentId(MessageTimelineIntegrationFixture.Session, ReplyId, PartKey.Body(0))
            compose.runOnIdle {
                assertTrue(fixture.homeRequests.isNotEmpty())
                assertTrue(fixture.homeRequests.all { it.checkpointSources?.get(id) == target })
                assertFalse(fixture.state.follow.isFollowing)
                assertEquals(future, (fixture.messages.last().parts.last() as com.mine.mio.core.model.ChatMessagePart.Text).content)
            }
            assertEquals(y.toDouble(), checkNotNull(fixture.sourceY(anchor)).toDouble(), 1.0)
        } finally { fixture.close() }
    }

    @Test fun prependAndFontWidthChangesPreserveTheActualHistoricalSourceCharacter() {
        val fixture = MessageTimelineIntegrationFixture(compose, withTools = false)
        try {
            fixture.mount()
            fixture.await { fixture.document("history-12") != null }
            val index = compose.runOnIdle { fixture.state.rows.indexOfFirst { it.key.messageId == "history-12" && it.contentType == RowContentType.PARAGRAPH } }
            fixture.goto(index, 80)
            val anchor = checkNotNull(fixture.read().readAnchor)
            assertTrue(anchor.textPosition)
            assertTrue(anchor.s1Span.start > 0)
            val y = checkNotNull(fixture.sourceY(anchor))
            compose.runOnIdle { fixture.messages = history(-5..-1) + fixture.messages }
            fixture.await { fixture.document("history--5") != null && !fixture.state.restoring }
            assertEquals(y.toDouble(), checkNotNull(fixture.sourceY(anchor)).toDouble(), 1.0)
            compose.runOnIdle { fixture.width = 320.dp; fixture.fontScale = 1.15f }
            fixture.await { !fixture.state.restoring && fixture.sourceY(anchor) != null }
            fixture.settle(1200)
            assertEquals(y.toDouble(), checkNotNull(fixture.sourceY(anchor)).toDouble(), 1.0)
            compose.runOnIdle { assertFalse(fixture.state.follow.isFollowing) }
        } finally { fixture.close() }
    }

    private fun assertExpandedAndVirtual(fixture: MessageTimelineIntegrationFixture) {
        fixture.await { fixture.state.rows.count { it.contentType == RowContentType.TOOL_ITEM } == 31 }
        compose.runOnIdle {
            assertTrue(fixture.processes.expanded.isNotEmpty())
            repeat(31) { assertTrue(fixture.processes.step(toolKey(it).toString()).value) }
        }
        val activeToolNodes = compose.onAllNodesWithText(ToolPrefix, substring = true, useUnmergedTree = true).fetchSemanticsNodes().size
        assertTrue("fixture must actually compose some tool rows", activeToolNodes > 0)
        assertTrue("31 separate models must not become one fully composed process item: $activeToolNodes", activeToolNodes < 31)
    }

    private fun atTail(fixture: MessageTimelineIntegrationFixture): Boolean =
        fixture.state.list.layoutInfo.lastItemOverhangPx(fixture.state.scroll.bottomPadding)?.let { it.isFinite() && abs(it) <= 1f } == true
}
