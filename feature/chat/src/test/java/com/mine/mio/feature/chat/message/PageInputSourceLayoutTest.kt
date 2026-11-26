package com.mine.mio.feature.chat.message

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h1120dp-mdpi")
class PageInputSourceLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun programmaticBringIntoViewDoesNotWarmOrLoadHistory() {
        val fixture = mount(initialOffset = 400)
        val before = fixture.list.firstVisibleItemScrollOffset
        compose.runOnIdle { fixture.scope.launch { fixture.target.bringIntoView() } }
        compose.waitForIdle()
        assertTrue("Programmatic relocation must really move the list",
            fixture.list.firstVisibleItemScrollOffset < before - 24)
        assertEquals(0, fixture.warm)
        assertEquals(0, fixture.loaded)
    }

    @Test fun anUnconsumedWheelAtTheListBoundaryCanLoadHistoryWithoutMovement() {
        val fixture = mount()
        compose.onNodeWithTag("outer").performMouseInput { moveTo(center); scroll(-1f) }
        compose.waitForIdle()
        assertEquals(0, fixture.list.firstVisibleItemScrollOffset)
        assertEquals(1, fixture.warm)
        assertEquals(1, fixture.loaded)
    }

    @Test fun aChildAtItsBoundaryKeepsWheelAndPageKeyHistoryRequests() {
        val fixture = mount(nested = true)
        compose.onNodeWithTag("inner").performMouseInput { moveTo(center); scroll(-1f) }
        compose.waitForIdle()
        assertEquals(0, fixture.inner.value)
        assertEquals(0, fixture.list.firstVisibleItemScrollOffset)
        assertEquals(1, fixture.loaded)
        compose.runOnIdle { fixture.focus.requestFocus() }
        compose.waitForIdle()
        val prior = fixture.loaded
        compose.onNodeWithTag("inner").performKeyInput { pressKey(Key.PageUp) }
        compose.waitForIdle()
        assertEquals(0, fixture.inner.value)
        assertEquals(0, fixture.list.firstVisibleItemScrollOffset)
        assertEquals("A later PageUp is a new user request, even at a zero-consumption edge", prior + 1, fixture.loaded)
    }

    @Test fun fullyConsumedChildWheelDoesNotCreateAPageRequest() {
        val fixture = mount(nested = true)
        compose.onNodeWithTag("inner").performMouseInput { moveTo(center); scroll(1f) }
        compose.waitForIdle()
        assertTrue(fixture.inner.value > 0)
        assertEquals(0, fixture.list.firstVisibleItemScrollOffset)
        assertEquals(0, fixture.warm)
        assertEquals(0, fixture.loaded)
    }

    @Test fun nestedBringIntoViewMovesReadersWithoutRequestingHistory() {
        val fixture = mount(initialOffset = 180, nested = true, nestedTarget = true)
        val before = fixture.list.firstVisibleItemScrollOffset
        val innerBefore = fixture.inner.value
        compose.runOnIdle { fixture.scope.launch { fixture.target.bringIntoView() } }
        compose.waitForIdle()
        assertTrue(fixture.inner.value < innerBefore - 24)
        assertTrue(fixture.list.firstVisibleItemScrollOffset < before - 24)
        assertEquals(0, fixture.warm)
        assertEquals(0, fixture.loaded)
    }

    @Test fun nestedRelocationAtAnUnscrollableEdgeDoesNotInventAUserPageRequest() {
        val fixture = mount(nested = true, nestedTarget = true, clippedTarget = true)
        compose.runOnIdle { fixture.scope.launch { fixture.target.bringIntoView() } }
        compose.waitForIdle()
        assertTrue("The real nested relocation must reach the page edge", fixture.edgeAttempts > 0)
        assertEquals(0, fixture.inner.value)
        assertEquals(0, fixture.list.firstVisibleItemScrollOffset)
        assertEquals(0, fixture.warm)
        assertEquals(0, fixture.loaded)
    }

    @Test fun anUnknownNativeChildRelocationCanMoveTheListWithoutRevokingReturn() {
        val fixture = mount(initialOffset = 30, nested = true, nestedTarget = true, clippedTarget = true)
        compose.runOnIdle { fixture.scroll.requestBottom() }
        compose.runOnIdle { fixture.scope.launch { fixture.target.bringIntoView() } }
        compose.waitForIdle()
        assertEquals("The real native child must move the outer list all the way to its edge", 0,
            fixture.list.firstVisibleItemScrollOffset)
        assertTrue(fixture.edgeAttempts > 0)
        assertTrue(fixture.scroll.requestedBottom)
        assertTrue(fixture.scroll.follow.isFollowing)
        assertEquals(0, fixture.warm)
        assertEquals(0, fixture.loaded)
    }

    private fun mount(initialOffset: Int = 0, nested: Boolean = false,
        nestedTarget: Boolean = false, clippedTarget: Boolean = false): Fixture {
        val fixture = Fixture()
        compose.setContent {
            val list = rememberLazyListState(0, initialOffset)
            val touch = remember { ListTouchFlag() }
            val follow = remember { FollowState(24f, 12f).also { it.startDetached() } }
            val scroll = remember { MessageScrollController(list, follow, touch) }
            val scope = rememberCoroutineScope()
            val inner = rememberScrollState(if (nestedTarget && !clippedTarget) 500 else 0)
            val positions = remember { BodyReadPositions() }
            val paging = rememberPageScroll(
                list, listOf(MessageReadRow(0)), hasOlder = true, hasNewer = false,
                onLoadPage = { assertTrue(it); fixture.loaded++ },
                onWarmPages = { assertTrue(it); fixture.warm++ },
                touch = touch, input = scroll.input, body = remember { BodyPagingEdges(positions) },
                motion = remember { PageRowMotion() }, pagePending = false,
            )
            SideEffect { fixture.list = list; fixture.scope = scope; fixture.inner = inner; fixture.scroll = scroll }
            val inputModifier = rememberMessageScrollInputModifier(scroll.input)
            val probe = remember { object : NestedScrollConnection {
                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    if (available.y > 0f) fixture.edgeAttempts++
                    return Offset.Zero
                }
            } }
            LazyColumn(
                state = list, userScrollEnabled = false, overscrollEffect = null,
                modifier = Modifier.width(360.dp).height(500.dp).testTag("outer")
                    .nestedScroll(probe).nestedScroll(paging).then(inputModifier),
            ) {
                item("row") {
                    Column(Modifier.fillMaxWidth()) {
                        Box(Modifier.fillMaxWidth().height(40.dp)
                            .then(if (nestedTarget) Modifier else Modifier.bringIntoViewRequester(fixture.target)))
                        if (nested) {
                            Column(Modifier.fillMaxWidth().height(200.dp).testTag("inner")
                                .then(if (nestedTarget) Modifier.verticalScroll(inner)
                                    else Modifier.messageVerticalScroll(inner, scroll.input))) {
                                if (nestedTarget) Box(Modifier.fillMaxWidth().height(40.dp)
                                    .offset(y = if (clippedTarget) (-80).dp else 0.dp)
                                    .bringIntoViewRequester(fixture.target))
                                Box(Modifier.fillMaxWidth().height(1_000.dp).focusRequester(fixture.focus).focusable())
                            }
                        }
                        Box(Modifier.fillMaxWidth().height(1_500.dp))
                    }
                }
            }
        }
        compose.waitForIdle()
        return fixture
    }

    private class Fixture {
        val target = BringIntoViewRequester()
        val focus = FocusRequester()
        lateinit var list: LazyListState
        lateinit var scope: CoroutineScope
        lateinit var inner: ScrollState
        lateinit var scroll: MessageScrollController
        var warm = 0
        var loaded = 0
        var edgeAttempts = 0
    }
}
