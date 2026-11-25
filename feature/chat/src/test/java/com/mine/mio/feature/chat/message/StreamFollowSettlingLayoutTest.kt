package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.parts.LocalBodyStreaming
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
class StreamFollowSettlingLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun defaultSizeSpringFinishesBeyond600msWithoutDetaching() = finishingSpring(30_000, 0)

    @Test fun delayedCompletionLayoutKeepsFollowingBeyond600ms() = finishingSpring(4_000, 25)

    @Test fun visibleWriterFinishesBeforeLateLayoutWithoutChangingFollowIntent() = finishingSpring(4_000, 25, writerFrames = 50)

    private fun finishingSpring(targetHeight: Int, delayedFrames: Int, writerFrames: Int = 0) {
        val fixture = mount()
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread {
                if (writerFrames > 0) fixture.follow.visibleWriters = 1
                fixture.generating = false
            }
            repeat(writerFrames) { frame() }
            compose.runOnUiThread { fixture.follow.visibleWriters = 0 }
            val started = compose.mainClock.currentTime
            // Final content preparation can deliver its layout after the generation flag ended.
            repeat(delayedFrames) { frame() }
            compose.runOnUiThread {
                fixture.height = targetHeight
                fixture.revision++
            }
            val samples = (1..110).map {
                frame()
                compose.runOnUiThread { fixture.sample(compose.mainClock.currentTime - started) }
            }
            val boundary = samples.first { it.time >= 600 }
            val final = samples.last()
            println("SETTLING|boundary=$boundary|final=$final")
            assertTrue("The real size spring must still grow after 600ms: $boundary -> $final",
                final.height > boundary.height)
            if (delayedFrames > 0) assertTrue("Late layout must leave >24dp of real growth after 600ms",
                final.height - boundary.height > fixture.detachBand)
            assertEquals("No text writer may keep the stream alive", 0, fixture.follow.visibleWriters)
            assertTrue("Generation must have ended", !fixture.generating)
            assertTrue("The size spring must keep following beyond 600ms: ${samples.firstOrNull { !it.following }}",
                samples.all { it.following })
            assertTrue("The final animated tail must be pinned: $final", final.overhang <= 2f)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun manualExpansionAfterGenerationPreservesTheReadingAnchor() {
        val fixture = mount()
        compose.runOnIdle { fixture.generating = false }
        compose.mainClock.autoAdvance = false
        try {
            repeat(60) { frame() }
            val before = compose.runOnUiThread { fixture.list.firstVisibleItemIndex to fixture.list.firstVisibleItemScrollOffset }
            val beforeHeight = compose.runOnUiThread { fixture.sample(0).height }
            val expansion = compose.runOnUiThread {
                checkNotNull(fixture.scroll.beginExpansion()).also {
                    it.onMeasured(400 * fixture.pixelsPerDp)
                    fixture.height += 400
                    fixture.revision++
                }
            }
            try {
                repeat(70) { frame() }
            } finally {
                compose.runOnUiThread { expansion.finish() }
            }
            frame()
            compose.runOnUiThread {
                assertFalse("An explicit manual expansion beyond the band must detach", fixture.follow.isFollowing)
                assertTrue("The expanded height must actually be measured",
                    fixture.sample(0).height >= beforeHeight + 400 * fixture.pixelsPerDp - 2)
                assertEquals("Manual expansion must preserve the reading anchor", before,
                    fixture.list.firstVisibleItemIndex to fixture.list.firstVisibleItemScrollOffset)
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun userScrollDuringExtendedSettlingKeepsTheReadingPosition() {
        val fixture = mount()
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread { fixture.generating = false }
            repeat(25) { frame() }
            compose.runOnUiThread { fixture.height = 4_000; fixture.revision++ }
            repeat(20) { frame() }
            compose.runOnUiThread { assertTrue("Still following after 600ms", fixture.follow.isFollowing) }
            compose.onNodeWithTag("settling-list").performTouchInput { swipeDown() }
            frame()
            compose.runOnUiThread { assertFalse("User scroll must override settling", fixture.follow.isFollowing) }
            repeat(110) { frame() }
            compose.runOnUiThread {
                assertFalse("Settling completion must not pull the user back", fixture.follow.isFollowing)
                assertTrue(checkNotNull(fixture.list.layoutInfo.lastItemOverhangPx(0f)) > fixture.detachBand)
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun mount(): SettlingFixture {
        val fixture = SettlingFixture()
        compose.setContent { MioTheme { fixture.Content() } }
        compose.waitForIdle()
        // Install the production size modifier at the existing natural height before growth.
        compose.runOnIdle { fixture.revision++ }
        compose.waitForIdle()
        compose.runOnIdle { assertTrue(fixture.follow.isFollowing) }
        return fixture
    }

    private fun frame() {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }
}

private data class SettlingSample(val time: Long, val height: Int, val overhang: Float, val following: Boolean)

private class SettlingFixture {
    var height by mutableIntStateOf(200)
    var revision by mutableIntStateOf(0)
    var generating by mutableStateOf(true)
    lateinit var list: LazyListState
    lateinit var follow: FollowState
    lateinit var scroll: MessageScrollController
    var detachBand = 0f
    var pixelsPerDp = 0f
    private val messages = List(4) { ChatMessage("m$it", ChatRole.Assistant, listOf(ChatMessagePart.Text("row $it"))) }
    private val rows = messages.indices.map { MessageReadRow(it) }

    fun sample(time: Long) = SettlingSample(time,
        list.layoutInfo.visibleItemsInfo.last().size,
        checkNotNull(list.layoutInfo.lastItemOverhangPx(0f)), follow.isFollowing)

    @Composable fun Content() {
        val density = LocalDensity.current
        pixelsPerDp = density.density
        detachBand = with(density) { FollowBandDp.toPx() }
        list = rememberLazyListState(initialFirstVisibleItemIndex = messages.lastIndex)
        follow = remember { FollowState(detachBand, with(density) { AttachBandDp.toPx() }) }
        val touch = remember { ListTouchFlag() }
        scroll = remember { MessageScrollController(list, follow, touch) }
        val positions = remember { BodyReadPositions() }
        val foreground = remember { mutableStateOf<Any?>(Any()) }
        MessageListScrollEffects(scroll, "settling", null, 0, 0f,
            sentMessageId = null, hasNewer = false,
            positions = positions, messages = messages, rows = rows)
        CompositionLocalProvider(LocalBodyStreaming provides generating, LocalStreamForeground provides foreground) {
            LazyColumn(Modifier.width(360.dp).height(500.dp).testTag("settling-list")
                .trackListTouch(touch).nestedScroll(scroll.userInput), state = list) {
                items(messages.size, key = { messages[it].id }) { index ->
                    val tail = index == messages.lastIndex
                    val motion = if (tail) Modifier.streamContentSize("revision-$revision") else Modifier
                    Box(motion.width(360.dp).height((if (tail) height else 180).dp))
                }
            }
        }
    }
}
