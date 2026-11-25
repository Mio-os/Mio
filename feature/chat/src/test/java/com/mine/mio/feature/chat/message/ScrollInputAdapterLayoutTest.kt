package com.mine.mio.feature.chat.message

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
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
class ScrollInputAdapterLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun realOuterDragIsUserInputAndAStationaryPressIsNot() {
        val fixture = mount()
        val before = fixture.offset()
        compose.onNodeWithTag("outer").performTouchInput { down(Offset(150f, 70f)) }
        compose.waitForIdle()
        assertEquals(before, fixture.offset())
        assertTrue(fixture.scroll.requestedBottom)
        assertFalse(fixture.scroll.userScrolling)
        compose.onNodeWithTag("outer").performTouchInput {
            moveTo(Offset(150f, 230f), delayMillis = 700)
        }
        compose.waitForIdle()
        assertTrue(fixture.offset() < before - 24)
        assertFalse(fixture.scroll.requestedBottom)
        assertFalse(fixture.scroll.follow.isFollowing)
        assertTrue(fixture.scroll.userScrolling)
        compose.onNodeWithTag("outer").performTouchInput { up() }
        compose.waitForIdle()
        assertFalse(fixture.scroll.userScrolling)
    }

    @Test fun outerWheelKeepsNativeDirectionAndChangesIntentOnlyWhenItMoves() {
        val fixture = mount()
        val before = fixture.offset()
        compose.onNodeWithTag("outer").performMouseInput { moveTo(center); scroll(-4f) }
        compose.waitForIdle()
        assertTrue("A real wheel event must move the list", fixture.offset() < before - 24)
        assertFalse(fixture.scroll.requestedBottom)
        assertFalse(fixture.scroll.follow.isFollowing)
        assertFalse(fixture.scroll.userScrolling)
    }

    @Test fun pageKeysAndAccessibilityScrollKeepTheirNativeListBehavior() {
        val fixture = mount()
        compose.runOnIdle { fixture.focus.requestFocus() }
        compose.waitForIdle()
        compose.runOnIdle { fixture.scroll.requestBottom() }
        val before = fixture.offset()
        compose.onNodeWithTag("outer").performKeyInput { pressKey(Key.PageUp) }
        compose.waitForIdle()
        assertTrue("PageUp must reach the list's user transaction", fixture.offset() < before - 24)
        assertFalse(fixture.scroll.requestedBottom)
        val afterKey = fixture.offset()
        compose.onNodeWithTag("outer").performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -120f) }
        compose.waitForIdle()
        assertTrue("Accessibility scrolling must remain exposed", fixture.offset() < afterKey - 24)
        assertFalse(fixture.scroll.userScrolling)
    }

    @Test fun innerWheelConsumptionDoesNotBecomeAnOuterIntentAndOverflowDoes() {
        val fixture = mount(nested = true)
        val before = fixture.offset()
        val innerBefore = fixture.inner.value
        compose.onNodeWithTag("inner").performMouseInput { moveTo(center); scroll(-1f) }
        compose.waitForIdle()
        assertTrue(fixture.inner.value < innerBefore)
        assertTrue(fixture.inner.value > 0)
        assertEquals("The inner scroller consumed the complete wheel event", before, fixture.offset())
        assertTrue(fixture.scroll.requestedBottom)
        compose.runOnIdle { fixture.inner.dispatchRawDelta(-fixture.inner.value.toFloat() + 12f) }
        compose.onNodeWithTag("inner").performMouseInput { scroll(-4f) }
        compose.waitForIdle()
        assertEquals(0, fixture.inner.value)
        assertTrue("Unused wheel distance must still reach the outer list", fixture.offset() < before - 24)
        assertFalse(fixture.scroll.requestedBottom)
    }

    @Test fun innerPageKeyConsumptionAndOverflowKeepOuterIntentAtTheRightBoundary() {
        val fixture = mount(nested = true)
        compose.runOnIdle { fixture.focus.requestFocus() }
        compose.waitForIdle()
        compose.runOnIdle { fixture.scroll.requestBottom() }
        val before = fixture.offset()
        val innerBefore = fixture.inner.value
        compose.onNodeWithTag("inner").performKeyInput { pressKey(Key.PageUp) }
        compose.waitForIdle()
        assertTrue(fixture.inner.value < innerBefore)
        assertTrue(fixture.inner.value > 0)
        assertEquals(before, fixture.offset())
        assertTrue(fixture.scroll.requestedBottom)
        compose.runOnIdle { fixture.inner.dispatchRawDelta(-fixture.inner.value.toFloat() + 12f) }
        compose.onNodeWithTag("inner").performKeyInput { pressKey(Key.PageUp) }
        compose.waitForIdle()
        assertEquals(0, fixture.inner.value)
        assertTrue(fixture.offset() < before - 24)
        assertFalse(fixture.scroll.requestedBottom)
    }

    @Test fun cancellingAnOldFlingDoesNotReleaseANewerDrag() {
        val fixture = mount()
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag("outer").performTouchInput {
                down(Offset(150f, 60f))
                for (step in 1..4) moveTo(Offset(150f, 60f + step * 70f), delayMillis = 20)
                up()
            }
            compose.waitForIdle()
            val afterDrag = fixture.offset()
            repeat(4) { frame() }
            assertTrue("The real fling must continue after pointer release", fixture.offset() < afterDrag)
            assertTrue(fixture.scroll.userScrolling)
            compose.onNodeWithTag("outer").performTouchInput {
                down(Offset(150f, 320f))
                moveTo(Offset(150f, 160f), delayMillis = 500)
            }
            repeat(8) { frame() }
            assertTrue(fixture.scroll.touch.touching)
            assertTrue("The old Job's cancellation must not release the new drag", fixture.scroll.userScrolling)
            compose.onNodeWithTag("outer").performTouchInput { up() }
            compose.mainClock.advanceTimeBy(5_000)
            compose.waitForIdle()
            assertFalse(fixture.scroll.userScrolling)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun mount(nested: Boolean = false): Fixture {
        val fixture = Fixture()
        compose.setContent {
            val list = rememberLazyListState(0, if (nested) 400 else 8_000)
            val follow = remember { FollowState(24f, 12f) }
            val scroll = remember { MessageScrollController(list, follow, ListTouchFlag()) }
            val inner = rememberScrollState(1_000)
            SideEffect {
                scroll.rowsPending = true
                fixture.list = list
                fixture.scroll = scroll
                fixture.inner = inner
            }
            MessageFollowEffect(scroll, probeSlot = 0)
            val inputModifier = rememberMessageScrollInputModifier(scroll.input)
            LazyColumn(
                state = list, userScrollEnabled = false, overscrollEffect = null,
                modifier = Modifier.width(360.dp).height(500.dp).testTag("outer").then(inputModifier),
            ) {
                item("long-row") {
                    Column(Modifier.fillMaxWidth()) {
                        if (nested) {
                            Box(Modifier.fillMaxWidth().height(600.dp))
                            Box(Modifier.fillMaxWidth().height(350.dp).testTag("inner").messageVerticalScroll(inner, scroll.input)) {
                                Box(Modifier.fillMaxWidth().height(2_000.dp).focusRequester(fixture.focus).focusable())
                            }
                            Box(Modifier.fillMaxWidth().height(2_000.dp))
                        } else {
                            Box(Modifier.fillMaxWidth().height(24_000.dp).focusRequester(fixture.focus).focusable())
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { fixture.scroll.requestBottom() }
        return fixture
    }

    private fun frame() { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle() }

    private class Fixture {
        val focus = FocusRequester()
        lateinit var list: LazyListState
        lateinit var scroll: MessageScrollController
        lateinit var inner: ScrollState
        fun offset() = list.firstVisibleItemScrollOffset
    }
}
