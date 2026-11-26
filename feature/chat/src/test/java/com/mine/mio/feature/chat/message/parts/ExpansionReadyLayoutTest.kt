package com.mine.mio.feature.chat.message.parts

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.chat.message.FollowState
import com.mine.mio.feature.chat.message.ListAnchor
import com.mine.mio.feature.chat.message.ListTouchFlag
import com.mine.mio.feature.chat.message.LocalListAnchor
import com.mine.mio.feature.chat.message.MessageFollowEffect
import com.mine.mio.feature.chat.message.rememberMessageScrollInputModifier
import com.mine.mio.feature.chat.message.MessageScrollController
import com.mine.mio.feature.chat.message.lastItemOverhangPx
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Real tool detail rendering, with only the background formatting completion held. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h800dp-mdpi")
class ExpansionReadyLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun readyBeforeFirstMeasurePreservesTheClickedReadPosition() {
        val fixture = mount(LargeBody, ready = true)
        val before = fixture.position()
        open()
        awaitContent(fixture)
        assertCompletedLargeExpansion(fixture, before)
    }

    @Test fun placeholderWithinBandWaitsForTheSameBodyBeyondTheRevealAnimation() {
        val fixture = mount(LargeBody, ready = false)
        val before = fixture.position()
        val collapsed = fixture.height()
        open()
        assertTrue("The real formatting placeholder must have been laid out", fixture.height() > collapsed)
        assertTrue("The placeholder must really fit inside the follow band", fixture.overhang() <= 24f)
        assertTrue(fixture.scroll.follow.isFollowing)
        assertTrue("A settled reveal still waits for its initial content", fixture.scroll.expanding)
        assertTrue("Pending content must expose the explicit-return affordance", fixture.scroll.awaitingExpansion)
        assertFalse(fixture.scroll.canFollow)
        compose.runOnIdle { fixture.ready.complete(Unit) }
        awaitContent(fixture)
        assertCompletedLargeExpansion(fixture, before)
    }

    @Test fun readySmallExpansionRetainsFollowingAndDoesNotWaitForever() {
        val fixture = mount("small", ready = false)
        open()
        compose.runOnIdle { fixture.ready.complete(Unit) }
        awaitContent(fixture)
        assertTrue(fixture.scroll.follow.isFollowing)
        assertFalse(fixture.scroll.expanding)
        assertTrue(fixture.scroll.canFollow)
        assertTrue(fixture.overhang() <= 24f)
    }

    @Test fun explicitReturnInvalidatesThePendingInitialDelivery() {
        val fixture = mount(LargeBody, ready = false)
        open()
        assertTrue(fixture.scroll.expanding)
        assertTrue(fixture.scroll.awaitingExpansion)
        compose.runOnIdle {
            fixture.scroll.requestBottom()
            fixture.ready.complete(Unit)
        }
        awaitContent(fixture)
        assertTrue("The old reveal must not undo the newer return", fixture.scroll.follow.isFollowing)
        assertFalse(fixture.scroll.expanding)
        assertFalse(fixture.scroll.awaitingExpansion)
        assertTrue("The new full body must actually be laid out", fixture.height() > 500)
        assertTrue("Return must reach the actual tail", fixture.overhang() <= 1f)
    }

    @Test fun aNewReadingActionCancelsPendingContentWithoutWaitingForItsCompletion() {
        val fixture = mount(LargeBody, ready = false)
        open()
        assertTrue(fixture.scroll.awaitingExpansion)
        val before = fixture.position()
        compose.runOnIdle { fixture.scroll.read() }
        compose.waitForIdle()
        assertFalse(fixture.scroll.follow.isFollowing)
        assertFalse(fixture.scroll.expanding)
        assertFalse(fixture.scroll.awaitingExpansion)
        compose.runOnIdle { fixture.ready.complete(Unit) }
        awaitContent(fixture)
        assertCompletedLargeExpansion(fixture, before)
    }

    @Test fun aLaterAutomaticBodyUpdateDoesNotReopenTheClickTransaction() {
        val fixture = mount("small", ready = true)
        open()
        awaitContent(fixture)
        assertTrue(fixture.scroll.follow.isFollowing)
        assertFalse(fixture.scroll.expanding)
        compose.runOnIdle { fixture.body = LargeBody }
        awaitContent(fixture)
        assertTrue("A model update is not another manual expansion", fixture.scroll.follow.isFollowing)
        assertFalse(fixture.scroll.expanding)
        assertTrue(fixture.height() > 500)
        assertTrue(fixture.overhang() <= 1f)
    }

    @Test fun closingWhileFormattingCancelsTheInitialDelivery() {
        val fixture = mount(LargeBody, ready = false)
        open()
        assertTrue(fixture.scroll.expanding)
        open()
        compose.runOnIdle { fixture.ready.complete(Unit) }
        compose.waitForIdle()
        assertFalse(fixture.scroll.expanding)
        assertTrue(fixture.scroll.follow.isFollowing)
        assertTrue(fixture.height() < 100)
    }

    private fun mount(body: String, ready: Boolean): Fixture {
        val fixture = Fixture(body).also { if (ready) it.ready.complete(Unit) }
        compose.setContent {
            val list = rememberLazyListState()
            val follow = remember { FollowState(24f, 12f) }
            val touch = remember { ListTouchFlag() }
            val scroll = remember { MessageScrollController(list, follow, touch) }
            val anchor = remember { ListAnchor(onExpansionStart = scroll::beginExpansion) }
            var expanded by remember { mutableStateOf(false) }
            SideEffect { scroll.bottomPadding = 32f; fixture.list = list; fixture.scroll = scroll }
            MessageFollowEffect(scroll, probeSlot = 0)
            MioTheme {
                CompositionLocalProvider(LocalListAnchor provides anchor) {
                    LazyColumn(
                        state = list, userScrollEnabled = false, overscrollEffect = null, contentPadding = PaddingValues(bottom = 32.dp),
                        modifier = Modifier.width(360.dp).height(500.dp).then(rememberMessageScrollInputModifier(scroll.input)),
                    ) {
                        item("intro") { Box(Modifier.fillMaxWidth().height(200.dp)) }
                        item("tool") {
                            ThinkingStepRow(icon = null, label = { Text("open detail") }, extra = null,
                                expanded = expanded, onExpandedChange = { expanded = it },
                                contentVisible = expanded, releaseWhenClosed = true,
                                content = {
                                    ToolJsonSection("response", fixture.body, load = { source ->
                                        fixture.ready.await()
                                        source
                                    })
                                })
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        return fixture
    }

    private fun open() {
        compose.onNodeWithText("open detail").performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitForIdle()
    }

    private fun awaitContent(fixture: Fixture) {
        val marker = compose.runOnIdle { fixture.body.lineSequence().first() }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(marker, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
    }

    private fun assertCompletedLargeExpansion(fixture: Fixture, before: Pair<Int, Int>) {
        assertTrue("The deferred full code block must really exist", fixture.height() > 500)
        assertTrue("Its true expanded tail must exceed the band", fixture.overhang() > 24f)
        assertFalse(fixture.scroll.follow.isFollowing)
        assertFalse(fixture.scroll.expanding)
        assertEquals("The click's reading position must not be pulled to the new tail", before, fixture.position())
    }

    private class Fixture(body: String) {
        val ready = CompletableDeferred<Unit>()
        var body by mutableStateOf(body)
        lateinit var list: LazyListState
        lateinit var scroll: MessageScrollController
        fun position() = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset
        fun height() = list.layoutInfo.visibleItemsInfo.single { it.key == "tool" }.size
        fun overhang() = list.layoutInfo.lastItemOverhangPx(32f) ?: error("No layout")
    }

    private companion object {
        val LargeBody = (1..70).joinToString("\n") { "same_source_line_$it" }
    }
}
