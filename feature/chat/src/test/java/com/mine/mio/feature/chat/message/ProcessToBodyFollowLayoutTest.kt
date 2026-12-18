package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.composer.LiveExecutionPill
import com.mine.mio.feature.chat.composer.LiveExecutionPillTag
import com.mine.mio.feature.chat.message.parts.LocalOpenProcessSheet
import com.mine.mio.feature.chat.message.parts.ProcessExecutionSheet
import com.mine.mio.feature.chat.message.parts.ProcessExecutionSheetTag
import com.mine.mio.feature.chat.message.parts.extractAssistantProcessTimeline
import com.mine.mio.feature.chat.message.parts.resolveLiveProcessTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Full MessageList + LiveExecutionPill + ProcessExecutionSheet Muse/Gemini wiring:
// verifies 31 tools stay cleanly off the main feed during process-only streaming, transition cleanly into
// a single-trigger clean bubble on first body batch, follow all streaming batches & >600ms late reflow,
// and honor user drag detach + explicit FAB return.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProcessToBodyFollowLayoutTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var root: RootForTest
    private var generating by mutableStateOf(true)
    private var width by mutableStateOf(393.dp)
    private var body by mutableStateOf("")
    private var openSheetId by mutableStateOf<String?>(null)
    private var mixedMarkdown = false
    private val admittedBodyMarkers = linkedSetOf<String>()
    private var observedFrames = 0
    private var tools by mutableStateOf((1..31).map { index ->
        ChatMessagePart.Tool("audit_$index", "TOOL_DETAIL_$index pending", running = true, toolCallId = "call-$index")
    })
    private val thought = ChatMessagePart.Thinking("THINKING_READ_MARKER", createdAt = 1000L, finishedAt = 2000L)
    private val phrase = "这段正文必须在执行过程收口到底抽屉时连续追到底部，不能把内容增长判为用户离开。"

    @Test fun thirtyOneToolsTransitionCleanlyToBodyFollowCompletionAndRelayoutAfter600ms() = followScenario()

    @Test fun thirtyOneToolsFollowTablesCodeMathAndHtmlThroughCompletion() = followScenario(mixed = true)

    private fun followScenario(mixed: Boolean = false) {
        mixedMarkdown = mixed
        mountLiveChatAndInspectProcessSheet()
        try {
            completeTools()
            for (batch in 1..5) {
                appendBody(batch)
                awaitBody(batch, following = true)
                assertAtTail("body-$batch", "BODY_END_$batch")
            }
            // Main feed must remain clean: single unified trigger row, zero inline tool step rows.
            assertTrue(
                "Main chat feed must never render inline tool rows",
                compose.onAllNodesWithText("工具：audit_1").fetchSemanticsNodes().isEmpty(),
            )
            assertTrue(
                "LiveExecutionPill must unmount once body is visible",
                compose.onAllNodesWithTag(LiveExecutionPillTag).fetchSemanticsNodes().isEmpty(),
            )
            compose.runOnUiThread { generating = false }
            val finishedAt = compose.mainClock.currentTime
            repeat(60) { frame(following = true) }
            assertTrue("The old 600ms boundary must have elapsed", compose.mainClock.currentTime - finishedAt > 600)
            assertAtTail("finished-before-late-layout", "BODY_END_5")
            val beforeResize = sample("BODY_END_5")
            val finalText = body
            // A pure, late layout change: existing text rewraps without another token or generation.
            compose.runOnUiThread { width = 270.dp }
            repeat(100) { frame(following = true) }
            val resized = sample("BODY_END_5")
            println("PROCESS_CHAIN late-layout before=$beforeResize after=$resized")
            assertEquals(finalText, body)
            assertFalse(generating)
            assertTrue("The narrower width must actually reach the body", resized.bodyWidth < beforeResize.bodyWidth)
            assertTrue("Real text reflow must grow by more than 24dp", resized.bodyHeight > beforeResize.bodyHeight + 48)
            assertAtTail("late-layout-after-finish", "BODY_END_5")
            assertTrue("The continuity monitor must observe intermediate frames", observedFrames > 200)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun userDragOverridesBodyGrowthAndCompletionAfterProcessPhase() {
        mountLiveChatAndInspectProcessSheet()
        try {
            completeTools()
            appendBody(1)
            awaitBody(1, following = true)
            appendBody(2)
            awaitBody(2, following = true)
            dragAway()
            val reading = sample("BODY_START")
            for (batch in 3..5) {
                appendBody(batch)
                awaitBody(batch, following = false)
            }
            compose.runOnUiThread { generating = false }
            repeat(80) { frame() }
            val after = sample("BODY_END_5")
            println("PROCESS_CHAIN user-reading before=$reading after=$after")
            assertTrue("User reading must remain detached after growth and completion", after.detached)
            assertEquals("Growth below the reader must preserve the list offset", reading.scroll, after.scroll, 0.00001f)
            assertEquals("Growth below the reader must preserve visible body anchor", reading.firstBodyTop, after.firstBodyTop, 1f)
            assertTrue("The completed body must remain below the reader", after.scroll < after.maxScroll)
            returnToTail()
            assertAtTail("explicit-return-after-finish", "BODY_END_5")
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun mountLiveChatAndInspectProcessSheet() {
        compose.setContent {
            MioTheme {
                val view = LocalView.current as RootForTest
                SideEffect { root = view }
                val replyParts = listOf(thought) + tools +
                    if (body.isEmpty()) emptyList() else listOf(ChatMessagePart.Text(body))
                val messages = listOf(
                    ChatMessage("question", ChatRole.User, listOf(ChatMessagePart.Text("检查31个工具后继续回答"))),
                    ChatMessage("reply", ChatRole.Assistant, replyParts),
                )
                val liveTarget = resolveLiveProcessTarget(generating = generating, messages = messages)
                CompositionLocalProvider(LocalOpenProcessSheet provides { openSheetId = it }) {
                    Box(Modifier.width(width).height(800.dp)) {
                        LookaheadScope {
                            MessageList(
                                messages = messages,
                                generation = MessageGenerationState(generating = generating),
                                innerPadding = PaddingValues(bottom = 80.dp),
                                sessionId = "process-to-body",
                                config = MessageDisplayConfig(
                                    markdownEnabled = true,
                                    latexEnabled = mixedMarkdown,
                                    htmlEnabled = mixedMarkdown,
                                    avatarSurge = false,
                                ),
                            )
                        }
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomStart) {
                            LiveExecutionPill(
                                target = liveTarget,
                                hazeState = null,
                                onOpenSheet = { openSheetId = it },
                            )
                        }
                        if (openSheetId == "reply") {
                            ProcessExecutionSheet(
                                messageId = "reply",
                                timeline = extractAssistantProcessTimeline(replyParts),
                                isLiveStreaming = generating,
                                onDismiss = { openSheetId = null },
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        // Pure process-only streaming: floating LiveExecutionPill is active, no inline tool rows in feed.
        compose.onNodeWithTag(LiveExecutionPillTag).assertIsDisplayed()
        compose.onNodeWithText("正在调用 audit_31").assertIsDisplayed()
        assertTrue(
            "Pure process phase must keep main feed free of inline tool steps",
            compose.onAllNodesWithText("工具：audit_31").fetchSemanticsNodes().isEmpty(),
        )
        // Tapping LiveExecutionPill opens ProcessExecutionSheet containing the live steps, then dismiss cleanly.
        compose.onNodeWithTag(LiveExecutionPillTag).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(ProcessExecutionSheetTag).assertIsDisplayed()
        compose.runOnUiThread { openSheetId = null }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    private fun completeTools() {
        compose.runOnUiThread {
            tools = tools.mapIndexed { index, tool -> tool.copy(content = "TOOL_DETAIL_${index + 1} ready", running = false) }
        }
        repeat(16) { frame() }
    }

    private fun appendBody(batch: Int) = compose.runOnUiThread {
        if (body.isEmpty()) body = "BODY_START " + phrase.repeat(18)
        body += if (mixedMarkdown) """

            ### BODY_BATCH_$batch

            - LIST_ITEM_$batch
            - ${phrase.repeat(4)}

            | Name | Value |
            | --- | --- |
            | TABLE_CELL_$batch | ${phrase.repeat(2)} |

            ```kotlin
            val code_$batch = "CODE_VALUE_$batch"
            ```

            Inline ${'$'}a+b${'$'} remains readable.

            ${'$'}${'$'}
            x^2+y^2
            ${'$'}${'$'}

            <div><p>HTML_VALUE_$batch</p></div>

            BODY_END_$batch
        """.trimIndent().let { "\n\n$it" }
        else "\n\nBODY_BATCH_$batch " + phrase.repeat(12) + "\n\nBODY_END_$batch"
    }

    private fun awaitBody(batch: Int, following: Boolean) {
        compose.waitUntil(20_000) {
            frame(following)
            val s = sample("BODY_END_$batch")
            s.markerPresent && (!following || s.scroll >= s.maxScroll - 1f)
        }
        admittedBodyMarkers += "BODY_END_$batch"
        repeat(if (following) 20 else 45) { frame(following) }
        if (mixedMarkdown) compose.runOnUiThread {
            val nodes = placedSemantics(root)
            for (marker in listOf("LIST_ITEM_$batch", "TABLE_CELL_$batch", "CODE_VALUE_$batch", "HTML_VALUE_$batch")) {
                assertTrue("The actual rich renderer must publish $marker", nodes.textEvidence(marker).present)
            }
        }
    }

    private fun dragAway() {
        val before = sample("BODY_START")
        val list = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
        list.performTouchInput { down(Offset(1f, height * 0.3f)) }
        repeat(8) { list.performTouchInput { moveBy(Offset(0f, 32f), 40) }; frame() }
        list.performTouchInput { advanceEventTime(250); up() }
        repeat(30) { frame() }
        val after = sample("BODY_START")
        assertTrue("A real user drag must leave the tail: $after", after.scroll < before.scroll)
        assertTrue("The drag must move real content beyond 24dp", after.firstBodyTop > before.firstBodyTop + 48f)
        assertTrue("User drag must expose the return-to-bottom action", after.detached)
    }

    private fun returnToTail() {
        compose.onNodeWithContentDescription("回到底部").performClick()
        repeat(50) { frame() }
        val current = sample()
        assertFalse("Explicit return must restore Following", current.detached)
        assertEquals("Explicit return must reach the real list end", current.maxScroll, current.scroll, 1f)
    }

    private fun assertAtTail(stage: String, marker: String) {
        val current = sample(marker)
        println("PROCESS_CHAIN stage=$stage time=${compose.mainClock.currentTime} sample=$current")
        if (marker.isNotEmpty()) {
            val evidence = placedSemantics(root).textEvidence(marker)
            println(
                "TAIL_EVIDENCE stage=$stage marker=$marker present=${evidence.present} " +
                    "within=${evidence.fullyWithinClip} glyph=${evidence.glyphBounds} clip=${evidence.clipBounds}",
            )
        }
        assertFalse("$stage must keep following", current.detached)
        assertTrue("$stage must have a scrollable, measured reply", current.scroll > 0f)
        assertEquals("$stage must reach the real list end", current.maxScroll, current.scroll, 1f)
        assertTrue("$stage must place the latest rendered text inside the viewport", current.markerVisible)
    }

    private fun frame(following: Boolean = false) {
        compose.runOnUiThread { Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        observedFrames++
        if (admittedBodyMarkers.isNotEmpty()) compose.runOnUiThread {
            val nodes = placedSemantics(root)
            admittedBodyMarkers.forEach { marker ->
                assertTrue("Frame $observedFrames lost already delivered $marker", nodes.textEvidence(marker).present)
            }
        }
        if (following) assertFalse("Content/layout growth must not detach: ${sample()}", sample().detached)
    }

    private fun sample(marker: String = ""): ProcessFollowSample = compose.runOnUiThread {
        val nodes = placedSemantics(root)
        val scroll = nodes.first { it.config.getOrNull(SemanticsActions.ScrollToIndex) != null }
            .config[SemanticsProperties.VerticalScrollAxisRange]
        fun text(node: SemanticsNode) = node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty()
        val tail = marker.takeIf { it.isNotEmpty() }?.let { nodes.textEvidence(it) }
        val firstBody = nodes.firstOrNull { text(it).startsWith("BODY_START") }
        ProcessFollowSample(
            scroll.value(),
            scroll.maxValue(),
            nodes.any { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("回到底部") == true },
            tail?.present == true,
            tail?.fullyWithinClip == true,
            firstBody?.size?.width ?: 0,
            firstBody?.size?.height ?: 0,
            firstBody?.layoutInfo?.coordinates?.localToRoot(Offset.Zero)?.y ?: 0f,
        )
    }
}

private data class ProcessFollowSample(
    val scroll: Float,
    val maxScroll: Float,
    val detached: Boolean,
    val markerPresent: Boolean,
    val markerVisible: Boolean,
    val bodyWidth: Int,
    val bodyHeight: Int,
    val firstBodyTop: Float,
)
