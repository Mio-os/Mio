package com.mine.mio.feature.chat.message

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MessageScrollInputLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun anInnerVerticalDragConsumesInputWithoutBecomingAnOuterReadIntent() {
        val fixture = mount(nested = true)
        val anchor = fixture.anchor()
        val innerBefore = fixture.inner.value
        assertTrue("The inner scroller must have room to consume a downward drag", innerBefore > 0)
        try {
            // Drive the real nested scroll hierarchy in the Robolectric fixture, not callbacks.
            compose.onNodeWithTag("inner").performTouchInput {
                down(Offset(centerX, height * 0.2f))
                moveTo(Offset(centerX, height * 0.7f), delayMillis = 500)
            }
            compose.waitForIdle()
            compose.runOnIdle {
                assertTrue("The inner component must actually consume the drag", fixture.inner.value < innerBefore)
                assertTrue("The drag must not exhaust the inner scroll range", fixture.inner.value > 0)
                assertEquals("Only the inner content may move", anchor, fixture.anchor())
                assertTrue("Check while the pointer is still down", fixture.touch.touching)
                assertFalse("Child consumption is not outer user scrolling", fixture.scroll.userScrolling)
                assertTrue(fixture.follow.isFollowing)
            }
        } finally {
            compose.onNodeWithTag("inner").performTouchInput { up() }
        }
        compose.waitForIdle()
        assertEquals(anchor, fixture.anchor())
        assertTrue(fixture.follow.isFollowing)
        assertAtTail(fixture)
    }

    @Test fun touchingDuringProgrammaticLockAndFiniteGrowthDoesNotCancelFollowing() =
        touchDuringProgrammaticGrowth(offscreen = false)

    @Test fun touchingDuringProgrammaticLockAndOffscreenTailDoesNotCancelFollowing() =
        touchDuringProgrammaticGrowth(offscreen = true)

    private fun touchDuringProgrammaticGrowth(offscreen: Boolean) {
        val fixture = mount()
        val anchor = fixture.anchor()
        val gate = CompletableDeferred<Unit>()
        fixture.scope.launch { fixture.list.scroll { gate.await() } }
        compose.waitUntil(3_000) { fixture.list.isScrollInProgress }
        try {
            compose.runOnIdle {
                fixture.touch.touching = true
                if (offscreen) fixture.middleHeight = 1_200 else fixture.tailHeight = 900
            }
            compose.waitForIdle()
            compose.runOnIdle {
                val layout = fixture.list.layoutInfo
                val distance = checkNotNull(layout.lastItemOverhangPx(0f))
                if (offscreen) {
                    assertTrue("The growing middle item must really be measured",
                        layout.visibleItemsInfo.first { it.index == 2 }.size > layout.viewportSize.height)
                    assertTrue(distance == Float.POSITIVE_INFINITY)
                } else {
                    assertTrue("The final item must really grow beyond the viewport",
                        layout.visibleItemsInfo.last().size > layout.viewportSize.height)
                    assertTrue(distance.isFinite() && distance > layout.viewportSize.height / 2f)
                }
                assertTrue(fixture.list.isScrollInProgress)
                assertFalse("A pointer plus a programmatic mutation is not a user drag", fixture.scroll.userScrolling)
                assertTrue(fixture.follow.isFollowing)
                assertEquals(anchor, fixture.anchor())
            }
            if (offscreen) {
                compose.runOnIdle { fixture.touch.touching = false }
                compose.waitForIdle()
                assertTrue("The programmatic mutation is still held", fixture.list.isScrollInProgress)
                assertEquals(anchor, fixture.anchor())
                assertTrue(fixture.follow.isFollowing)
                gate.complete(Unit)
            } else {
                gate.complete(Unit)
                compose.waitUntil(3_000) { !fixture.list.isScrollInProgress }
                assertTrue("The pointer still pauses execution", fixture.touch.touching)
                assertEquals(anchor, fixture.anchor())
                assertTrue(fixture.follow.isFollowing)
                compose.runOnIdle { fixture.touch.touching = false }
            }
            awaitTail(fixture)
            assertTrue(fixture.follow.isFollowing)
            assertFalse(fixture.scroll.userScrolling)
        } finally {
            gate.complete(Unit)
            compose.runOnIdle { fixture.touch.touching = false }
        }
    }

    @Test fun explicitReturnWinsWhileAnExistingReadingTokenKeepsItsContentOpen() {
        val fixture = mount()
        compose.runOnIdle { fixture.open = true }
        compose.waitForIdle()
        assertTrue(fixture.reading.isReading)
        assertFalse("The initial explicit reading action must detach", fixture.follow.isFollowing)
        val anchor = fixture.anchor()
        compose.runOnIdle { fixture.tailHeight += 500 }
        compose.waitForIdle()
        assertEquals(anchor, fixture.anchor())
        assertTrue(fixture.list.canScrollForward)

        compose.runOnIdle { fixture.scroll.requestBottom() }
        awaitTail(fixture)
        assertTrue(fixture.open)
        assertTrue("Returning to follow must not force-close the reading content", fixture.reading.isReading)
        assertTrue(fixture.follow.isFollowing)

        compose.runOnIdle { fixture.tailHeight += 400 }
        awaitTail(fixture)
        assertTrue("The existing token must not veto later automatic growth", fixture.follow.isFollowing)
        assertTrue(fixture.open && fixture.reading.isReading)
    }

    private fun mount(nested: Boolean = false): Fixture {
        val fixture = Fixture()
        compose.setContent {
            val density = LocalDensity.current
            val list = rememberLazyListState(3, TailScrollOffset)
            val follow = remember {
                FollowState(with(density) { FollowBandDp.toPx() }, with(density) { AttachBandDp.toPx() })
            }
            val touch = remember { ListTouchFlag() }
            val scroll = remember { MessageScrollController(list, follow, touch) }
            val scope = rememberCoroutineScope()
            val inner = rememberScrollState(initial = 1_000)
            val reading = remember { ReadingState() }
            val anchor = remember {
                ListAnchor(onReadingStart = { token, detach ->
                    reading.add(token)
                    if (detach) scroll.read()
                }, onReadingEnd = reading::remove, onIsReading = { reading.isReading })
            }
            SideEffect {
                fixture.list = list
                fixture.follow = follow
                fixture.touch = touch
                fixture.scroll = scroll
                fixture.scope = scope
                fixture.inner = inner
                fixture.reading = reading
            }
            MessageListScrollEffects(
                scroll = scroll, sid = "input", savedScroll = null, probeSlot = 0,
                bottomPaddingPx = 0f, sentMessageId = null, hasNewer = false,
                positions = remember { BodyReadPositions() }, messages = messages, rows = rows,
            )
            LazyColumn(
                Modifier.width(360.dp).height(500.dp).trackListTouch(touch).nestedScroll(scroll.userInput),
                state = list,
            ) {
                items(4, key = { messages[it].id }) { index ->
                    val height = when (index) {
                        2 -> fixture.middleHeight
                        3 -> fixture.tailHeight
                        else -> 160
                    }
                    if (index == 3) rememberReadingToken(fixture.open, anchor, detachFollow = true)
                    val modifier = Modifier.fillMaxWidth().height(height.dp)
                    if (nested && index == 3) {
                        Box(modifier.testTag("inner").verticalScroll(inner)) {
                            Box(Modifier.fillMaxWidth().height(6_000.dp))
                        }
                    } else Box(modifier)
                }
            }
        }
        compose.waitForIdle()
        assertAtTail(fixture)
        return fixture
    }

    private fun awaitTail(fixture: Fixture) {
        compose.waitForIdle()
        compose.waitUntil(3_000) {
            val distance = fixture.list.layoutInfo.lastItemOverhangPx(0f)
            !fixture.list.isScrollInProgress && distance != null && distance.isFinite() && distance <= 2f
        }
        assertAtTail(fixture)
    }

    private fun assertAtTail(fixture: Fixture) {
        assertEquals("m3", fixture.list.layoutInfo.visibleItemsInfo.last().key)
        assertEquals(3, fixture.list.layoutInfo.visibleItemsInfo.last().index)
        assertTrue(checkNotNull(fixture.list.layoutInfo.lastItemOverhangPx(0f)) <= 2f)
        assertFalse(fixture.list.canScrollForward)
    }

    private class Fixture {
        var middleHeight by mutableIntStateOf(160)
        var tailHeight by mutableIntStateOf(200)
        var open by mutableStateOf(false)
        lateinit var list: LazyListState
        lateinit var follow: FollowState
        lateinit var touch: ListTouchFlag
        lateinit var scroll: MessageScrollController
        lateinit var scope: CoroutineScope
        lateinit var inner: ScrollState
        lateinit var reading: ReadingState
        fun anchor() = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset
    }

    companion object {
        private val messages = List(4) { ChatMessage("m$it", ChatRole.Assistant, listOf(ChatMessagePart.Text("row $it"))) }
        private val rows = messages.indices.map { MessageReadRow(it) }
    }
}
