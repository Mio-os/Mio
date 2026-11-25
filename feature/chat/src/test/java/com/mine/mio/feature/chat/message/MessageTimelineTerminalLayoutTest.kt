package com.mine.mio.feature.chat.message

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.mine.mio.feature.chat.message.MessageTimelineIntegrationFixture.Companion.body
import com.mine.mio.feature.chat.message.document.CompletionMode
import com.mine.mio.feature.chat.message.presentation.RowPayload
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** A real layout growth, with no extra token or explicit scroll request, at each former
 * grace boundary. The full 31-tool stream remains covered by MessageTimelineIntegrationTest. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w480dp-h900dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MessageTimelineTerminalLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun terminalLayoutGrowthAt599MillisKeepsFollowing() = terminalLayoutGrowth(599)
    @Test fun terminalLayoutGrowthAt600MillisKeepsFollowing() = terminalLayoutGrowth(600)
    @Test fun terminalLayoutGrowthAt601MillisKeepsFollowing() = terminalLayoutGrowth(601)

    private fun terminalLayoutGrowth(delayMillis: Long) {
        val fixture = MessageTimelineIntegrationFixture(compose, withTools = false)
        val source = body(24, "TERMINAL GROWTH END")
        // Reduce unrelated history work; all source/reveal/compiler/list/controller paths are real.
        fixture.messages = fixture.messages.takeLast(1)
        fixture.generating = true
        fixture.setBody(source)
        try {
            fixture.mount()
            fixture.await { fixture.document()?.let {
                it.s1Source == source && it.stamp.completionMode == CompletionMode.STREAMING_REPAIR
            } == true && atTail(fixture) }
            compose.runOnIdle { fixture.generating = false }
            fixture.await { fixture.document()?.let {
                it.s1Source == source && it.stamp.completionMode == CompletionMode.TERMINAL
            } == true && atTail(fixture) }
            val terminalDocument = checkNotNull(fixture.document())
            val row = compose.runOnIdle { fixture.state.rows.last { it.payload is RowPayload.DocumentBlockPayload } }
            val before = compose.runOnIdle {
                assertTrue(fixture.state.follow.isFollowing)
                val item = fixture.state.list.layoutInfo.visibleItemsInfo.single { it.key == row.key.toString() }
                assertTrue("The observed terminal body must have positive actual height", item.size > 0)
                assertEquals(item.size, fixture.state.positions.rowHeight(row.key))
                item.size
            }
            val terminalAt = compose.mainClock.currentTime
            // Do not round 599/600/601 to the next display frame: mutate constraints at the
            // exact test-clock boundary, then let the real following layout consume frames.
            compose.mainClock.advanceTimeBy(delayMillis, ignoreFrameDuration = true)
            compose.waitForIdle()
            assertEquals(delayMillis, compose.mainClock.currentTime - terminalAt)
            compose.runOnIdle {
                assertEquals(delayMillis, compose.mainClock.currentTime - terminalAt)
                fixture.width = 260.dp
            }
            fixture.await {
                val actual = fixture.state.list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == row.key.toString() }
                actual != null && actual.size > before && atTail(fixture)
            }
            fixture.settle(1200)
            compose.runOnIdle {
                val actual = fixture.state.list.layoutInfo.visibleItemsInfo.single { it.key == row.key.toString() }
                assertTrue("A real body row must grow after the terminal boundary: before=$before after=${actual.size}", actual.size > before)
                assertEquals(actual.size, fixture.state.positions.rowHeight(row.key))
                assertFalse(fixture.generating)
                assertEquals("No token, source edit or new semantic document caused the growth", terminalDocument.stamp, fixture.document()?.stamp)
                assertEquals(source, fixture.document()?.s1Source)
                assertTrue("Layout-only growth at ${delayMillis}ms must retain following", fixture.state.follow.isFollowing)
                assertTrue("The actual final edge must remain pinned", atTail(fixture))
            }
        } finally { fixture.close() }
    }

    private fun atTail(fixture: MessageTimelineIntegrationFixture): Boolean =
        fixture.state.list.layoutInfo.lastItemOverhangPx(fixture.state.scroll.bottomPadding)?.let {
            it.isFinite() && abs(it) <= 1f
        } == true
}
