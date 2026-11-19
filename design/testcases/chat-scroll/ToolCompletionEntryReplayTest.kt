package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.feature.chat.StreamFrameCoalescer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Replay snapshots at the chat display boundary. Each observation follows a Compose layout frame.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ToolCompletionEntryReplayTest {
    @get:Rule val compose = createComposeRule()

    private val body = ChatMessagePart.Text("正文结束。")
    private val running = ChatMessagePart.Tool("read_file", running = true)
    private val done = running.copy(running = false, arguments = """{"path":"a.txt"}""", content = "ok", toolCallId = "call-1")
    private val parts = mutableStateOf<List<ChatMessagePart>>(listOf(body))
    private lateinit var list: LazyListState
    private lateinit var flush: () -> Unit
    private val coalescer = StreamFrameCoalescer({ flush = it }) { _, snapshot, _, _ -> parts.value = snapshot }

    @Test fun resultAfterFirstPlacedRunningFrame() = completeAfterPlacement(running, expectGap = true)

    @Test fun resultAfterRunningForASecond() = completeAfterPlacement(running, expectGap = true, waitMillis = 1000L)

    @Test fun identicalArgumentsAcrossSnapshots() =
        completeAfterPlacement(running.copy(arguments = done.arguments), expectGap = false)

    @Test fun resultWhileRunningBlockAwaitsPlacement() {
        mount()
        val baseline = sample()
        publish(running)
        val first = frame()
        assertEquals(baseline, first)
        publish(done)
        val frames = List(5) { frame() }
        println("before placement baseline=$baseline first=$first frames=$frames")
        assertSingleAppearance(frames, baseline)
    }

    @Test fun startAndResultInSameDisplayWindow() {
        mount()
        val baseline = sample()
        compose.runOnUiThread {
            coalescer.submitParts("reply", listOf(body, running))
            coalescer.submitParts("reply", listOf(body, done))
            flush()
        }
        val frames = List(5) { frame() }
        println("same window baseline=$baseline frames=$frames")
        assertSingleAppearance(frames, baseline)
    }

    private fun assertSingleAppearance(frames: List<Frame>, baseline: Frame) {
        assertTrue(frames.all { it.body && !it.running })
        assertTrue(frames.last().done)
        assertTrue(frames.takeWhile { !it.done }.all { it.height == baseline.height })
        assertTrue(frames.dropWhile { !it.done }.all { it.done && it.height > baseline.height })
    }

    private fun completeAfterPlacement(placeholder: ChatMessagePart.Tool, expectGap: Boolean, waitMillis: Long = 0) {
        mount()
        val baseline = sample()
        publish(placeholder)
        val entry = mutableListOf<Frame>()
        while (entry.size < 6 && entry.lastOrNull()?.running != true) entry += frame()
        assertTrue("Running header never placed: $entry", entry.last().running)
        assertTrue(entry.last().height > baseline.height)
        if (waitMillis > 0) {
            compose.mainClock.advanceTimeBy(waitMillis)
            compose.waitForIdle()
            assertEquals(entry.last(), sample())
        }
        publish(done)
        val result = List(4) { frame() }
        println("expectGap=$expectGap waitMillis=$waitMillis baseline=$baseline entry=$entry result=$result")
        assertTrue(result.last().done)
        assertTrue((entry + result).all { it.body })
        if (expectGap) {
            assertEquals(baseline.height, result.first().height)
            assertTrue(!result.first().running && !result.first().done)
            assertTrue(result.drop(1).all { it.done && it.height > baseline.height })
        } else {
            assertTrue(result.all { it.done && it.height > baseline.height })
        }
    }

    private fun mount() {
        compose.setContent {
            MineChatTheme {
                list = rememberLazyListState()
                val scope = rememberCoroutineScope()
                val placement = remember { StreamTailPlacement(list, FollowState(64f, 48f), ListTouchFlag(), scope) }
                CompositionLocalProvider(
                    LocalStreamTailPlacement provides placement,
                    LocalStreamTailKey provides "reply",
                    LocalStreamForeground provides rememberStreamForeground(),
                ) {
                    LookaheadScope {
                        LazyColumn(state = list) {
                            item(key = "reply") {
                                MessageBubble(
                                    ChatMessage("reply", ChatRole.Assistant, parts.value, createdAt = 1000L),
                                    versions = null, streaming = true,
                                    onRegenerate = {}, onSwipeVersion = { _, _ -> }, onDelete = {}, onEdit = { _, _ -> },
                                )
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    private fun publish(tool: ChatMessagePart.Tool) = compose.runOnUiThread {
        coalescer.submitParts("reply", listOf(body, tool))
        flush()
    }

    private data class Frame(val height: Int, val body: Boolean, val running: Boolean, val done: Boolean)

    private fun frame(): Frame {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        return sample()
    }

    private fun sample() = Frame(
        compose.runOnIdle { list.layoutInfo.visibleItemsInfo.single().size },
        placed(body.content), placed("正在调用"), placed("1 个工具"),
    )

    private fun placed(label: String) =
        compose.onAllNodesWithText(label, substring = true, useUnmergedTree = true).fetchSemanticsNodes()
            .any { it.layoutInfo.isPlaced && it.boundsInRoot.height > 0 }
}
