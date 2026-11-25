package com.mine.mio.feature.chat.message

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.NativeSearchReport
import com.mine.mio.core.model.NativeWebSearch
import com.mine.mio.feature.chat.StreamFrameCoalescer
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

    @Test fun resultAfterFirstPlacedRunningFrame() = completeAfterPlacement(running)

    @Test fun resultAfterRunningForASecond() = completeAfterPlacement(running, waitMillis = 1000L)

    @Test fun identicalArgumentsAcrossSnapshots() =
        completeAfterPlacement(running.copy(arguments = done.arguments))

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

    private fun completeAfterPlacement(placeholder: ChatMessagePart.Tool, waitMillis: Long = 0) {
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
        val headerId = placedIds("正在调用").single()
        publish(done)
        val result = List(4) { frame() }
        println("waitMillis=$waitMillis baseline=$baseline entry=$entry result=$result")
        assertTrue((entry + result).all { it.body })
        assertTrue(result.all { it.done && !it.running && it.height == entry.last().height })
        assertEquals(listOf(headerId), placedIds("1 个工具"))
    }

    @Test fun expandedRepeatedToolsKeepBothRowsWhenResultsArrive() {
        val think = ChatMessagePart.Thinking("前置思考", createdAt = 1L, finishedAt = 2L)
        parts.value = listOf(body, think)
        val restore = SavedBodyBlock(1, -1, 0, 393, 1f, 2f, expanded = true)
        mount(ReadBodySlice(ReadSlice.Part, 1, restore = restore))
        val label = "工具：read_file"
        publishParts(listOf(body, think, running, running))
        repeat(5) { frame() }
        val ids = placedIds(label)
        assertEquals(2, ids.distinct().size)
        val fullHeight = sample().height
        for (second in listOf(running, done.copy(toolCallId = "call-2"))) {
            publishParts(listOf(body, think, done, second))
            repeat(4) {
                val current = frame()
                assertEquals(fullHeight, current.height)
                assertEquals(ids, placedIds(label))
            }
        }
        assertTrue(placed("2 个工具"))
    }

    @Test fun sourceCardAndTextKeepTheirNodesWhenSourcesMoveBehindText() {
        mount()
        val report = NativeSearchReport(NativeWebSearch.OPENAI, used = true, running = true)
        val answer = ChatMessagePart.Text("后续正文")
        publishParts(listOf(body, ChatMessagePart.WebSearch(report), answer))
        // The source writer first places one code point; wait for actual complete text,
        // not a fixed number of frames, before testing node identity across reordering.
        var deliveredFrames = 0
        while (!placed(answer.content) && deliveredFrames++ < 120) frame()
        assertTrue("The full answer must actually be placed", placed(answer.content))
        val sourceId = placedIds("正在搜索").single()
        val bodyId = placedIds(answer.content).single()
        publishParts(listOf(body, answer, ChatMessagePart.WebSearch(report.copy(running = false))))
        val sourceFrames = List(6) {
            frame()
            Triple(placedIds("正在搜索"), placedIds("已搜索，未返回引用"), placedIds(answer.content))
        }
        println("source=$sourceId body=$bodyId frames=$sourceFrames")
        assertTrue(sourceFrames.all { (before, after, text) -> before + after == listOf(sourceId) && text == listOf(bodyId) })
        assertEquals(listOf(sourceId), sourceFrames.last().second)
    }

    @Test fun repeatedCallsAcrossProseKeepDistinctHeadersAfterBlankPartsAreDropped() {
        val blank = ChatMessagePart.Text("\n")
        val between = ChatMessagePart.Text("继续读文件。")
        parts.value = listOf(body, blank, done, between)
        mount()
        val first = placedIds("1 个工具").single()
        publishParts(parts.value + running)
        repeat(5) { frame() }
        val second = placedIds("正在调用").single()
        assertTrue(first != second)
        publishParts(listOf(body, done, between, done.copy(toolCallId = "call-2")))
        repeat(4) {
            frame()
            assertEquals(listOf(first, second), placedIds("1 个工具"))
        }
    }

    private fun mount(slice: ReadBodySlice? = null) {
        compose.setContent {
            MioTheme {
                list = rememberLazyListState()
                val scope = rememberCoroutineScope()
                val scroll = remember { MessageScrollController(list, FollowState(64f, 48f), ListTouchFlag()) }
                val placement = remember { StreamTailPlacement(scroll, scope) }
                CompositionLocalProvider(
                    LocalStreamTailPlacement provides placement,
                    LocalStreamTailKey provides "reply",
                    LocalStreamForeground provides rememberStreamForeground(),
                    LocalReadBodySlice provides slice,
                ) {
                    LookaheadScope {
                        LazyColumn(state = list, userScrollEnabled = false, overscrollEffect = null, modifier = Modifier.then(rememberMessageScrollInputModifier(scroll.input))) {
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

    private fun publish(tool: ChatMessagePart.Tool) = publishParts(listOf(body, tool))

    private fun publishParts(snapshot: List<ChatMessagePart>) = compose.runOnUiThread {
        coalescer.submitParts("reply", snapshot)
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

    private fun placed(label: String) = placedIds(label).isNotEmpty()

    private fun placedIds(label: String) =
        compose.onAllNodesWithText(label, substring = true, useUnmergedTree = true).fetchSemanticsNodes()
            .filter { it.layoutInfo.isPlaced && it.boundsInRoot.height > 0 }.map { it.id }
}
