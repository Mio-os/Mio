package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScript
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TemporaryFolder
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HistoryScrollLayoutTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private var tail by mutableStateOf("Tail start")
    private val thought = "HISTORY_THOUGHT " + "这段历史思考用于检查展开时实际在读的标题。".repeat(95)
    private val header = "已思考"
    private val step = "思考了"

    @Test fun updateBeforeHistoryExpansion() = expansion(phase = -1)
    @Test fun updateWithHistoryExpansion() = expansion(phase = 0)
    @Test fun updateAfterHistoryExpansion() = expansion(phase = 1)
    @Test fun updateDuringHistoryExpansion() = expansion(phase = 6)
    @Test fun updateDuringNearTailExpansion() = expansion(phase = 6, atBottom = true)
    @Test fun plainHistoryExpansion() = expansion(phase = 0, markdown = false)
    @Test fun outerExpansionWithNewBodyAtBottom() {
        mount(markdown = true, atBottom = true, running = true)
        compose.mainClock.autoAdvance = false
        try {
            val before = titleY(header)
            click(header)
            append()
            val positions = List(48) { frame(); titleY(header) }
            println("OUTER before=$before min=${positions.min()} max=${positions.max()}")
            assertTrue("Outer title moved from $before: $positions", positions.all { kotlin.math.abs(it - before) <= 1f })
            assertTrue(titleY(step) > before)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun expansion(phase: Int, atBottom: Boolean = false, markdown: Boolean = true) {
        mount(markdown, atBottom, running = true)
        compose.mainClock.autoAdvance = false
        try {
            val initial = titleY(header)
            click(header)
            repeat(40) { frame() }
            assertEquals(initial, titleY(header), 1f)
            val before = titleY(step)
            if (phase == -1) {
                append()
                frame()
            }
            click(step)
            if (phase == 0) append()
            val samples = mutableListOf<Float>()
            repeat(48) { index ->
                if (phase > 0 && index == phase) append()
                frame()
                samples += titleY(step)
            }
            compose.onNodeWithText("HISTORY_THOUGHT", substring = true, useUnmergedTree = true)
                .assertExists()
            click(step)
            repeat(48) {
                if (it == 3) append()
                frame()
                samples += titleY(step)
            }
            println("HISTORY phase=$phase bottom=$atBottom before=$before min=${samples.min()} max=${samples.max()}")
            assertTrue("Reading line moved from $before: $samples", samples.all { kotlin.math.abs(it - before) <= 1f })
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun finishedMarkdownGestures() = gestures(markdown = true)
    @Test fun finishedPlainGestures() = gestures(markdown = false)
    @Test fun afterClosingMarkdownGestures() = gestures(markdown = true, opened = true)
    @Test fun afterClosingPlainGestures() = gestures(markdown = false, opened = true)
    @Test fun streamingGestureOwnsPosition() = gestures(markdown = true, running = true)
    @Test fun streamingPlainGestureOwnsPosition() = gestures(markdown = false, running = true)
    @Test fun streamingGesturesWithDisplayScript() = gestures(markdown = true, running = true, skinned = true)
    @Test fun firstDragFromBottomDuringText() = firstDrag(TailPhase.Text)
    @Test fun firstDragFromBottomDuringThinking() = firstDrag(TailPhase.Thinking)
    @Test fun firstDragFromBottomDuringTool() = firstDrag(TailPhase.Tool)
    @Test fun holdAndReleaseWithPlainTailGrowth() = holdAndRelease(markdown = false)
    @Test fun holdAndReleaseWithMarkdownTailGrowth() = holdAndRelease(markdown = true)
    @Test fun holdAndReleaseWithLargePlainTail() = holdAndRelease(markdown = false, copies = 300)
    @Test fun holdAndReleaseWithLargeMarkdownTail() = holdAndRelease(markdown = true, copies = 300)

    private fun holdAndRelease(markdown: Boolean, copies: Int = 80) {
        mount(markdown, atBottom = true, running = true)
        fun sample() = compose.onNodeWithText("Tail start", substring = true, useUnmergedTree = true)
            .fetchSemanticsNode().historySourceFrame()
        fun tailBottom() = sample().naturalBottom
        fun awaitSource() {
            val ready = HistorySourceReadiness(tail)
            compose.waitUntil(30_000) { frame(); ready.accept(sample()) }
        }
        val before = tailBottom()
        val list = compose.onNode(hasScrollAction())
        compose.mainClock.autoAdvance = false
        try {
            list.performTouchInput { down(Offset(1f, center.y)) }
            append(copies)
            compose.waitUntil(8000) {
                frame()
                tailBottom() > before + 1600
            }
            repeat(80) { frame() }
            println(sample().record("held-80", markdown, copies, tail.length))
            awaitSource()
            val held = tailBottom()
            list.performTouchInput { up() }
            val released = List(60) { frame(); tailBottom() }
            println("LIST_RELEASE markdown=$markdown copies=$copies initial=$before held=$held min=${released.min()} max=${released.max()}")
            compose.onNodeWithContentDescription("回到底部").assertDoesNotExist()
            append()
            compose.waitUntil(8000) { frame(); kotlin.math.abs(tailBottom() - before) <= 1f }
            repeat(80) { frame() }
            println(sample().record("next-80", markdown, copies, tail.length))
            awaitSource()
            println(sample().record("next-settled", markdown, copies, tail.length))
            assertEquals("Follow after next chunk", before, tailBottom(), 1f)
            assertEquals("No drag: release must restore following without waiting for the next chunk",
                before, released.last(), 1f)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun firstDrag(phase: TailPhase) {
        mount(markdown = true, atBottom = true, running = true, phase = phase, cold = true)
        // The history row immediately above the live reply is visible before the first touch.
        val marker = "Historical body"
        val before = titleY(marker)
        val list = compose.onNode(hasScrollAction())
        list.performTouchInput { down(Offset(center.x, height * 0.35f)) }
        val samples = mutableListOf(before)
        repeat(7) { index ->
            list.performTouchInput { moveBy(Offset(0f, 24f), 32) }
            if (index == 3) append()
            compose.waitForIdle()
            samples += titleY(marker)
        }
        list.performTouchInput {
            advanceEventTime(250)
            up()
        }
        compose.waitForIdle()
        assertTrue("First drag reversed: $samples", samples.zipWithNext().all { (a, b) -> b >= a })
        assertTrue("First drag failed to clear the band: $samples", samples.last() - before > 48)
        val stopped = titleY(marker)
        append()
        compose.waitForIdle()
        assertEquals("Stream moved the reader after release", stopped, titleY(marker), 1f)
        compose.onNodeWithContentDescription("回到底部").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("回到底部").assertDoesNotExist()
        println("FIRST phase=$phase y=$samples stopped=$stopped")
    }

    private fun gestures(markdown: Boolean, opened: Boolean = false, running: Boolean = false, skinned: Boolean = false) {
        mount(markdown, atBottom = false, running = running, longHistory = true, skinned = skinned)
        if (skinned) compose.waitUntil(5000) {
            compose.onAllNodesWithText("Transformed history", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        if (opened) {
            click(header)
            click(step)
            compose.onNodeWithText("HISTORY_THOUGHT", substring = true, useUnmergedTree = true).assertExists()
            click(header)
        }
        val list = compose.onNode(hasScrollAction())
        fun offset() = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        val start = offset()
        list.performTouchInput { down(Offset(center.x, height * 0.8f)) }
        val during = mutableListOf(start)
        repeat(12) { index ->
            list.performTouchInput { moveBy(Offset(0f, -30f), 40) }
            if (running && index == 4) append()
            compose.waitForIdle()
            during += offset()
        }
        list.performTouchInput {
            advanceEventTime(200)
            up()
        }
        compose.waitForIdle()
        val stopped = offset()
        assertTrue("Drag did not advance: $during", during.last() > start)
        assertTrue("Drag reversed: $during", during.zipWithNext().all { (a, b) -> b >= a })
        if (running) {
            append()
            compose.waitForIdle()
            assertEquals("Growth after lift moved history", stopped, offset(), 0.01f)
        }
        // Continue through the end of the long bubble and across multiple message boundaries.
        repeat(4) {
            list.performTouchInput { swipe(Offset(center.x, height * 0.8f), Offset(center.x, height * 0.2f), 120) }
            compose.waitForIdle()
        }
        val forward = offset()
        assertTrue("Forward fling failed: $stopped -> $forward", forward > stopped)
        list.performTouchInput { swipe(Offset(center.x, height * 0.2f), Offset(center.x, height * 0.8f), 180) }
        compose.waitForIdle()
        val back = offset()
        println("GESTURE markdown=$markdown opened=$opened running=$running positions=$during stopped=$stopped forward=$forward back=$back")
        assertTrue("Return fling failed: $forward -> $back", back < forward)
    }

    private enum class TailPhase { Text, Thinking, Tool }

    private fun mount(
        markdown: Boolean, atBottom: Boolean, running: Boolean, longHistory: Boolean = false,
        phase: TailPhase = TailPhase.Text, skinned: Boolean = false, cold: Boolean = false,
    ) {
        val history = buildList {
            repeat(20) { add(message("old-$it", "Old message $it")) }
            val body = if (longHistory) "Historical body " + "这是一段需要在同一气泡内部拖动的文字。".repeat(110) else "Historical body"
            add(ChatMessage("history", ChatRole.Assistant, listOf(
                ChatMessagePart.Thinking(thought, createdAt = 1000L, finishedAt = 2000L), ChatMessagePart.Text(body),
            )))
            if (!atBottom) repeat(24) { add(message("later-$it", "Later message $it")) }
        }
        val initial = if (atBottom) SavedScroll.Bottom else SavedScroll("history", 0)
        val store = object : SavedScrollStore {
            override fun get(sessionId: String) = initial
            override fun set(sessionId: String, value: SavedScroll) = Unit
            override fun remove(sessionId: String) = Unit
        }
        val config = MessageDisplayConfig(markdownEnabled = markdown, latexEnabled = false, avatarSurge = false)
        val skin = if (skinned) {
            val script = RegexScript(id = "fixture", name = "fixture", findRegex = "Historical body",
                replaceString = "Transformed history", placement = listOf(RegexPlacement.AI_OUTPUT), markdownOnly = true)
            displaySkinHandle(listOf(script), sessionKey = null, DisplaySkinSnapshotStore(folder.root))
        } else null
        compose.setContent {
            MioTheme {
                val livePart = when (phase) {
                    TailPhase.Text -> ChatMessagePart.Text(tail)
                    TailPhase.Thinking -> ChatMessagePart.Thinking(tail, createdAt = 1000L)
                    TailPhase.Tool -> ChatMessagePart.Tool("test_tool", content = tail, running = true)
                }
                LookaheadScope {
                    MessageList(
                        messages = history + ChatMessage("tail", ChatRole.Assistant, listOf(livePart)), generating = running,
                        config = config, skin = skin, innerPadding = PaddingValues(bottom = 64.dp), versions = emptyMap(),
                        onRegenerate = {}, onSwipeVersion = { _, _ -> }, onDelete = {}, onEdit = { _, _ -> },
                        sessionId = "history-test", savedScroll = store, restoreCold = cold,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun message(id: String, text: String) = ChatMessage(id, ChatRole.Assistant, listOf(ChatMessagePart.Text(text)))
    private fun append(copies: Int = 80) = compose.runOnUiThread { tail += "这次更新到达时历史消息仍可阅读。".repeat(copies) }
    private fun click(label: String) = compose.onNodeWithText(label, substring = true).performClick()
    private fun titleY(label: String): Float {
        val node = compose.onNodeWithText(label, substring = true, useUnmergedTree = true).fetchSemanticsNode()
        assertTrue("Title outside viewport: $label", node.boundsInRoot.height > 0)
        return node.positionInRoot.y
    }

    private fun frame() {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }
}
