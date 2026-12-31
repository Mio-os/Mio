package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.attachment.AttachmentPaths
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.parts.ProcessExecutionSheet
import com.mine.mio.feature.chat.message.parts.ProcessExecutionSheetHost
import com.mine.mio.feature.chat.message.parts.ProcessExecutionSheetListTag
import com.mine.mio.feature.chat.message.parts.ProcessExecutionSheetTag
import com.mine.mio.feature.chat.message.parts.extractAssistantProcessTimeline
import com.mine.mio.feature.chat.message.parts.hasVisibleAssistantBody
import com.mine.mio.feature.chat.message.parts.isCompletedMediaTaskTool
import com.mine.mio.feature.chat.message.parts.resolveSheetMessageAfterSessionChange
import com.mine.mio.feature.chat.message.parts.turnProcessPillTag
import com.mine.mio.feature.chat.pipeline.PreparedChatContent
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Companion lifecycle & edge-case tests for Android Muse/Gemini execution sheet:
// - Tool-echo images and receipt-less/failed media tools stay out of main bubble body
// - LiveExecutionPill surfaces AgentRetry and context compaction status
// - ProcessExecutionSheet survives lazy new-chat adoption (null -> realSessionId) & cold restore,
//   closes on cross-session switch or confirmed message deletion, ignores stale PreparedMessage
// - ProcessExecutionSheet LazyColumn scroll + swipeDown safety + manual upward scroll auto-follow detach
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProcessExecutionSheetLifecycleTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun toolEchoImageAndReceiptLessMediaToolsStayOutOfVisibleBodyWhileReplyImageAndValidReceiptEnterBody() {
        // Negative counterexample 1: Image absorbed inside a thinking/tool run is a tool echo, NOT main prose body.
        val toolEcho = listOf(
            ChatMessagePart.Thinking("截屏查看页面"),
            ChatMessagePart.Tool("browser_screenshot", "ok", running = false),
            ChatMessagePart.Image("file:///cache/tool_echo_1.png"),
        )
        assertFalse("Tool-echo image inside tool run must NOT count as visible body", hasVisibleAssistantBody(toolEcho))

        val blankBetweenToolAndEcho = listOf(
            ChatMessagePart.Tool("browser_screenshot", "ok", running = false),
            ChatMessagePart.Text("  \n\t "),
            ChatMessagePart.Image("file:///cache/tool_echo_2.png"),
            ChatMessagePart.Tool("analyze", "", running = true),
        )
        assertFalse("Blank text must not break inThinkingRun before tool-echo image", hasVisibleAssistantBody(blankBetweenToolAndEcho))
        val echoMsgs = listOf(ChatMessage("a_echo", ChatRole.Assistant, blankBetweenToolAndEcho))
        val echoPresentations = computeTurnPresentations(echoMsgs, generating = true)
        assertTrue(
            "Turn header process pill must stay active during tool-echo image loop",
            hasActiveTurnHeaderProcess(echoPresentations, echoMsgs, generating = true, newerCount = 0),
        )

        // Positive counterexamples: standalone image before any thinking/tool, and explicit reply image after tool.
        assertTrue(hasVisibleAssistantBody(listOf(ChatMessagePart.Image("file:///standalone.png"))))
        val replyImageAfterTool = listOf(
            ChatMessagePart.Tool("media_generate_image", "ok", running = false),
            ChatMessagePart.Image("file:///media/${AttachmentPaths.ReplyImagePrefix}out.png"),
        )
        assertTrue("Reply image must count as visible assistant body even after tool", hasVisibleAssistantBody(replyImageAfterTool))

        // Negative counterexample 2: failed / receipt-less media_generate_video & media_generate_image_advanced.
        val receiptLessVideo = ChatMessagePart.Tool("media_generate_video", "Error: quota exceeded", running = false)
        val wrongJsonKeyVideo = ChatMessagePart.Tool("media_generate_video", """{"id":"v1"}""", running = false)
        val emptyReceiptImage = ChatMessagePart.Tool("media_generate_image_advanced", """{"task_id":"  "}""", running = false)
        assertFalse(isCompletedMediaTaskTool(receiptLessVideo))
        assertFalse(isCompletedMediaTaskTool(wrongJsonKeyVideo))
        assertFalse(isCompletedMediaTaskTool(emptyReceiptImage))
        assertFalse(hasVisibleAssistantBody(listOf(receiptLessVideo)))
        assertFalse(hasVisibleAssistantBody(listOf(wrongJsonKeyVideo)))
        assertFalse(hasVisibleAssistantBody(listOf(emptyReceiptImage)))

        // Positive: valid Rust wire receipts (BACKGROUNDED + jobId, camelCase taskId + terminal footer, plain text task_id).
        val bgVideo = ChatMessagePart.Tool(
            name = "media_generate_video",
            content = "✅ 已提交后台视频生成任务。\ntask_id: vid-bg-1\nprofile: Seedance\nphase: queued",
            running = true,
            status = com.mine.mio.core.model.ToolCallStatus.BACKGROUNDED,
            jobId = "vid-bg-1",
        )
        val bgImage = ChatMessagePart.Tool(
            name = "media_generate_image_advanced",
            content = """{"taskId":"img-bg-1","status":"running"}""",
            running = true,
            status = com.mine.mio.core.model.ToolCallStatus.BACKGROUNDED,
            jobId = "img-bg-1",
        )
        val validVideo = ChatMessagePart.Tool(
            name = "media_generate_video",
            content = "✅ 已提交后台视频生成任务。\ntask_id: vid-42\nphase: queued\n\n[后台视频终态: completed] 已完成",
            running = false,
        )
        val validImage = ChatMessagePart.Tool(
            name = "media_generate_image_advanced",
            content = """{"taskId":"img-42","status":"running"}""" + "\n\n[后台绘图终态: succeeded] 完成",
            running = false,
        )
        assertTrue(isCompletedMediaTaskTool(bgVideo))
        assertTrue(isCompletedMediaTaskTool(bgImage))
        assertTrue(isCompletedMediaTaskTool(validVideo))
        assertTrue(isCompletedMediaTaskTool(validImage))
        assertTrue(hasVisibleAssistantBody(listOf(bgVideo)))
        assertTrue(hasVisibleAssistantBody(listOf(bgImage)))
        assertTrue(hasVisibleAssistantBody(listOf(validVideo)))
        assertTrue(hasVisibleAssistantBody(listOf(validImage)))
    }

    @Test
    fun receiptLessCompletedMediaToolRendersCleanCompactBubbleWithoutDanglingBody() {
        val message = ChatMessage(
            id = "a_failed_video",
            role = ChatRole.Assistant,
            parts = listOf(
                ChatMessagePart.Tool("media_generate_video", "Error: backend timeout", running = false),
            ),
        )
        compose.setContent {
            MioTheme {
                Box(Modifier.width(393.dp)) {
                    MessageBubble(
                        message = message,
                        versions = null,
                        onRegenerate = {},
                        onSwipeVersion = { _, _ -> },
                        onDelete = {},
                        onEdit = { _, _ -> },
                        config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, tokenStats = false),
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(turnProcessPillTag("a_failed_video")).assertIsDisplayed()
        compose.onNodeWithText("1 个工具").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("视频", substring = true).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun tailIndicatorYieldsToActiveHeaderPillUnlessRetryingOrCompacting() {
        val msgs = listOf(
            ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("开始"))),
            ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Tool("read_file", "", running = true))),
        )
        val presentations = computeTurnPresentations(msgs, generating = true)
        assertTrue(hasActiveTurnHeaderProcess(presentations, msgs, generating = true, newerCount = 0))
        assertFalse(hasActiveTurnHeaderProcess(presentations, msgs, generating = false, newerCount = 0))
        assertFalse(hasActiveTurnHeaderProcess(presentations, msgs, generating = true, newerCount = 1))
    }

    @Test
    fun sheetSurvivesLazySessionAdoptionAndColdRestoreButClosesOnSwitchOrConfirmedDeletion() {
        // Pure state-transition contract for session changes.
        assertEquals("a1", resolveSheetMessageAfterSessionChange("a1", previousSessionId = null, nextSessionId = "sess-1"))
        assertEquals("a1", resolveSheetMessageAfterSessionChange("a1", previousSessionId = "sess-1", nextSessionId = "sess-1"))
        assertNull(resolveSheetMessageAfterSessionChange("a1", previousSessionId = "sess-1", nextSessionId = "sess-2"))
        assertNull(resolveSheetMessageAfterSessionChange("a1", previousSessionId = "sess-1", nextSessionId = null))

        val initialMsg = ChatMessage(
            "a1",
            ChatRole.Assistant,
            listOf(ChatMessagePart.Tool("read_file", "ok", running = true)),
        )
        val updatedMsg = ChatMessage(
            "a1",
            ChatRole.Assistant,
            listOf(
                ChatMessagePart.Tool("read_file", "ok", running = false),
                ChatMessagePart.Tool("run_tests", "", running = true),
            ),
        )
        val pages = MutableStateFlow<Map<String, PreparedChatContent>>(
            mapOf("" to PreparedChatContent(listOf(initialMsg), emptyMap(), emptyMap(), hasOlder = false, newerCount = 0)),
        )
        var sessionId by mutableStateOf<String?>(null)
        var sessionLoading by mutableStateOf(false)
        var activeSheetId by mutableStateOf<String?>("a1")
        var dismissCount = 0

        compose.setContent {
            MioTheme {
                var lastSid by remember { mutableStateOf(sessionId) }
                if (sessionId != lastSid) {
                    activeSheetId = resolveSheetMessageAfterSessionChange(activeSheetId, lastSid, sessionId)
                    lastSid = sessionId
                }
                val id = activeSheetId
                if (id != null) {
                    ProcessExecutionSheetHost(
                        messageId = id,
                        sessionId = sessionId,
                        generating = true,
                        sessionLoading = sessionLoading,
                        preparedPagesFlow = pages,
                        displayConfig = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false),
                        onDismiss = {
                            dismissCount++
                            activeSheetId = null
                        },
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(ProcessExecutionSheetTag).assertIsDisplayed()
        compose.onNodeWithText("工具：read_file").assertIsDisplayed()

        // (a) Lazy new-chat adoption (null -> "sess-1") before preparedPages migrates keeps sheet open!
        compose.runOnIdle { sessionId = "sess-1" }
        compose.waitForIdle()
        assertEquals("Lazy adoption null -> sess-1 must NOT dismiss sheet", 0, dismissCount)
        compose.onNodeWithTag(ProcessExecutionSheetTag).assertIsDisplayed()

        // (b) Cold restore / LRU eviction (page == null) & sessionLoading == true must wait without dismissing.
        compose.runOnIdle {
            sessionLoading = true
            pages.value = emptyMap()
        }
        compose.waitForIdle()
        assertEquals("Cold restore / missing page must NOT auto-dismiss sheet", 0, dismissCount)
        assertEquals("a1", activeSheetId)

        // (c) Page arrives with a STALE PreparedMessage (holding old initialMsg) next to newer updatedMsg:
        // stale prepared must be rejected via matchesDisplay so live step `run_tests` renders!
        val stalePrepared = PreparedMessage.plain(initialMsg, markdownEnabled = true, latexEnabled = false)
        compose.runOnIdle {
            sessionLoading = false
            pages.value = mapOf(
                "sess-1" to PreparedChatContent(
                    messages = listOf(updatedMsg),
                    versions = emptyMap(),
                    bodies = mapOf("a1" to stalePrepared),
                    hasOlder = false,
                    newerCount = 0,
                ),
            )
        }
        compose.waitForIdle()
        compose.onNodeWithTag(ProcessExecutionSheetTag).assertIsDisplayed()
        compose.onNodeWithText("工具：run_tests").assertIsDisplayed()

        // (d) Confirmed deletion on loaded page (!sessionLoading && page != null && message == null) dismisses cleanly.
        compose.runOnIdle {
            pages.value = mapOf(
                "sess-1" to PreparedChatContent(emptyList(), emptyMap(), emptyMap(), hasOlder = false, newerCount = 0),
            )
        }
        compose.waitForIdle()
        assertEquals("Deleted message on ready page must dismiss sheet cleanly", 1, dismissCount)
        assertNull(activeSheetId)

        // (e) Re-open on sess-1, then switch sess-1 -> sess-2 -> closes immediately.
        compose.runOnIdle {
            pages.value = mapOf(
                "sess-1" to PreparedChatContent(listOf(updatedMsg), emptyMap(), emptyMap(), hasOlder = false, newerCount = 0),
            )
            activeSheetId = "a1"
        }
        compose.waitForIdle()
        compose.onNodeWithTag(ProcessExecutionSheetTag).assertIsDisplayed()
        compose.runOnIdle { sessionId = "sess-2" }
        compose.waitForIdle()
        assertNull("Switching from sess-1 to sess-2 must close sheet", activeSheetId)
        assertTrue(compose.onAllNodesWithTag(ProcessExecutionSheetTag).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun processExecutionSheetScrollsCleanlyAndDetachesAutoFollowOnManualUpwardScroll() {
        var stepCount by mutableStateOf(40)
        var dismissCount = 0

        compose.setContent {
            MioTheme {
                val parts = (1..stepCount).map { idx ->
                    ChatMessagePart.Tool("step_$idx", "ok_$idx", running = idx == stepCount, toolCallId = "c-$idx")
                }
                Box(Modifier.width(393.dp).height(760.dp)) {
                    ProcessExecutionSheet(
                        messageId = "a_scroll",
                        timeline = extractAssistantProcessTimeline(parts),
                        isLiveStreaming = true,
                        onDismiss = { dismissCount++ },
                    )
                }
            }
        }
        compose.mainClock.advanceTimeBy(400L)
        compose.waitForIdle()

        // Live auto-follow starts at bottom (step_40 visible).
        val scrollAtBottom = sheetListScrollValue()
        assertTrue("Live sheet with 40 steps should auto-follow below top: $scrollAtBottom", scrollAtBottom > 0f)

        // Manual upward scroll inside scrolled LazyColumn (doesn't hit index 0): detaches auto-follow
        // and must NOT prematurely dismiss the M3 1.5 ModalBottomSheet.
        compose.onNodeWithTag(ProcessExecutionSheetListTag).performTouchInput {
            swipeDown(startY = height * 0.25f, endY = height * 0.65f, durationMillis = 350)
        }
        compose.waitForIdle()
        val afterManualUp = sheetListScrollValue()
        assertTrue(
            "Manual drag down inside scrolled list must scroll up without hitting top: before=$scrollAtBottom after=$afterManualUp",
            afterManualUp > 0f && afterManualUp < scrollAtBottom,
        )
        assertEquals("Scrolled LazyColumn drag must not dismiss sheet", 0, dismissCount)
        compose.onNodeWithTag(ProcessExecutionSheetTag).assertIsDisplayed()

        // Appending a new live step (#41) must NOT yank the detached reader back to bottom.
        compose.runOnIdle { stepCount = 41 }
        compose.mainClock.advanceTimeBy(400L)
        compose.waitForIdle()
        val afterAppend = sheetListScrollValue()
        assertEquals("Manual upward scroll must detach live auto-follow", afterManualUp, afterAppend, 2f)

        // First swipeUp expands the M3 1.5 sheet from PartiallyExpanded (50%) to Expanded (95%);
        // second swipeUp scrolls the LazyColumn forward once at 95% detent.
        val sheetTopBeforeExpand = compose.onNodeWithTag(ProcessExecutionSheetTag).getUnclippedBoundsInRoot().top.value
        compose.onNodeWithTag(ProcessExecutionSheetListTag).performTouchInput {
            swipeUp(startY = height * 0.70f, endY = height * 0.20f, durationMillis = 300)
        }
        compose.waitForIdle()
        val sheetTopAfterExpand = compose.onNodeWithTag(ProcessExecutionSheetTag).getUnclippedBoundsInRoot().top.value
        assertTrue(
            "First swipeUp should expand sheet toward 95% detent: before=$sheetTopBeforeExpand after=$sheetTopAfterExpand",
            sheetTopAfterExpand < sheetTopBeforeExpand,
        )
        compose.onNodeWithTag(ProcessExecutionSheetListTag).performTouchInput {
            swipeUp(startY = height * 0.70f, endY = height * 0.20f, durationMillis = 300)
        }
        compose.waitForIdle()
        val afterSwipeUp = sheetListScrollValue()
        assertTrue("Second swipeUp at Expanded detent must scroll list forward: before=$afterAppend after=$afterSwipeUp", afterSwipeUp > afterAppend)
        assertEquals(0, dismissCount)
        compose.onNodeWithTag(ProcessExecutionSheetTag).assertIsDisplayed()
    }

    @Test
    fun switchingMessageIdKeepsManualUpwardScrollAutoFollowDetachWiredToCurrentMessage() {
        var currentMessageId by mutableStateOf("a_first")
        var stepCount by mutableStateOf(40)

        compose.setContent {
            MioTheme {
                val parts = (1..stepCount).map { idx ->
                    ChatMessagePart.Tool("step_$idx", "ok_$idx", running = idx == stepCount, toolCallId = "c-$idx")
                }
                Box(Modifier.width(393.dp).height(760.dp)) {
                    ProcessExecutionSheet(
                        messageId = currentMessageId,
                        timeline = extractAssistantProcessTimeline(parts),
                        isLiveStreaming = true,
                        onDismiss = {},
                    )
                }
            }
        }
        compose.mainClock.advanceTimeBy(400L)
        compose.waitForIdle()

        // Switch messageId while sheet stays mounted -> autoFollow MutableState re-initializes for a_second.
        compose.runOnIdle { currentMessageId = "a_second" }
        compose.mainClock.advanceTimeBy(400L)
        compose.waitForIdle()

        val scrollAtBottom = sheetListScrollValue()
        assertTrue("Second message should start auto-following at bottom: $scrollAtBottom", scrollAtBottom > 0f)

        compose.onNodeWithTag(ProcessExecutionSheetListTag).performTouchInput {
            swipeDown(startY = height * 0.25f, endY = height * 0.65f, durationMillis = 350)
        }
        compose.waitForIdle()
        val afterManualUp = sheetListScrollValue()
        assertTrue("Manual upward scroll must move away from bottom", afterManualUp < scrollAtBottom)

        compose.runOnIdle { stepCount = 41 }
        compose.mainClock.advanceTimeBy(400L)
        compose.waitForIdle()
        assertEquals(
            "Manual upward scroll after messageId switch must detach current message's autoFollow",
            afterManualUp,
            sheetListScrollValue(),
            2f,
        )
    }

    private fun sheetListScrollValue(): Float =
        compose.onNodeWithTag(ProcessExecutionSheetListTag)
            .fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange]
            .value()
}
