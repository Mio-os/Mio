package com.mine.mio.feature.chat.message

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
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
@Config(sdk = [34], qualifiers = "w393dp-h1120dp-mdpi")
class NestedScrollInputLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun anotherChildsRelocationCannotBorrowAHeldUserTransaction() {
        val fixture = mount()
        compose.onNodeWithTag("reader").performTouchInput {
            down(Offset(80f, 40f))
            moveTo(Offset(80f, 100f), delayMillis = 500)
        }
        compose.waitForIdle()
        try {
            assertTrue(fixture.reader.value in 1..499)
            assertEquals(30, fixture.list.firstVisibleItemScrollOffset)
            assertTrue(fixture.scroll.requestedBottom)
            compose.runOnIdle { fixture.scope.launch { fixture.target.bringIntoView() } }
            compose.waitForIdle()
            assertEquals("The other child's program request must really consume outer distance", 0,
                fixture.list.firstVisibleItemScrollOffset)
            assertTrue(fixture.scroll.requestedBottom)
            assertTrue(fixture.scroll.follow.isFollowing)
            assertFalse(fixture.scroll.userScrolling)
        } finally {
            compose.onNodeWithTag("reader").performTouchInput { up() }
        }
    }

    @Test fun realChildDragAndItsFlingOwnOnlyTheOuterDistanceTheyConsume() {
        val fixture = mount(initialOuter = 400, before = 600, readerStart = 0)
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag("reader").performTouchInput {
                down(Offset(80f, 30f))
                for (step in 1..4) moveTo(Offset(80f, 30f + step * 30f), delayMillis = 20)
                up()
            }
            compose.waitForIdle()
            val afterDrag = fixture.list.firstVisibleItemScrollOffset
            assertTrue(afterDrag < 400 - 24)
            assertEquals(0, fixture.reader.value)
            assertFalse(fixture.scroll.requestedBottom)
            repeat(2) { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle() }
            assertTrue("The real nested fling must continue moving the parent",
                fixture.list.firstVisibleItemScrollOffset < afterDrag)
            assertTrue(fixture.scroll.userScrolling)
            compose.mainClock.advanceTimeBy(5_000)
            compose.waitForIdle()
            assertFalse(fixture.scroll.userScrolling)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun closingAnUnusedUserTransactionDoesNotClaimUnrelatedProgramMovement() {
        val fixture = mount()
        val release = CompletableDeferred<Unit>()
        compose.runOnIdle {
            fixture.scope.launch {
                fixture.scroll.input.state.scroll(MutatePriority.UserInput) { release.await() }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertTrue(fixture.list.isScrollInProgress)
            assertEquals(-30f, fixture.list.dispatchRawDelta(-30f), 0f)
            release.complete(Unit)
        }
        compose.waitForIdle()
        assertEquals(0, fixture.list.firstVisibleItemScrollOffset)
        assertTrue(fixture.scroll.requestedBottom)
        assertFalse(fixture.scroll.userScrolling)
    }

    @Test fun aProgrammaticChildOvershootReachingTheTailCannotReleaseHeldRead() {
        val fixture = mount(initialOuter = 930, before = 1_200, after = 40, bottomTarget = true)
        compose.runOnIdle {
            fixture.scroll.read()
            fixture.scope.launch { fixture.target.bringIntoView() }
        }
        compose.waitForIdle()
        assertEquals("The nested program request must actually reach the list tail", 940,
            fixture.list.firstVisibleItemScrollOffset)
        assertFalse(fixture.list.canScrollForward)
        assertFalse(fixture.scroll.follow.isFollowing)
        assertFalse(fixture.scroll.requestedBottom)
    }

    private fun mount(initialOuter: Int = 30, before: Int = 40, after: Int = 1_500,
        readerStart: Int = 500, bottomTarget: Boolean = false): Fixture {
        val fixture = Fixture()
        compose.setContent {
            val list = rememberLazyListState(0, initialOuter)
            val scroll = remember { MessageScrollController(list, FollowState(24f, 12f), ListTouchFlag()) }
            val scope = rememberCoroutineScope()
            val reader = rememberScrollState(readerStart)
            val other = rememberScrollState(if (bottomTarget) 840 else 0)
            SideEffect {
                fixture.list = list; fixture.scroll = scroll; fixture.scope = scope; fixture.reader = reader
                scroll.rowsPending = true
            }
            val input = rememberMessageScrollInputModifier(scroll.input)
            LazyColumn(
                state = list, userScrollEnabled = false, overscrollEffect = null,
                modifier = Modifier.width(360.dp).height(500.dp).then(input),
            ) {
                item("readers") {
                    Column(Modifier.fillMaxWidth()) {
                        Box(Modifier.fillMaxWidth().height(before.dp))
                        Row(Modifier.fillMaxWidth().height(200.dp)) {
                            Box(Modifier.width(180.dp).height(200.dp).testTag("reader")
                                .messageVerticalScroll(reader, scroll.input)) {
                                Box(Modifier.width(180.dp).height(1_000.dp))
                            }
                            Column(Modifier.width(180.dp).height(200.dp)
                                .messageVerticalScroll(other, scroll.input)) {
                                if (bottomTarget) Box(Modifier.width(180.dp).height(1_000.dp))
                                Box(Modifier.width(180.dp).height(40.dp)
                                    .offset(y = if (bottomTarget) 80.dp else (-80).dp)
                                    .bringIntoViewRequester(fixture.target))
                                if (!bottomTarget) Box(Modifier.width(180.dp).height(1_000.dp))
                            }
                        }
                        Box(Modifier.fillMaxWidth().height(after.dp))
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { fixture.scroll.requestBottom() }
        return fixture
    }

    private class Fixture {
        val target = BringIntoViewRequester()
        lateinit var list: LazyListState
        lateinit var scroll: MessageScrollController
        lateinit var scope: CoroutineScope
        lateinit var reader: ScrollState
    }
}
