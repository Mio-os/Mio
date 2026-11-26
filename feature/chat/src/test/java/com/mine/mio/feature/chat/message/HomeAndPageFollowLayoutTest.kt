package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Exercises real row publication and measured tail geometry, without injecting UI gestures. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HomeAndPageFollowLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun stagedNewerRowsWaitWithoutCancellingFollowing() {
        val fixture = mount()
        val anchor = fixture.anchor()
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread { fixture.messages = sampleMessages(85) }
            val published = mutableSetOf<Int>()
            repeat(24) {
                frame()
                val count = fixture.list.layoutInfo.totalItemsCount
                if (count in 6..84) {
                    published += count
                    assertTrue("Temporary row publication must preserve intent", fixture.follow.isFollowing)
                    assertEquals("An unfinished batch must retain the current read anchor", anchor, fixture.anchor())
                }
            }
            assertTrue("The test must actually publish multiple intermediate row batches: $published", published.size >= 2)
            assertFalse(fixture.window.pending)
            assertTrue(fixture.follow.isFollowing)
            assertAtTrueTail(fixture, "m84")
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun realHistoryWindowRemainsDetachedAfterRowPublication() {
        val fixture = mount(newerCount = 4)
        assertFalse(fixture.follow.isFollowing)
        val anchor = fixture.anchor()
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread { fixture.messages = sampleMessages(85) }
            repeat(24) {
                frame()
                assertFalse("Unloaded newer history is an actual read window", fixture.follow.isFollowing)
                assertEquals(anchor, fixture.anchor())
            }
            assertEquals(85, fixture.list.layoutInfo.totalItemsCount)
            assertFalse(fixture.window.pending)
            assertTrue("The reader must still be away from the published tail", fixture.list.canScrollForward)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun sendWaitsForTheLastPublishedBatchBeforeReturningToTheTrueTail() {
        val fixture = mount(newerCount = 4)
        val anchor = fixture.anchor()
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread {
                // The send row arrives in the first batch; the real tail is still unpublished.
                fixture.sentMessageId = "m5"
                fixture.newerCount = 0
                fixture.messages = sampleMessages(85).mapIndexed { index, message ->
                    if (index == 5) message.copy(role = ChatRole.User) else message
                }
            }
            var unfinishedFrames = 0
            repeat(24) {
                frame()
                if (fixture.list.layoutInfo.totalItemsCount < 85) {
                    unfinishedFrames++
                    assertEquals("Send must not jump to a temporary published tail", anchor, fixture.anchor())
                }
            }
            assertTrue("The send must overlap unfinished row publication", unfinishedFrames > 0)
            assertFalse(fixture.window.pending)
            assertTrue(fixture.follow.isFollowing)
            assertAtTrueTail(fixture, "m84")
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun homeLargeCatchUpKeepsReadPositionUntilExplicitReturn() {
        val fixture = mount(homeReturn = true)
        assertTrue(fixture.follow.isFollowing)
        assertTrue(fixture.follow.protectsHomeRead)
        val anchor = fixture.anchor()
        compose.mainClock.autoAdvance = false
        try {
            lateinit var delivery: RecoveryTextDelivery
            compose.runOnUiThread {
                fixture.recovery = HomeTextRecovery(null, null)
                delivery = fixture.recovery!!.begin()
                fixture.scroll.restoreRead(true)
                fixture.tailHeight += 400
            }
            repeat(12) { frame() }
            assertEquals("Unfinished presentation must retain the reader", anchor, fixture.anchor())
            compose.runOnUiThread { delivery.release() }
            repeat(12) { frame() }
            assertFalse(fixture.follow.isFollowing)
            assertEquals(anchor, fixture.anchor())
            compose.runOnUiThread { fixture.tailHeight += 400 }
            repeat(50) { frame() }
            assertFalse("Late automatic growth must not release Home's read hold", fixture.follow.isFollowing)
            assertEquals(anchor, fixture.anchor())
            assertTrue(fixture.list.canScrollForward)
            compose.runOnUiThread { fixture.scroll.requestBottom() }
            repeat(12) { frame() }
            assertTrue(fixture.follow.isFollowing)
            assertAtTrueTail(fixture, "m4")
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun sourceEventEndsHomeProtectionAndLaterLargeGrowthStillFollows() {
        val fixture = mount(homeReturn = true)
        assertTrue(fixture.follow.protectsHomeRead)
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread {
                fixture.placement.liveSource()
                fixture.tailHeight += 4
            }
            repeat(50) { frame() }
            assertFalse("Verified new live source ends the return-only guard", fixture.follow.protectsHomeRead)
            assertTrue(fixture.follow.isFollowing)
            assertAtTrueTail(fixture, "m4")
            compose.runOnUiThread {
                fixture.tailHeight += 500
            }
            repeat(16) { frame() }
            assertTrue("Normal foreground growth must not regain Home protection after a quiet period", fixture.follow.isFollowing)
            assertAtTrueTail(fixture, "m4")
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun mount(newerCount: Int = 0, homeReturn: Boolean = false): Fixture {
        val fixture = Fixture(newerCount, homeReturn)
        compose.setContent {
            val density = LocalDensity.current
            val list = rememberLazyListState(4, TailScrollOffset)
            val follow = remember {
                FollowState(with(density) { FollowBandDp.toPx() }, with(density) { AttachBandDp.toPx() }).also {
                    if (homeReturn) it.restoreRead(true)
                }
            }
            val touch = remember { ListTouchFlag() }
            val scroll = remember { MessageScrollController(list, follow, touch) }
            val scope = rememberCoroutineScope()
            val placement = remember { StreamTailPlacement(scroll, scope) }
            val motion = remember { PageRowMotion() }
            val messages = fixture.messages
            val wanted = remember(messages) { messages.indices.map { MessageReadRow(it) } }
            val window = rememberPageRowWindow(wanted, messages, list, motion, fixture.newerCount)
            SideEffect {
                fixture.list = list
                fixture.follow = follow
                fixture.scroll = scroll
                fixture.placement = placement
                fixture.window = window
            }
            CompositionLocalProvider(LocalHomeTextRecovery provides fixture.recovery) {
            MessageListScrollEffects(
                scroll = scroll, sid = "home-and-page", savedScroll = null, probeSlot = 0,
                bottomPaddingPx = 0f, sentMessageId = fixture.sentMessageId,
                hasNewer = fixture.newerCount > 0, rowsPending = window.pending,
                positions = remember { BodyReadPositions() }, messages = messages, rows = window.rows,
            )
            }
            LazyColumn(
                modifier = Modifier.width(360.dp).height(320.dp).then(rememberMessageScrollInputModifier(scroll.input)),
                state = list, userScrollEnabled = false, overscrollEffect = null,
            ) {
                items(window.rows.size, key = { window.rows[it].key(messages) }) { index ->
                    val row = window.rows[index]
                    val height = if (row.index == 4) fixture.tailHeight else 120
                    Box(Modifier.fillMaxWidth().height(height.dp))
                }
            }
        }
        compose.waitForIdle()
        return fixture
    }

    private fun assertAtTrueTail(fixture: Fixture, expectedKey: String) {
        val layout = fixture.list.layoutInfo
        assertEquals("The actual final item must be visible", expectedKey, layout.visibleItemsInfo.lastOrNull()?.key)
        assertEquals(layout.totalItemsCount - 1, layout.visibleItemsInfo.last().index)
        assertTrue("Measured tail must reach the anchor", checkNotNull(layout.lastItemOverhangPx(0f)) <= 2f)
        assertFalse("No scrollable content may remain below the anchor", fixture.list.canScrollForward)
    }

    private fun frame() {
        compose.runOnUiThread { Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private class Fixture(initialNewerCount: Int, homeReturn: Boolean) {
        var messages by mutableStateOf(sampleMessages(5))
        var newerCount by mutableIntStateOf(initialNewerCount)
        var recovery by mutableStateOf(if (homeReturn) HomeTextRecovery(null, null) else null)
        var tailHeight by mutableIntStateOf(200)
        var sentMessageId by mutableStateOf<String?>(null)
        lateinit var list: LazyListState
        lateinit var follow: FollowState
        lateinit var scroll: MessageScrollController
        lateinit var placement: StreamTailPlacement
        lateinit var window: PageRowWindow

        fun anchor(): Pair<Any?, Int> = list.layoutInfo.visibleItemsInfo.firstOrNull()?.key to list.firstVisibleItemScrollOffset
    }

    companion object {
        private fun sampleMessages(count: Int) = List(count) { index ->
            ChatMessage("m$index", ChatRole.Assistant, listOf(ChatMessagePart.Text("row $index")))
        }
    }
}
