package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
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
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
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
import org.robolectric.annotation.GraphicsMode

// Full MessageList wiring: every expansion invokes the real click handler, including
// ProcessFoldRow click and its content hold. No restored expansion or Effects fixture.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProcessToBodyFollowLayoutTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var root: RootForTest
    private var generating by mutableStateOf(true)
    private var width by mutableStateOf(393.dp)
    private var body by mutableStateOf("")
    private var mixedMarkdown = false
    private val admittedBodyMarkers = linkedSetOf<String>()
    private var observedFrames = 0
    private var tools by mutableStateOf((1..31).map { index ->
        ChatMessagePart.Tool("audit_$index", "TOOL_DETAIL_$index pending", running = true, toolCallId = "call-$index")
    })
    private val thought = ChatMessagePart.Thinking("THINKING_READ_MARKER", createdAt = 1000L, finishedAt = 2000L)
    private val phrase = "这段正文必须在工具保持展开时连续追到底部，不能把内容增长判为用户离开。"

    @Test fun manuallyOpened31ToolsFollowBodyCompletionAndRelayoutAfter600ms() = followScenario()

    @Test fun opened31ToolsFollowTablesCodeMathAndHtmlThroughCompletion() = followScenario(mixed = true)

    private fun followScenario(mixed: Boolean = false) {
        mixedMarkdown = mixed
        openToolsAndReturnToTail()
        try {
            completeTools()
            for (batch in 1..5) {
                appendBody(batch)
                awaitBody(batch, following = true)
                assertAtTail("body-$batch", "BODY_END_$batch")
            }
            val beforeFinish = sample("BODY_END_5")
            assertEquals("All manually opened tool details must remain open", 31, beforeFinish.openDetails)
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
            assertTrue("The continuity monitor must observe intermediate frames", observedFrames > 400)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun userDragOverridesOpenedToolsBodyGrowthAndCompletion() {
        openToolsAndReturnToTail()
        try {
            dragAway()
            val reading = sample()
            completeTools()
            for (batch in 1..4) {
                appendBody(batch)
                awaitBody(batch, following = false)
            }
            compose.runOnUiThread { generating = false }
            repeat(100) { frame() }
            val after = sample("BODY_END_4")
            println("PROCESS_CHAIN user-reading before=$reading after=$after")
            assertTrue("User reading must remain detached after growth and completion", after.detached)
            assertEquals("Growth below the reader must preserve the list offset", reading.scroll, after.scroll, 0.00001f)
            assertEquals("Growth below the reader must preserve the visible tool position", reading.lastToolTop, after.lastToolTop, 1f)
            assertTrue("The completed body must remain below the reader", after.scroll < after.maxScroll)
            returnToTail()
            assertAtTail("explicit-return-after-finish", "BODY_END_4")
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun openToolsAndReturnToTail() {
        compose.setContent {
            MioTheme {
                val view = LocalView.current as RootForTest
                SideEffect { root = view }
                Box(Modifier.width(width).height(800.dp)) {
                    LookaheadScope {
                        MessageList(
                            messages = listOf(
                                ChatMessage("question", ChatRole.User, listOf(ChatMessagePart.Text("检查31个工具后继续回答"))),
                                ChatMessage("reply", ChatRole.Assistant, listOf(thought) + tools +
                                    if (body.isEmpty()) emptyList() else listOf(ChatMessagePart.Text(body))),
                            ),
                            generation = MessageGenerationState(generating = generating),
                            innerPadding = PaddingValues(bottom = 80.dp), sessionId = "process-to-body",
                            config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = mixedMarkdown,
                                htmlEnabled = mixedMarkdown, avatarSurge = false),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        click("正在调用 audit_31")
        click("思考了", substring = true)
        for (index in 1..31) click("工具：audit_$index")
        compose.mainClock.autoAdvance = false
        compose.waitUntil(20_000) { frame(); sample().openDetails == 31 }
        repeat(60) { frame() }
        assertEquals("Every tool detail must be open through real click handlers", 31, sample().openDetails)
        if (!sample().detached) dragAway()
        returnToTail()
        assertAtTail("31-open-before-body", "TOOL_DETAIL_31")
    }

    private fun completeTools() {
        compose.runOnUiThread {
            tools = tools.mapIndexed { index, tool -> tool.copy(content = "TOOL_DETAIL_${index + 1} ready", running = false) }
        }
        repeat(24) { frame() }
        assertEquals("Completing tools must not close the manually opened details", 31, sample().openDetails)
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
        // 富排版异步就绪会逐波增高内容：跟随态要等到弹簧真正贴底（scroll==maxScroll）再断言，
        // 固定帧数窗会在收尾前卡进「差一段」的中间态（45 帧 = 恰好短 100px）。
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

    private fun click(label: String, substring: Boolean = false) {
        // Semantics clicks reach the actual Row.clickable even when a preceding expanded
        // tool puts later rows outside the viewport; no saveable-state injection is involved.
        compose.onNodeWithText(label, substring = substring).performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitForIdle()
    }

    private fun dragAway() {
        val before = sample()
        val list = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
        list.performTouchInput { down(Offset(1f, height * 0.3f)) }
        repeat(8) { list.performTouchInput { moveBy(Offset(0f, 32f), 40) }; frame() }
        list.performTouchInput { advanceEventTime(250); up() }
        repeat(30) { frame() }
        val after = sample()
        assertTrue("A real user drag must leave the tail: $after", after.scroll < before.scroll)
        assertTrue("The drag must move real content beyond 24dp", after.lastToolTop > before.lastToolTop + 48f)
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
        val detailCount = (1..31).count { index -> nodes.any { text(it).contains("TOOL_DETAIL_$index ") } }
        val tail = marker.takeIf { it.isNotEmpty() }?.let { nodes.textEvidence(it) }
        val firstBody = nodes.firstOrNull { text(it).startsWith("BODY_START") }
        val lastTool = nodes.first { text(it) == "工具：audit_31" }
        ProcessFollowSample(
            scroll.value(), scroll.maxValue(),
            nodes.any { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("回到底部") == true },
            detailCount, tail?.present == true, tail?.fullyWithinClip == true,
            firstBody?.size?.width ?: 0, firstBody?.size?.height ?: 0,
            lastTool.layoutInfo.coordinates.localToRoot(Offset.Zero).y,
        )
    }

}

private data class ProcessFollowSample(
    val scroll: Float, val maxScroll: Float, val detached: Boolean, val openDetails: Int,
    val markerPresent: Boolean, val markerVisible: Boolean, val bodyWidth: Int, val bodyHeight: Int,
    val lastToolTop: Float,
)
