package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.command.SlashCommand
import com.mine.mio.core.domain.command.SlashCommandResult
import com.mine.mio.core.domain.command.SlashCommandSource
import com.mine.mio.core.domain.session.AgentRetry
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.NativeSearchReport
import com.mine.mio.core.model.NativeWebSearch
import com.mine.mio.feature.chat.LruMap
import com.mine.mio.feature.chat.composer.LiveExecutionPill
import com.mine.mio.feature.chat.composer.LiveExecutionPillHost
import com.mine.mio.feature.chat.composer.LiveExecutionPillTag
import com.mine.mio.feature.chat.composer.SlashCommandPopup
import com.mine.mio.feature.chat.composer.isSlashPopupVisible
import com.mine.mio.feature.chat.message.parts.LocalOpenProcessSheet
import com.mine.mio.feature.chat.message.parts.ProcessExecutionSheet
import com.mine.mio.feature.chat.message.parts.ProcessExecutionSheetHost
import com.mine.mio.feature.chat.message.parts.ProcessExecutionSheetListTag
import com.mine.mio.feature.chat.message.parts.ProcessExecutionSheetTag
import com.mine.mio.feature.chat.message.parts.ProcessTimelineEntry
import com.mine.mio.feature.chat.message.parts.ProcessTriggerRow
import com.mine.mio.feature.chat.message.parts.SegmentActivity
import com.mine.mio.feature.chat.message.parts.extractAssistantProcessTimeline
import com.mine.mio.feature.chat.message.parts.hasVisibleAssistantBody
import com.mine.mio.feature.chat.message.parts.processTriggerRowTag
import com.mine.mio.feature.chat.message.parts.resolveLiveProcessTarget
import com.mine.mio.feature.chat.pipeline.PreparedChatContent
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AndroidMuseExecutionSheetTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun hasVisibleAssistantBodyCoversEverySealedChatMessagePartSubtype() {
        // Negative cases: empty, blank text, thinking, hook, running/non-media tools
        assertFalse(hasVisibleAssistantBody(emptyList()))
        assertFalse(hasVisibleAssistantBody(listOf(ChatMessagePart.Text("   \n\t  "))))
        assertFalse(hasVisibleAssistantBody(listOf(ChatMessagePart.Thinking("reasoning"))))
        assertFalse(hasVisibleAssistantBody(listOf(ChatMessagePart.Hook("h1", "turn/before", "Hook"))))
        assertFalse(hasVisibleAssistantBody(listOf(ChatMessagePart.Tool("read_file", "", running = true))))
        assertFalse(hasVisibleAssistantBody(listOf(ChatMessagePart.Tool("read_file", "ok", running = false))))
        assertFalse(hasVisibleAssistantBody(listOf(ChatMessagePart.Tool("generate_video", "", running = true))))
        assertFalse(hasVisibleAssistantBody(listOf(ChatMessagePart.Tool("generate_image_advanced", "", running = true))))
        assertFalse(hasVisibleAssistantBody(listOf(ChatMessagePart.Tool("get_video_task", "{}", running = false))))
        assertFalse(hasVisibleAssistantBody(listOf(ChatMessagePart.Tool("get_image_task", "{}", running = false))))

        // Positive cases: every body-producing subtype + completed media-task tools
        assertTrue(hasVisibleAssistantBody(listOf(ChatMessagePart.Text("answer"))))
        assertTrue(hasVisibleAssistantBody(listOf(ChatMessagePart.Image("file:///a.png"))))
        assertTrue(hasVisibleAssistantBody(listOf(ChatMessagePart.Document("file:///a.pdf", "a.pdf"))))
        assertTrue(hasVisibleAssistantBody(listOf(ChatMessagePart.A2ui("<a2ui-json>{}</a2ui-json>"))))
        assertTrue(hasVisibleAssistantBody(listOf(ChatMessagePart.McpApp("srv", "tool", "ui://x"))))
        assertTrue(hasVisibleAssistantBody(listOf(ChatMessagePart.Summary("sum", "m1", "m2"))))
        assertTrue(
            hasVisibleAssistantBody(
                listOf(ChatMessagePart.WebSearch(NativeSearchReport(NativeWebSearch.OPENAI, running = false, used = true))),
            ),
        )
        assertTrue(hasVisibleAssistantBody(listOf(ChatMessagePart.Deliverable("file:///out.txt", "report"))))
        assertTrue(hasVisibleAssistantBody(listOf(ChatMessagePart.Tool("generate_video", "{\"task_id\":\"v1\"}", running = false))))
        assertTrue(hasVisibleAssistantBody(listOf(ChatMessagePart.Tool("generate_image_advanced", "{\"task_id\":\"i1\"}", running = false))))
    }

    @Test
    fun extractAssistantProcessTimelineUnifiesInterleavedTurnsWithUniqueKeysAndProseMarkers() {
        val proseOnly = extractAssistantProcessTimeline(listOf(ChatMessagePart.Text("纯正文")))
        assertFalse(proseOnly.hasProcess)
        assertTrue(proseOnly.entries.isEmpty())

        // Interleaved: prose -> tool -> prose -> thinking + tool(same name!) + failed hook -> final prose
        val interleaved = extractAssistantProcessTimeline(
            listOf(
                ChatMessagePart.Text("先检查仓库配置。\n第二行细节"),
                ChatMessagePart.Tool("read_file", "cfg", running = false, toolCallId = "c1"),
                ChatMessagePart.Text("配置正常，再跑一次检查。"),
                ChatMessagePart.Thinking("核对第二段", createdAt = 1_000L, finishedAt = 3_500L),
                ChatMessagePart.Tool("read_file", "", running = true, toolCallId = "c2"),
                ChatMessagePart.Hook("h.guard", "turn/before", "合规检查", "blocked", status = "failed", running = false),
                ChatMessagePart.Text("最终总结不应产生尾部 ProseMarker。"),
            ),
        )
        assertTrue(interleaved.hasProcess)
        assertEquals(2.5f, interleaved.thinkingSeconds, 0.001f)
        assertEquals(1, interleaved.thinkingCount)
        assertEquals(2, interleaved.toolCount)
        assertEquals(1, interleaved.hookCount)
        assertEquals("read_file", interleaved.runningToolName)
        assertTrue(interleaved.hasRunningStep)
        assertTrue(interleaved.hasFailedStep)
        assertEquals(SegmentActivity.Tooling("read_file"), interleaved.activity)

        // Exact chronological entries: ProseMarker -> Tool(0) -> ProseMarker -> Think -> Tool(1) -> Hook (NO trailing ProseMarker)
        assertEquals(6, interleaved.entries.size)
        assertTrue(interleaved.entries[0] is ProcessTimelineEntry.ProseMarker)
        assertTrue(interleaved.entries[1] is ProcessTimelineEntry.Step)
        assertTrue(interleaved.entries[2] is ProcessTimelineEntry.ProseMarker)
        assertTrue(interleaved.entries[3] is ProcessTimelineEntry.Step)
        assertTrue(interleaved.entries[4] is ProcessTimelineEntry.Step)
        assertTrue(interleaved.entries[5] is ProcessTimelineEntry.Step)
        assertEquals(interleaved.entries.size, interleaved.entries.map { it.key }.toSet().size)
        assertNotEquals(interleaved.entries[1].key, interleaved.entries[4].key)

        // Pure tool-only turn has thinkingCount == 0
        val pureTool = extractAssistantProcessTimeline(
            listOf(
                ChatMessagePart.Tool("web_search", "res1", running = false),
                ChatMessagePart.Tool("read_file", "res2", running = false),
            ),
        )
        assertTrue(pureTool.hasProcess)
        assertEquals(0, pureTool.thinkingCount)
        assertEquals(2, pureTool.toolCount)
        assertFalse(pureTool.hasRunningStep)
    }

    @Test
    fun topStageAnchorZeroPxSentinelNeverFalselyUnpinsMeasuredProcessOnlyRow() {
        val anchor = TopStageAnchor()
        assertEquals(UnmeasuredNaturalHeightPx, anchor.lastRowNaturalHeightPx)
        anchor.beginPin("u1", initialStageHeightPx = 700, viewportEndOffsetPx = 900)
        assertEquals(UnmeasuredNaturalHeightPx, anchor.lastRowNaturalHeightPx)
        anchor.finishProgrammaticScroll("u1", userReleased = false)

        // Measured 0px active process-only assistant row sits inside stage minHeight: must NOT falsely unpin.
        anchor.lastRowNaturalHeightPx = 0
        val layout = fakeLayoutInfo(1000, 100, 200, listOf(FakeListItem(0, 0, 80), FakeListItem(1, 80, 620)))
        assertTrue(anchor.holdsTailInStage(layout, baseBottomPaddingPx = 200f))
        assertNull(anchor.onLayout(layout, baseBottomPaddingPx = 200f, anchorRowIndex = 0, peekMaxPx = 240))
        assertTrue("Genuinely measured 0px process-only row must stay pinned", anchor.pinned)

        // Even during keyboard-open transient minHeight shrink, 0px row must not be treated as genuine overflow.
        val shrunkLayout = fakeLayoutInfo(1000, 100, 450, listOf(FakeListItem(0, 0, 80), FakeListItem(1, 80, 620)))
        anchor.onLayout(shrunkLayout, baseBottomPaddingPx = 450f, anchorRowIndex = 0, peekMaxPx = 240)
        assertTrue("0px row must survive keyboard shrink without false unpin", anchor.pinned)

        anchor.clear()
        assertEquals(UnmeasuredNaturalHeightPx, anchor.lastRowNaturalHeightPx)
    }

    @Test
    fun topStageAnchorPinnedHandoffKeepsAnchorStationaryAcrossThinkingToolAndFirstText() {
        val history = (0 until 10).map { i ->
            ChatMessage(
                id = "h$i",
                role = if (i % 2 == 0) ChatRole.User else ChatRole.Assistant,
                parts = listOf(ChatMessagePart.Text("历史消息内容第 $i 条，用来撑开多屏列表。")),
            )
        }
        val userPrompt = ChatMessage("u_pin", ChatRole.User, listOf(ChatMessagePart.Text("PINNED_PROMPT_MARKER")))
        var messages by mutableStateOf(history)
        var generating by mutableStateOf(false)
        var sentId by mutableStateOf<String?>(null)

        compose.setContent {
            MioTheme {
                Box(Modifier.width(393.dp).height(700.dp)) {
                    MessageList(
                        messages = messages,
                        generation = MessageGenerationState(generating = generating),
                        innerPadding = PaddingValues(bottom = 80.dp),
                        contentTopInset = 48.dp,
                        sessionId = "s-pin-handoff",
                        sentMessageId = sentId,
                        config = MessageDisplayConfig(
                            markdownEnabled = true,
                            latexEnabled = false,
                            avatarSurge = false,
                            autoScroll = true,
                            pinUserMessage = true,
                        ),
                    )
                }
            }
        }
        compose.waitForIdle()

        // 1) Send user prompt + streaming Thinking (assistant bubble = 0px in main feed)
        compose.runOnIdle {
            generating = true
            sentId = userPrompt.id
            messages = history + userPrompt + ChatMessage(
                "a_pin",
                ChatRole.Assistant,
                listOf(ChatMessagePart.Thinking("深度思考第一阶段")),
            )
        }
        compose.mainClock.advanceTimeBy(400L)
        compose.waitForIdle()

        val anchorTopThinking = compose.onNodeWithText("PINNED_PROMPT_MARKER").getUnclippedBoundsInRoot().top.value

        // 2) Tool call arrives (still 0px in main feed)
        compose.runOnIdle {
            messages = history + userPrompt + ChatMessage(
                "a_pin",
                ChatRole.Assistant,
                listOf(
                    ChatMessagePart.Thinking("深度思考第一阶段", createdAt = 1_000L, finishedAt = 2_000L),
                    ChatMessagePart.Tool("read_file", "", running = true, toolCallId = "t1"),
                ),
            )
        }
        compose.mainClock.advanceTimeBy(200L)
        compose.waitForIdle()
        val anchorTopTool = compose.onNodeWithText("PINNED_PROMPT_MARKER").getUnclippedBoundsInRoot().top.value
        assertTrue(
            "Anchor offset drift during Thinking -> Tool must stay <= 1dp: before=$anchorTopThinking after=$anchorTopTool",
            abs(anchorTopTool - anchorTopThinking) <= 1f,
        )

        // 3) First visible Text arrives: bubble reveals in place, anchor offset must stay stationary (zero overshoot)
        compose.runOnIdle {
            messages = history + userPrompt + ChatMessage(
                "a_pin",
                ChatRole.Assistant,
                listOf(
                    ChatMessagePart.Thinking("深度思考第一阶段", createdAt = 1_000L, finishedAt = 2_000L),
                    ChatMessagePart.Tool("read_file", "ok", running = false, toolCallId = "t1"),
                    ChatMessagePart.Text("FIRST_VISIBLE_BODY_TEXT"),
                ),
            )
        }
        compose.mainClock.advanceTimeBy(300L)
        compose.waitForIdle()
        val anchorTopText = compose.onNodeWithText("PINNED_PROMPT_MARKER").getUnclippedBoundsInRoot().top.value
        compose.onNodeWithText("FIRST_VISIBLE_BODY_TEXT").assertIsDisplayed()
        assertTrue(
            "Anchor offset drift during Tool -> Text handoff must stay <= 1dp: before=$anchorTopThinking after=$anchorTopText",
            abs(anchorTopText - anchorTopThinking) <= 1f,
        )
    }

    @Test
    fun scrolledUpReadingFreezePreservesExactPositionAcrossThinkingToTextTransition() {
        val history = (0 until 18).map { i ->
            ChatMessage(
                id = "m$i",
                role = if (i % 2 == 0) ChatRole.User else ChatRole.Assistant,
                parts = listOf(ChatMessagePart.Text("HISTORY_ROW_$i " + "详细对话内容用于撑开多屏历史记录。".repeat(3))),
            )
        }
        var messages by mutableStateOf(
            history + ChatMessage("a_live", ChatRole.Assistant, listOf(ChatMessagePart.Thinking("正在后台思考"))),
        )
        var generating by mutableStateOf(true)
        lateinit var root: RootForTest

        compose.setContent {
            val view = LocalView.current as RootForTest
            SideEffect { root = view }
            MioTheme {
                Box(Modifier.width(393.dp).height(700.dp)) {
                    MessageList(
                        messages = messages,
                        generation = MessageGenerationState(generating = generating),
                        innerPadding = PaddingValues(bottom = 80.dp),
                        sessionId = "s-detached-freeze",
                        config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, avatarSurge = false),
                    )
                }
            }
        }
        compose.waitForIdle()

        // Drag away from bottom to enter Detached reading state.
        val list = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
        repeat(3) {
            list.performTouchInput { swipeDown() }
            compose.waitForIdle()
        }
        compose.onNodeWithContentDescription("回到底部").assertIsDisplayed()
        val scrollBefore = readVerticalScroll(root)

        // Transition Thinking -> long Text while detached: scroll position must freeze (0px jump).
        compose.runOnIdle {
            messages = history + ChatMessage(
                "a_live",
                ChatRole.Assistant,
                listOf(
                    ChatMessagePart.Thinking("正在后台思考", createdAt = 1_000L, finishedAt = 3_000L),
                    ChatMessagePart.Text((1..12).joinToString("\n\n") { "新到达正文段落 #$it" }),
                ),
            )
        }
        compose.mainClock.advanceTimeBy(300L)
        compose.waitForIdle()
        val scrollAfterText = readVerticalScroll(root)
        assertEquals("Detached reading offset must freeze on Thinking -> Text", scrollBefore.first, scrollAfterText.first, 0.5f)

        compose.runOnIdle { generating = false }
        compose.mainClock.advanceTimeBy(200L)
        compose.waitForIdle()
        val scrollAfterFinish = readVerticalScroll(root)
        assertEquals("Detached reading offset must stay frozen on completion", scrollBefore.first, scrollAfterFinish.first, 0.5f)
    }

    @Test
    fun bottomFollowHandoffSettlesWithin8PxWhenThinkingTransitionsToLongText() {
        val u1 = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("开始长回答")))
        var messages by mutableStateOf(
            listOf(u1, ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Thinking("先构思结构")))),
        )
        lateinit var root: RootForTest

        compose.setContent {
            val view = LocalView.current as RootForTest
            SideEffect { root = view }
            MioTheme {
                Box(Modifier.width(393.dp).height(640.dp)) {
                    MessageList(
                        messages = messages,
                        generation = MessageGenerationState(generating = true),
                        innerPadding = PaddingValues(bottom = 80.dp),
                        sessionId = "s-bottom-follow",
                        config = MessageDisplayConfig(
                            markdownEnabled = true,
                            latexEnabled = false,
                            avatarSurge = false,
                            autoScroll = true,
                            pinUserMessage = false,
                        ),
                    )
                }
            }
        }
        compose.waitForIdle()

        compose.runOnIdle {
            messages = listOf(
                u1,
                ChatMessage(
                    "a1",
                    ChatRole.Assistant,
                    listOf(
                        ChatMessagePart.Thinking("先构思结构", createdAt = 1_000L, finishedAt = 2_000L),
                        ChatMessagePart.Text((1..22).joinToString("\n\n") { "第 $it 段跟底长正文，用于验证从纯思考切换到正文后稳贴底部。" }),
                    ),
                ),
            )
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("第 22 段", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.mainClock.advanceTimeBy(600L)
        compose.waitForIdle()

        val axis = readVerticalScroll(root)
        assertTrue("Expected scrollable long reply: $axis", axis.second > 0f)
        assertTrue(
            "Bottom-follow handoff must settle within 8px of bottom anchor: $axis",
            axis.second - axis.first <= 8f,
        )
        assertTrue(
            "Following state must not show jump-to-bottom FAB",
            compose.onAllNodesWithContentDescription("回到底部").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun completedToolOnlyTurnUnmountsPillRendersCompactBubbleAndOpensSheet() {
        val u1 = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("只调工具检查文件")))
        var generating by mutableStateOf(true)
        var messages by mutableStateOf(
            listOf(
                u1,
                ChatMessage("a_tool", ChatRole.Assistant, listOf(ChatMessagePart.Tool("read_file", "", running = true))),
            ),
        )
        var openSheetId by mutableStateOf<String?>(null)

        compose.setContent {
            MioTheme {
                val liveTarget = resolveLiveProcessTarget(generating = generating, messages = messages)
                CompositionLocalProvider(LocalOpenProcessSheet provides { openSheetId = it }) {
                    Box(Modifier.width(393.dp).height(700.dp)) {
                        MessageList(
                            messages = messages,
                            generation = MessageGenerationState(generating = generating),
                            innerPadding = PaddingValues(bottom = 80.dp),
                            sessionId = "s-tool-only",
                            config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, avatarSurge = false),
                        )
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomStart) {
                            LiveExecutionPill(target = liveTarget, hazeState = null, onOpenSheet = { openSheetId = it })
                        }
                        val sheetMsg = messages.firstOrNull { it.id == openSheetId }
                        if (sheetMsg != null) {
                            ProcessExecutionSheet(
                                messageId = sheetMsg.id,
                                timeline = extractAssistantProcessTimeline(sheetMsg.parts),
                                isLiveStreaming = generating,
                                onDismiss = { openSheetId = null },
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        // While running: LiveExecutionPill visible, no bubble trigger row in main feed.
        compose.onNodeWithTag(LiveExecutionPillTag).assertIsDisplayed()
        assertTrue(compose.onAllNodesWithTag(processTriggerRowTag("a_tool")).fetchSemanticsNodes().isEmpty())

        // Finish tool-only turn with zero prose: pill unmounts, compact bubble renders with ProcessTriggerRow + MessageActions.
        compose.runOnIdle {
            generating = false
            messages = listOf(
                u1,
                ChatMessage(
                    "a_tool",
                    ChatRole.Assistant,
                    listOf(ChatMessagePart.Tool("read_file", "{\"ok\":true}", arguments = "{\"p\":\"a.kt\"}", running = false)),
                ),
            )
        }
        compose.mainClock.advanceTimeBy(300L)
        compose.waitForIdle()

        assertTrue(compose.onAllNodesWithTag(LiveExecutionPillTag).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag(processTriggerRowTag("a_tool")).assertIsDisplayed()
        compose.onNodeWithText("已调用 1 个工具").assertIsDisplayed()
        // Both user message u1 and completed tool-only assistant message a_tool render MessageActions (2 regenerate buttons).
        assertEquals(2, compose.onAllNodesWithContentDescription("重新生成").fetchSemanticsNodes().size)

        // Tapping compact bubble's ProcessTriggerRow opens ProcessExecutionSheet.
        compose.onNodeWithTag(processTriggerRowTag("a_tool")).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(ProcessExecutionSheetTag).assertIsDisplayed()
        compose.onNodeWithText("工具：read_file").assertIsDisplayed()
    }

    @Test
    fun singleLiveChromeNonCollisionYieldingAndInterleavedInPlaceUpdate() {
        val history = (0 until 14).map { i ->
            ChatMessage(
                id = "h$i",
                role = if (i % 2 == 0) ChatRole.User else ChatRole.Assistant,
                parts = listOf(ChatMessagePart.Text("背景对话 #$i " + "占位文字保证列表可滚动以触发回底按钮。".repeat(3))),
            )
        }
        val pages = MutableStateFlow<Map<String, PreparedChatContent>>(
            mapOf("s-chrome" to PreparedChatContent(history, emptyMap(), emptyMap(), hasOlder = false, newerCount = 0)),
        )
        var generating by mutableStateOf(true)
        var awaitingFirstToken by mutableStateOf(true)
        var retrying by mutableStateOf<AgentRetry?>(null)
        var draft by mutableStateOf("")
        var suppressLivePill by mutableStateOf(false)
        var openSheetId by mutableStateOf<String?>(null)
        val slashCommands = listOf(
            SlashCommand("help", "查看全部命令", "/help", SlashCommandSource.BUILTIN, execute = { SlashCommandResult.Pass }),
        )

        compose.setContent {
            MioTheme {
                val currentPages by pages.collectAsState()
                val page = currentPages["s-chrome"]!!
                val slashPopupActive = remember(draft, slashCommands) { isSlashPopupVisible(draft, slashCommands) }
                val bottomBarSpace = 64.dp
                CompositionLocalProvider(LocalOpenProcessSheet provides { openSheetId = it }) {
                    Box(Modifier.width(393.dp).height(760.dp)) {
                        MessageList(
                            messages = page.messages,
                            preparedMessages = page.bodies,
                            generation = MessageGenerationState(
                                generating = generating,
                                awaitingFirstToken = awaitingFirstToken,
                                retrying = retrying,
                            ),
                            innerPadding = PaddingValues(bottom = bottomBarSpace),
                            sessionId = "s-chrome",
                            config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, avatarSurge = false),
                        )
                        // Exact ChatScaffoldContent floating overlay geometry above ComposerBar.
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(bottom = bottomBarSpace),
                            contentAlignment = Alignment.BottomCenter,
                        ) {
                            LiveExecutionPillHost(
                                generating = generating,
                                sessionId = "s-chrome",
                                preparedPagesFlow = pages,
                                suppressed = suppressLivePill || slashPopupActive,
                                hazeState = null,
                                retryLabel = retrying?.let { retryLabel(it.attempt, it.maxAttempts, it.reason) },
                                onOpenSheet = { openSheetId = it },
                                modifier = Modifier.align(Alignment.BottomStart),
                            )
                            Column(modifier = Modifier.fillMaxWidth()) {
                                SlashCommandPopup(
                                    draft = draft,
                                    commands = slashCommands,
                                    hazeState = null,
                                    onCommandClick = { _, _ -> },
                                )
                            }
                        }
                        val sheetId = openSheetId
                        if (sheetId != null) {
                            ProcessExecutionSheetHost(
                                messageId = sheetId,
                                sessionId = "s-chrome",
                                generating = generating,
                                preparedPagesFlow = pages,
                                contentCache = remember { LruMap(4) },
                                displayConfig = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, avatarSurge = false),
                                onDismiss = { openSheetId = null },
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        // Stage 1: awaiting first token -> TailGeneratingIndicator mounted, LiveExecutionPill NOT mounted.
        compose.onNodeWithTag(GeneratingIndicatorTag).assertIsDisplayed()
        assertTrue(compose.onAllNodesWithTag(LiveExecutionPillTag).fetchSemanticsNodes().isEmpty())

        // Stage 2: process-only streaming starts (even with retrying non-null!) -> LiveExecutionPill mounts,
        // TailGeneratingIndicator MUST NOT co-mount in the same frame!
        compose.runOnIdle {
            awaitingFirstToken = false
            retrying = AgentRetry(1, 3, "429", 1000L)
            pages.value = mapOf(
                "s-chrome" to PreparedChatContent(
                    history + ChatMessage("a_live", ChatRole.Assistant, listOf(ChatMessagePart.Tool("very_long_tool_name_for_horizontal_clearance_check", "", running = true))),
                    emptyMap(), emptyMap(), hasOlder = false, newerCount = 0,
                ),
            )
        }
        compose.mainClock.advanceTimeBy(300L)
        compose.waitForIdle()

        compose.onNodeWithTag(LiveExecutionPillTag).assertIsDisplayed()
        compose.onNodeWithText("正在重试 1/3 · 429").assertIsDisplayed()
        assertTrue(
            "TailGeneratingIndicator and LiveExecutionPill must NEVER co-mount in the same frame",
            compose.onAllNodesWithTag(GeneratingIndicatorTag).fetchSemanticsNodes().isEmpty(),
        )

        // Scroll up to reveal FollowFab while LiveExecutionPill is visible -> verify zero bounding-box intersection!
        val list = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
        repeat(3) {
            list.performTouchInput { swipeDown() }
            compose.waitForIdle()
        }
        compose.onNodeWithContentDescription("回到底部").assertIsDisplayed()
        val pillBounds = compose.onNodeWithTag(LiveExecutionPillTag).getUnclippedBoundsInRoot()
        val fabBounds = compose.onNodeWithContentDescription("回到底部").getUnclippedBoundsInRoot()
        assertTrue(
            "LiveExecutionPill ($pillBounds) must clear FollowFab ($fabBounds) horizontally by >= 8dp",
            pillBounds.right <= fabBounds.left - 8.dp,
        )

        // Yielding to ComposerTaskOverlayPanel (suppressLiveExecutionPill = true)
        compose.runOnIdle { suppressLivePill = true }
        compose.mainClock.advanceTimeBy(200L)
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithTag(LiveExecutionPillTag).fetchSemanticsNodes().isEmpty())

        // Restores when task overlay closes, then yields to SlashCommandPopup when draft starts with '/'
        compose.runOnIdle { suppressLivePill = false }
        compose.mainClock.advanceTimeBy(250L)
        compose.waitForIdle()
        compose.onNodeWithTag(LiveExecutionPillTag).assertIsDisplayed()

        compose.runOnIdle { draft = "/" }
        compose.mainClock.advanceTimeBy(200L)
        compose.waitForIdle()
        assertTrue(
            "LiveExecutionPill must yield when SlashCommandPopup is visible",
            compose.onAllNodesWithTag(LiveExecutionPillTag).fetchSemanticsNodes().isEmpty(),
        )

        // Clear slash draft and test interleaved turn (prose already visible + second tool running):
        // LiveExecutionPill MUST NOT re-mount; bubble's top ProcessTriggerRow updates in place!
        compose.runOnIdle {
            draft = ""
            retrying = null
            pages.value = mapOf(
                "s-chrome" to PreparedChatContent(
                    history + ChatMessage(
                        "a_live", ChatRole.Assistant,
                        listOf(ChatMessagePart.Text("已读完第一个文件，下面继续检索。"), ChatMessagePart.Tool("grep_workspace", "", running = true)),
                    ),
                    emptyMap(), emptyMap(), hasOlder = false, newerCount = 0,
                ),
            )
        }
        compose.mainClock.advanceTimeBy(250L)
        compose.waitForIdle()
        assertTrue(
            "Interleaved tool after visible prose must NOT re-mount LiveExecutionPill",
            compose.onAllNodesWithTag(LiveExecutionPillTag).fetchSemanticsNodes().isEmpty(),
        )
        // Jump to bottom to verify bubble's top ProcessTriggerRow shows the live running tool in-place.
        compose.onNodeWithContentDescription("回到底部").performClick()
        compose.mainClock.advanceTimeBy(300L)
        compose.waitForIdle()
        compose.onNodeWithTag(processTriggerRowTag("a_live")).assertIsDisplayed()
        compose.onNodeWithText("正在调用 grep_workspace").assertIsDisplayed()
    }

    @Test
    fun processExecutionSheetSupportsInlineAccordionAndReducedMotionStaticIndicators() {
        val timeline = extractAssistantProcessTimeline(
            listOf(
                ChatMessagePart.Thinking("FIRST_THINKING_BODY_DETAIL", createdAt = 1_000L, finishedAt = 2_400L),
                ChatMessagePart.Tool("read_file", """{"status":"ok","lines":42}""", """{"path":"Main.kt"}""", running = false, toolCallId = "call-1"),
                ChatMessagePart.Text("中间回复说明：即将执行第二步。"),
                ChatMessagePart.Tool("run_tests", "ALL_PASSED", """{"suite":"chat"}""", running = true, toolCallId = "call-2"),
            ),
        )
        var sheetOpen by mutableStateOf(true)
        var triggerClicked = false

        compose.setContent {
            MioTheme {
                CompositionLocalProvider(LocalReducedMotion provides true) {
                    Box(Modifier.width(393.dp).height(760.dp)) {
                        ProcessTriggerRow(
                            timeline = timeline,
                            messageId = "a_rm",
                            showBottomDivider = true,
                            onClick = { triggerClicked = true },
                        )
                        if (sheetOpen) {
                            ProcessExecutionSheet(
                                messageId = "a_rm",
                                timeline = timeline,
                                isLiveStreaming = true,
                                onDismiss = { sheetOpen = false },
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        // M3 1.5 sheet renders fixed header + single LazyColumn with steps and ProseMarker.
        compose.onNodeWithTag(ProcessExecutionSheetTag).assertIsDisplayed()
        compose.onNodeWithText("执行过程").assertIsDisplayed()
        compose.onNodeWithText("回复片段 · 中间回复说明：即将执行第二步。").assertIsDisplayed()

        // Inline accordion expansion for thinking step (no nested ModalBottomSheet).
        assertTrue(compose.onAllNodesWithText("FIRST_THINKING_BODY_DETAIL").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("思考了 1.4 秒").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("FIRST_THINKING_BODY_DETAIL").fetchSemanticsNodes().isNotEmpty()
        }
        compose.mainClock.advanceTimeBy(400L)
        compose.waitForIdle()
        compose.onNodeWithText("FIRST_THINKING_BODY_DETAIL").assertIsDisplayed()

        // Inline accordion expansion for tool step shows request/response sections inside same sheet.
        compose.onNodeWithText("工具：read_file").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("请求参数").assertIsDisplayed()
        compose.onNodeWithText("响应内容").assertIsDisplayed()

        // Scrolling inner LazyColumn keeps sheet mounted.
        compose.onNodeWithTag(ProcessExecutionSheetListTag).performTouchInput { swipeUp() }
        compose.waitForIdle()
        compose.onNodeWithTag(ProcessExecutionSheetTag).assertIsDisplayed()

        // Dismiss sheet and verify reduced-motion trigger row click still works cleanly.
        compose.runOnIdle { sheetOpen = false }
        compose.waitForIdle()
        compose.onNodeWithTag(processTriggerRowTag("a_rm")).assertIsDisplayed().performClick()
        assertTrue(triggerClicked)
    }

    private fun readVerticalScroll(root: RootForTest): Pair<Float, Float> {
        val all = mutableListOf<Pair<Float, Float>>()
        fun visit(node: SemanticsNode) {
            node.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.let {
                all += it.value() to it.maxValue()
            }
            node.children.forEach(::visit)
        }
        visit(root.semanticsOwner.unmergedRootSemanticsNode)
        return all.maxByOrNull { it.second } ?: (0f to 0f)
    }

    private data class FakeListItem(
        override val index: Int,
        override val offset: Int,
        override val size: Int,
        override val key: Any = "k$index",
    ) : androidx.compose.foundation.lazy.LazyListItemInfo

    private fun fakeLayoutInfo(
        viewportHeight: Int,
        beforePadding: Int,
        afterPadding: Int,
        items: List<androidx.compose.foundation.lazy.LazyListItemInfo>,
    ): androidx.compose.foundation.lazy.LazyListLayoutInfo = object : androidx.compose.foundation.lazy.LazyListLayoutInfo {
        override val visibleItemsInfo = items
        override val viewportStartOffset: Int = -beforePadding
        override val viewportEndOffset: Int = viewportHeight - beforePadding
        override val totalItemsCount: Int = items.size
        override val viewportSize = androidx.compose.ui.unit.IntSize(400, viewportHeight)
        override val orientation = androidx.compose.foundation.gestures.Orientation.Vertical
        override val reverseLayout = false
        override val beforeContentPadding = beforePadding
        override val afterContentPadding = afterPadding
        override val mainAxisItemSpacing = 0
    }
}
