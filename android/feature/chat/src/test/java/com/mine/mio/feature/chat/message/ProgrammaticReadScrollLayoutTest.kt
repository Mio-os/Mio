package com.mine.mio.feature.chat.message

import com.mine.mio.feature.chat.viewstate.TailScrollOffset
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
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
class ProgrammaticReadScrollLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun bringIntoViewCannotCancelANewerPendingReturn() {
        val fixture = mount()
        val before = fixture.list.firstVisibleItemScrollOffset
        compose.runOnIdle {
            fixture.scroll.read()
            fixture.scroll.requestBottom()
            fixture.scope.launch { fixture.target.bringIntoView() }
        }
        compose.waitForIdle()
        assertEquals(0, fixture.list.firstVisibleItemIndex)
        assertTrue("The real outer list must move towards history", fixture.list.firstVisibleItemScrollOffset < before - 24)
        assertFalse("This is a programmatic read movement, without a touch", fixture.scroll.touch.touching)
        assertTrue("BringIntoView must not revoke the newer return request", fixture.scroll.requestedBottom)
        assertTrue("Programmatic read movement must not detach following", fixture.scroll.follow.isFollowing)
    }

    @Test fun ordinaryProgrammaticScrollCannotCancelANewerPendingReturn() {
        val fixture = mount()
        val before = fixture.list.firstVisibleItemScrollOffset
        compose.runOnIdle {
            fixture.scroll.read()
            fixture.scroll.requestBottom()
            fixture.scope.launch { fixture.list.scroll { scrollBy(-240f) } }
        }
        compose.waitForIdle()
        assertTrue(fixture.list.firstVisibleItemScrollOffset < before - 200)
        assertTrue(fixture.scroll.requestedBottom)
        assertTrue(fixture.scroll.follow.isFollowing)
    }

    @Test fun nestedBringIntoViewCannotMasqueradeAsUnusedChildUserDistance() = nestedReadMove(press = false)

    @Test fun nestedBringIntoViewWhileAPointerIsDownIsStillProgrammatic() = nestedReadMove(press = true)

    private fun nestedReadMove(press: Boolean) {
        val fixture = mount(nested = true)
        val before = fixture.list.firstVisibleItemScrollOffset
        val innerBefore = fixture.inner.value
        if (press) compose.onNodeWithTag("outer").performTouchInput { down(Offset(150f, 250f)) }
        try {
            compose.runOnIdle {
                fixture.scroll.read()
                fixture.scroll.requestBottom()
                fixture.scope.launch { fixture.target.bringIntoView() }
            }
            compose.waitForIdle()
            assertTrue("Nested relocation must actually move its child", fixture.inner.value < innerBefore - 24)
            assertTrue("The native list relocation must actually move towards history",
                fixture.list.firstVisibleItemScrollOffset < before - 24)
            assertEquals(press, fixture.scroll.touch.touching)
            assertTrue("Nested programmatic movement must preserve the return request", fixture.scroll.requestedBottom)
            assertTrue(fixture.scroll.follow.isFollowing)
            assertFalse("Nested BringIntoView must not leave an active user transaction", fixture.scroll.userScrolling)
        } finally {
            if (press) compose.onNodeWithTag("outer").performTouchInput { up() }
        }
    }

    private fun mount(nested: Boolean = false): Fixture {
        val fixture = Fixture()
        compose.setContent {
            val list = rememberLazyListState(0, if (nested) 850 else TailScrollOffset)
            val follow = remember { FollowState(24f, 12f) }
            val touch = remember { ListTouchFlag() }
            val scroll = remember { MessageScrollController(list, follow, touch) }
            val scope = rememberCoroutineScope()
            val inner = rememberScrollState(1_000)
            SideEffect {
                scroll.foreground = false
                scroll.bottomPadding = 112f
                fixture.list = list
                fixture.scroll = scroll
                fixture.scope = scope
                fixture.inner = inner
            }
            MessageFollowEffect(scroll, probeSlot = 0)
            LazyColumn(
                state = list, contentPadding = PaddingValues(bottom = 112.dp),
                overscrollEffect = null,
                modifier = Modifier.width(360.dp).height(500.dp).testTag("outer")
                    .trackListTouch(touch)
                    .nestedScroll(scroll.userScrollConnection),
            ) {
                item("long-row") {
                    Column(Modifier.fillMaxWidth()) {
                        if (nested) {
                            Box(Modifier.fillMaxWidth().height(600.dp))
                            Column(Modifier.fillMaxWidth().height(350.dp).verticalScroll(inner)) {
                                Box(Modifier.fillMaxWidth().height(60.dp).bringIntoViewRequester(fixture.target))
                                Box(Modifier.fillMaxWidth().height(2_000.dp))
                            }
                        } else Box(Modifier.fillMaxWidth().height(60.dp).bringIntoViewRequester(fixture.target))
                        Box(Modifier.fillMaxWidth().height(2_000.dp))
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue(fixture.list.firstVisibleItemScrollOffset > if (nested) 800 else 1_000)
        return fixture
    }

    private class Fixture {
        val target = BringIntoViewRequester()
        lateinit var list: LazyListState
        lateinit var scroll: MessageScrollController
        lateinit var scope: CoroutineScope
        lateinit var inner: ScrollState
    }
}
