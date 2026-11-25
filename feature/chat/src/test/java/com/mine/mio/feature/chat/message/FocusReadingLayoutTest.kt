package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.EditorTextField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Focus enters through the same EditorTextField/onFocusChanged/token boundary as A2UI. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h1120dp-mdpi")
class FocusReadingLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun shortInputBringIntoViewKeepsExplicitReading() {
        val fixture = mount(lines = 1)
        focusAndAssertRealMovement(fixture)
        assertReadingHeld(fixture)
    }

    @Test fun tallInputBringIntoViewKeepsExplicitReading() {
        val fixture = mount(lines = 12)
        focusAndAssertRealMovement(fixture)
        assertReadingHeld(fixture)
    }

    @Test fun focusedInputKeepsReadingThroughImeSizedViewportChange() {
        val fixture = mount(lines = 3)
        focusAndAssertRealMovement(fixture)
        val before = fixture.position()
        val previousMoves = fixture.inputMoves.size
        compose.runOnIdle { fixture.viewportHeight = 280 }
        compose.waitForIdle()
        assertEquals("The viewport must really shrink", 280, fixture.list.layoutInfo.viewportSize.height)
        assertNotEquals("The focused child must actually move the outer list after resize", before, fixture.position())
        assertTrue("Resize must exercise real no-touch BringIntoView input, ${fixture.inputMoves}",
            fixture.inputMoves.size > previousMoves)
        assertReadingHeld(fixture)

        compose.runOnIdle { fixture.viewportHeight = 500 }
        compose.waitForIdle()
        assertEquals(500, fixture.list.layoutInfo.viewportSize.height)
        assertReadingHeld(fixture)
    }

    private fun mount(lines: Int): Fixture {
        val fixture = Fixture()
        compose.setContent {
            val density = LocalDensity.current
            val list = rememberLazyListState(0, with(density) { 312.dp.roundToPx() })
            val follow = remember {
                FollowState(with(density) { FollowBandDp.toPx() }, with(density) { AttachBandDp.toPx() }).also {
                    it.startDetached()
                }
            }
            val touch = remember { ListTouchFlag() }
            val scroll = remember { MessageScrollController(list, follow, touch) }
            val reading = remember { ReadingState() }
            val anchor = remember {
                ListAnchor(onReadingStart = { token, detach ->
                    reading.add(token)
                    if (detach) { fixture.readingStarts++; scroll.read() }
                }, onReadingEnd = reading::remove, onIsReading = { reading.isReading })
            }
            val padding = bottomAnchorPadding(PaddingValues(bottom = 80.dp))
            val paddingPx = with(density) { padding.toPx() }
            SideEffect {
                scroll.bottomPadding = paddingPx
                fixture.list = list
                fixture.scroll = scroll
                fixture.reading = reading
                fixture.padding = paddingPx
            }
            MessageFollowEffect(scroll, probeSlot = 0)
            val probe = remember { focusMotionProbe(fixture) }
            MaterialTheme {
                LazyColumn(
                    state = list,
                    contentPadding = PaddingValues(bottom = padding),
                    modifier = Modifier.width(360.dp).height(fixture.viewportHeight.dp)
                        .nestedScroll(probe).nestedScroll(scroll.userInput),
                ) {
                    item("before") { Box(Modifier.fillMaxWidth().height(800.dp)) }
                    item("input") { ReadingInput(fixture, anchor, lines) }
                }
            }
        }
        compose.waitForIdle()
        assertFalse("The field must initially be unfocused", fixture.focused)
        assertEquals(0, fixture.readingStarts)
        assertFalse(fixture.reading.isReading)
        assertTrue("The real input row must be composed before requesting focus",
            fixture.list.layoutInfo.visibleItemsInfo.any { it.key == "input" })
        return fixture
    }

    @Composable
    private fun ReadingInput(fixture: Fixture, anchor: ListAnchor, lines: Int) {
        var focused by remember { mutableStateOf(false) }
        rememberReadingToken(active = focused, listAnchor = anchor)
        EditorTextField(
            label = "A2UI focus fixture",
            value = (1..lines).joinToString("\n") { "Input line $it" },
            onValueChange = {}, minLines = lines, maxLines = lines,
            modifier = Modifier.fillMaxWidth().focusRequester(fixture.focus)
                .onFocusChanged { focused = it.hasFocus; fixture.focused = it.hasFocus },
        )
    }

    private fun focusAndAssertRealMovement(fixture: Fixture) {
        val before = fixture.position()
        compose.runOnIdle { fixture.focus.requestFocus() }
        compose.waitForIdle()
        assertTrue("Focus must really enter the production EditorTextField", fixture.focused)
        assertEquals("Focus must create exactly one reading event", 1, fixture.readingStarts)
        assertNotEquals("The actual outer list must move; an idle fixture is not coverage", before, fixture.position())
        assertTrue("The real BringIntoView must report no-touch UserInput, ${fixture.inputMoves}",
            fixture.inputMoves.isNotEmpty())
    }

    private fun assertReadingHeld(fixture: Fixture) {
        assertTrue(fixture.focused)
        assertTrue(fixture.reading.isReading)
        assertFalse(fixture.scroll.touch.touching)
        assertFalse(fixture.scroll.selectionActive)
        assertFalse("Focus movement must not restore following: ${fixture.inputMoves}", fixture.scroll.follow.isFollowing)
        assertFalse("No intermediate no-touch movement may restore following: ${fixture.inputMoves}",
            fixture.inputMoves.any { it.following })
    }

    private fun focusMotionProbe(fixture: Fixture) = object : NestedScrollConnection {
        private var before = 0 to 0
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            before = fixture.position()
            return Offset.Zero
        }
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (source == NestedScrollSource.UserInput && before != fixture.position() &&
                !fixture.scroll.touch.touching
            ) {
                fixture.inputMoves += FocusMove(
                    fixture.position(), fixture.list.layoutInfo.lastItemOverhangPx(fixture.padding),
                    fixture.scroll.follow.isFollowing,
                )
            }
            return Offset.Zero
        }
    }

    private data class FocusMove(val position: Pair<Int, Int>, val overhang: Float?, val following: Boolean)

    private class Fixture {
        val focus = FocusRequester()
        var viewportHeight by mutableIntStateOf(500)
        var focused = false
        var readingStarts = 0
        var padding = 0f
        val inputMoves = mutableListOf<FocusMove>()
        lateinit var list: LazyListState
        lateinit var scroll: MessageScrollController
        lateinit var reading: ReadingState
        fun position() = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset
    }
}
