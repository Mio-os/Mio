package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.AssistantHeaderDisplay
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.MessageSource
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.feature.chat.LruMap
import com.mine.mio.feature.chat.message.parts.LocalOpenProcessSheet
import com.mine.mio.feature.chat.message.parts.ProcessExecutionSheetHost
import com.mine.mio.feature.chat.message.parts.ProcessExecutionSheetTag
import com.mine.mio.feature.chat.message.parts.ProcessTimelineEntry
import com.mine.mio.feature.chat.message.parts.turnProcessPillTag
import com.mine.mio.feature.chat.pipeline.PreparedChatContent
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Turn 单头像 + 顶栏右侧流程胶囊 + 对齐 PC 准直角与 Mio CardGroup 20dp/4dp 组合融合气泡正反例回归测试。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatTurnPresentationAndFusedBubbleTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun chatBubbleShapeMatchesPcSharpCornerAndCardGroupFourSquareMiddleGeometry() {
        val density = androidx.compose.ui.unit.Density(1f)
        val size = androidx.compose.ui.geometry.Size(200f, 100f)

        // Solo User: PC rounded-[20px] rounded-tr-[6px] (topEnd = 6dp)
        val userSolo = chatBubbleShape(isUser = true, position = BubbleGroupPosition.Solo)
        assertEquals(20f, userSolo.topStart.toPx(size, density), 0.01f)
        assertEquals(6f, userSolo.topEnd.toPx(size, density), 0.01f)
        assertEquals(20f, userSolo.bottomEnd.toPx(size, density), 0.01f)
        assertEquals(20f, userSolo.bottomStart.toPx(size, density), 0.01f)

        // Solo Assistant: PC rounded-[20px] rounded-tl-[6px] (topStart = 6dp)
        val assistantSolo = chatBubbleShape(isUser = false, position = BubbleGroupPosition.Solo)
        assertEquals(6f, assistantSolo.topStart.toPx(size, density), 0.01f)
        assertEquals(20f, assistantSolo.topEnd.toPx(size, density), 0.01f)
        assertEquals(20f, assistantSolo.bottomEnd.toPx(size, density), 0.01f)
        assertEquals(20f, assistantSolo.bottomStart.toPx(size, density), 0.01f)

        // Grouped Assistant stack: First (6/20/4/4) -> Middle (4/4/4/4) -> Last (4/4/20/20)
        val first = chatBubbleShape(isUser = false, position = BubbleGroupPosition.First, Dimens.cardGroupCorner, Dimens.cardGroupInnerCorner)
        assertEquals(6f, first.topStart.toPx(size, density), 0.01f)
        assertEquals(20f, first.topEnd.toPx(size, density), 0.01f)
        assertEquals(4f, first.bottomStart.toPx(size, density), 0.01f)
        assertEquals(4f, first.bottomEnd.toPx(size, density), 0.01f)

        val middle = chatBubbleShape(isUser = false, position = BubbleGroupPosition.Middle, Dimens.cardGroupCorner, Dimens.cardGroupInnerCorner)
        assertEquals(4f, middle.topStart.toPx(size, density), 0.01f)
        assertEquals(4f, middle.topEnd.toPx(size, density), 0.01f)
        assertEquals(4f, middle.bottomStart.toPx(size, density), 0.01f)
        assertEquals(4f, middle.bottomEnd.toPx(size, density), 0.01f)

        val last = chatBubbleShape(isUser = false, position = BubbleGroupPosition.Last, Dimens.cardGroupCorner, Dimens.cardGroupInnerCorner)
        assertEquals(4f, last.topStart.toPx(size, density), 0.01f)
        assertEquals(4f, last.topEnd.toPx(size, density), 0.01f)
        assertEquals(20f, last.bottomStart.toPx(size, density), 0.01f)
        assertEquals(20f, last.bottomEnd.toPx(size, density), 0.01f)
    }

    @Test
    fun multiBubbleTurnFusesCardsFoldsIntraTurnEventsAndSplitsOnSteerScheduleSummaryAndModelSwitch() {
        val messages = listOf(
            // Turn 1: U1 -> A1 -> GOAL -> A2 -> SUBAGENT(SAME_RUN) -> A3
            ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("开始排查"))),
            ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Thinking("步1", 1000L, 2000L), ChatMessagePart.Text("第一段结论")), modelId = "m1", usage = TokenUsage(100, 20, 40)),
            ChatMessage("ev_goal", ChatRole.User, listOf(ChatMessagePart.Text("继续完成第二阶段")), source = MessageSource.GOAL),
            ChatMessage("a2", ChatRole.Assistant, listOf(ChatMessagePart.Tool("read_file", "ok"), ChatMessagePart.Text("第二段结论")), modelId = "m1", usage = TokenUsage(50, 10, 30)),
            ChatMessage("ev_sub_same", ChatRole.User, listOf(ChatMessagePart.Text("子代理回报结果")), source = MessageSource.SUBAGENT, receiptPlacement = ReceiptPlacement.SAME_RUN),
            ChatMessage("a3", ChatRole.Assistant, listOf(ChatMessagePart.Text("最终汇总")), modelId = "m1", usage = TokenUsage(60, 0, 20)),
            // Mid-stream Steer (user) -> unfreezes & starts Turn 2
            ChatMessage("u_steer", ChatRole.User, listOf(ChatMessagePart.Text("顺便改下样式")), source = MessageSource.USER),
            ChatMessage("a4", ChatRole.Assistant, listOf(ChatMessagePart.Text("收到，切模型继续")), modelId = "m1"),
            // Model switch in Model header mode -> starts Turn 3
            ChatMessage("a5", ChatRole.Assistant, listOf(ChatMessagePart.Text("新模型接管")), modelId = "m2"),
            // Summary compaction card -> suppresses own header and splits next Turn
            ChatMessage("sum1", ChatRole.Assistant, listOf(ChatMessagePart.Summary("上下文压缩摘要", "u1", "a5", 5000L))),
            ChatMessage("a6", ChatRole.Assistant, listOf(ChatMessagePart.Text("摘要之后的新回合")), modelId = "m2"),
            // SCHEDULE event -> standalone trigger card and starts new Turn
            ChatMessage("ev_sched", ChatRole.User, listOf(ChatMessagePart.Text("定时巡检")), source = MessageSource.SCHEDULE),
            ChatMessage("a7", ChatRole.Assistant, listOf(ChatMessagePart.Text("巡检完成")), modelId = "m2"),
            // SUBAGENT(NEW_RUN) -> standalone trigger card and starts new Turn
            ChatMessage("ev_sub_new", ChatRole.User, listOf(ChatMessagePart.Text("空闲回执")), source = MessageSource.SUBAGENT, receiptPlacement = ReceiptPlacement.NEW_RUN),
            ChatMessage("a8", ChatRole.Assistant, listOf(ChatMessagePart.Text("处理空闲回执")), modelId = "m2"),
        )

        val pres = computeTurnPresentations(
            messages = messages,
            config = MessageDisplayConfig(assistantHeader = AssistantHeaderDisplay.Model),
        )

        // Turn 1: a1(First, header=true) -> ev_goal(folded) -> a2(Middle, header=false) -> ev_sub_same(folded) -> a3(Last, header=false, actions=true)
        assertTrue(pres[1].showHeader)
        assertEquals(BubbleGroupPosition.First, pres[1].bubblePosition)
        assertEquals(NextRowSpacing.FusedBubbleGap, pres[1].nextSpacing)
        assertFalse(pres[1].showBottomActions)
        assertTrue(pres[1].turnTimeline.hasProcess)
        assertEquals(1, pres[1].turnTimeline.thinkingCount)
        assertEquals(1, pres[1].turnTimeline.toolCount)
        assertEquals(2, pres[1].turnTimeline.eventCount)
        assertTrue(pres[1].turnTimeline.entries.any { it is ProcessTimelineEntry.EventMarker && it.source == MessageSource.GOAL })
        assertTrue(pres[1].turnTimeline.entries.any { it is ProcessTimelineEntry.EventMarker && it.source == MessageSource.SUBAGENT })

        assertTrue(pres[2].suppressStandaloneEventCard)
        assertFalse(pres[2].renderRow)

        assertFalse(pres[3].showHeader)
        assertEquals(BubbleGroupPosition.Middle, pres[3].bubblePosition)
        assertEquals(NextRowSpacing.FusedBubbleGap, pres[3].nextSpacing)
        assertFalse(pres[3].showBottomActions)

        assertTrue(pres[4].suppressStandaloneEventCard)
        assertFalse(pres[4].renderRow)

        assertFalse(pres[5].showHeader)
        assertEquals(BubbleGroupPosition.Last, pres[5].bubblePosition)
        assertEquals(NextRowSpacing.TurnGap, pres[5].nextSpacing)
        assertTrue(pres[5].showBottomActions)
        assertEquals("a1", pres[5].turnHeadMessageId)
        assertEquals(5, pres[5].turnEndIndex)
        assertEquals("第一段结论\n\n第二段结论\n\n最终汇总", pres[5].turnCopyableText)
        assertEquals(210, pres[5].turnStatsMessage?.usage?.promptTokens)
        assertEquals(90, pres[5].turnStatsMessage?.usage?.completionTokens)

        // Turn 2 after Steer
        assertTrue(pres[7].showHeader)
        assertEquals(BubbleGroupPosition.Solo, pres[7].bubblePosition)
        // Turn 3 after Model switch (m1 -> m2)
        assertTrue(pres[8].showHeader)
        assertEquals(BubbleGroupPosition.Solo, pres[8].bubblePosition)
        // Summary card: NO header, resets next Turn
        assertTrue(pres[9].isSummaryMessage)
        assertFalse(pres[9].showHeader)
        assertTrue(pres[10].showHeader)
        // SCHEDULE & NEW_RUN stay standalone cards and start new Turns
        assertFalse(pres[11].suppressStandaloneEventCard)
        assertTrue(pres[11].renderRow)
        assertTrue(pres[12].showHeader)
        assertFalse(pres[13].suppressStandaloneEventCard)
        assertTrue(pres[13].renderRow)
        assertTrue(pres[14].showHeader)

        // Deletion promotion: deleting Turn 1 head a1 promotes a2 to Turn head cleanly.
        val afterDeleteHead = messages.filterNot { it.id == "a1" || it.id == "ev_goal" }
        val promoted = computeTurnPresentations(afterDeleteHead, config = MessageDisplayConfig(assistantHeader = AssistantHeaderDisplay.Model))
        assertTrue("Deleting Turn head must promote a2 to Turn head", promoted[1].showHeader)
        assertEquals(BubbleGroupPosition.First, promoted[1].bubblePosition)
        assertEquals("a2", promoted[3].turnHeadMessageId)
        assertEquals(BubbleGroupPosition.Last, promoted[3].bubblePosition)
    }

    @Test
    fun realUserAndMultiBubbleAssistantTurnRendersSingleAvatarHeaderPillRegenerateAndAggregatedSheet() {
        val messages = listOf(
            ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("请执行两步检查并汇报"))),
            ChatMessage(
                "a1",
                ChatRole.Assistant,
                listOf(
                    ChatMessagePart.Thinking("先读状态", createdAt = 1_000L, finishedAt = 2_300L),
                    ChatMessagePart.Tool("read_file", "ok", running = false),
                    ChatMessagePart.Text("阶段一：已定位配置路径。"),
                ),
            ),
            ChatMessage("ev_goal", ChatRole.User, listOf(ChatMessagePart.Text("继续执行阶段二验证")), source = MessageSource.GOAL),
            ChatMessage(
                "a2",
                ChatRole.Assistant,
                listOf(
                    ChatMessagePart.Tool("run_tests", "PASS", running = false),
                    ChatMessagePart.Text("阶段二：全部测试通过。"),
                ),
            ),
        )
        val pages = MutableStateFlow(
            mapOf("s_turn" to PreparedChatContent(messages, emptyMap(), emptyMap(), hasOlder = false, newerCount = 0)),
        )
        var openSheetId by mutableStateOf<String?>(null)
        var regeneratedId by mutableStateOf<String?>(null)
        val config = MessageDisplayConfig(
            assistantName = "默认助手",
            markdownEnabled = true,
            latexEnabled = false,
            avatarSurge = false,
            tokenStats = false,
        )

        compose.setContent {
            MioTheme {
                CompositionLocalProvider(LocalOpenProcessSheet provides { openSheetId = it }) {
                    Box(Modifier.width(360.dp).height(760.dp)) {
                        MessageList(
                            messages = messages,
                            generation = MessageGenerationState(generating = false),
                            actions = MessageListActions(onRegenerate = { regeneratedId = it }),
                            innerPadding = PaddingValues(bottom = 80.dp),
                            sessionId = "s_turn",
                            config = config,
                        )
                        val sheetId = openSheetId
                        if (sheetId != null) {
                            ProcessExecutionSheetHost(
                                messageId = sheetId,
                                sessionId = "s_turn",
                                generating = false,
                                preparedPagesFlow = pages,
                                contentCache = remember { LruMap(4) },
                                displayConfig = config,
                                onDismiss = { openSheetId = null },
                            )
                        }
                    }
                }
            }
        }
        compose.waitUntil(timeoutMillis = 3_000) {
            compose.onAllNodesWithText("阶段二：全部测试通过。").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        assertEquals(1, compose.onAllNodesWithText("默认助手").fetchSemanticsNodes().size)
        assertTrue(compose.onAllNodesWithText("目标续跑").fetchSemanticsNodes().isEmpty())

        // 2. Both fused prose bubbles render cleanly; Turn header right-side pill is visible on a1 only.
        compose.onNodeWithText("阶段一：已定位配置路径。").assertIsDisplayed()
        compose.onNodeWithText("阶段二：全部测试通过。").assertIsDisplayed()
        compose.onNodeWithTag(turnProcessPillTag("a1")).assertIsDisplayed()
        assertTrue(compose.onAllNodesWithTag(turnProcessPillTag("a2")).fetchSemanticsNodes().isEmpty())

        // 3. Real User prompt restores hasUserMessage=true -> Regenerate ("重新生成") is visible on BOTH user & Turn tail (not hidden!).
        val retryButtons = compose.onAllNodesWithContentDescription("重新生成").fetchSemanticsNodes()
        assertEquals("User bubble + Turn tail must both expose Regenerate button", 2, retryButtons.size)

        // 4. Tapping header-right TurnProcessPill opens M3 1.5 sheet containing steps from BOTH a1 & a2 PLUS folded GOAL event!
        compose.onNodeWithTag(turnProcessPillTag("a1")).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(ProcessExecutionSheetTag).assertIsDisplayed()
        compose.onNodeWithText("工具：read_file").assertIsDisplayed()
        compose.onNodeWithText("目标续跑", substring = true).assertIsDisplayed()
        compose.onNodeWithText("工具：run_tests").assertIsDisplayed()

        // Tapping folded GOAL event row expands its full body in-place (zero data loss).
        compose.onNodeWithText("目标续跑", substring = true).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("继续执行阶段二验证").assertIsDisplayed()

        // 5. Close sheet and tap Turn tail's Regenerate button -> targets Turn head a1 WITHOUT false downstream confirmation!
        compose.runOnIdle { openSheetId = null }
        compose.waitForIdle()
        compose.onAllNodesWithContentDescription("重新生成")[1].performClick()
        compose.waitForIdle()
        assertEquals("a1", regeneratedId)
    }

    @Test
    fun reviewHardeningNegativeCounterexamplesForRunningWaitInterruptedTurnDeliverablePureProcessAndStaleCache() {
        // P1 #1: Completed tool waiting for next LLM turn -> hasRunningStep is false -> TailGeneratingIndicator MUST NOT be suppressed!
        val waitingAfterTool = listOf(
            ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("go"))),
            ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Tool("read_file", "ok", running = false))),
        )
        val waitingPres = computeTurnPresentations(waitingAfterTool, generating = true)
        assertTrue(waitingPres[1].turnTimeline.hasProcess)
        assertFalse(waitingPres[1].turnTimeline.hasRunningStep)
        assertFalse(
            "TailGeneratingIndicator must remain visible when tool finished and waiting for next LLM step",
            hasActiveTurnHeaderProcess(waitingPres, waitingAfterTool, generating = true, newerCount = 0),
        )

        // P1 #2: Interrupted/checkpointed historical Turn with finishedAt=null / tool running=true MUST NOT pulse or report active when idle!
        val interruptedHistory = listOf(
            ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("interrupted"))),
            ChatMessage(
                "a_crash",
                ChatRole.Assistant,
                listOf(
                    ChatMessagePart.Thinking("partial thought", createdAt = 1000L, finishedAt = null),
                    ChatMessagePart.Tool("shell", "", running = true),
                ),
            ),
        )
        val settledPres = computeTurnPresentations(interruptedHistory, generating = false)
        assertFalse("Settled interrupted Turn must NOT mark hasRunningStep=true", settledPres[1].turnTimeline.hasRunningStep)
        assertFalse("Settled interrupted Turn must NOT mark thinkingRunning=true", settledPres[1].turnTimeline.thinkingRunning)
        assertTrue(
            "Settled interrupted Turn activity must settle to Done",
            settledPres[1].turnTimeline.activity is com.mine.mio.feature.chat.message.parts.SegmentActivity.Done,
        )

        // P1 #4: Deliverable-only a1 followed by prose a2 must NOT flatten a2 into BubbleGroupPosition.Last (a2 is Solo!).
        val deliverableTurn = listOf(
            ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("build"))),
            ChatMessage(
                "a1",
                ChatRole.Assistant,
                listOf(
                    ChatMessagePart.Tool("write_file", "ok", running = false),
                    ChatMessagePart.Deliverable("file:///out.apk", "APK"),
                ),
            ),
            ChatMessage("a2", ChatRole.Assistant, listOf(ChatMessagePart.Text("构建完成"))),
        )
        val delivPres = computeTurnPresentations(deliverableTurn, generating = false)
        assertFalse("Deliverable-only assistant must have hasVisibleBody=false", delivPres[1].hasVisibleBody)
        assertEquals("Only visible prose bubble a2 must stay Solo with full 6dp/20dp top corners", BubbleGroupPosition.Solo, delivPres[2].bubblePosition)
        assertEquals(1, delivPres[2].turnDeliverables.size)

        // P2 #9: Trailing folded GOAL event while generating keeps turnActive & turnSurging true on Turn head.
        val trailingGoalGenerating = listOf(
            ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("multi"))),
            ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Text("step 1"))),
            ChatMessage("ev_goal", ChatRole.User, listOf(ChatMessagePart.Text("continue")), source = MessageSource.GOAL),
        )
        val goalPres = computeTurnPresentations(trailingGoalGenerating, generating = true)
        assertTrue("turnActive must remain true while trailing folded GOAL is generating", goalPres[1].turnActive)
        assertTrue("turnSurging must remain true while trailing folded GOAL is generating", goalPres[1].turnSurging)

        // P2 #12: Model identity resolves UUID via modelIndex -> matches wireId fallback on null modelId without splitting Turn.
        val modelIndex = messageModelIndex(
            listOf(
                com.mine.mio.core.model.ModelInfo(id = "uuid-m1", wireId = "gpt-5", name = "GPT-5", providerId = "p1"),
            ),
        )
        val sameModelMsgs = listOf(
            ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("hi"))),
            ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Text("p1")), modelId = "uuid-m1"),
            ChatMessage("a2", ChatRole.Assistant, listOf(ChatMessagePart.Text("p2")), modelId = null),
        )
        val modelPres = computeTurnPresentations(
            sameModelMsgs,
            config = MessageDisplayConfig(
                assistantHeader = AssistantHeaderDisplay.Model,
                modelWireName = "gpt-5",
                modelIndex = modelIndex,
            ),
        )
        assertTrue(modelPres[1].showHeader)
        assertFalse("a2 with null modelId matching wireId via modelIndex must stay in same Turn", modelPres[2].showHeader)

        // P1 #5: Pure-process Turn hides Copy button (never wipes clipboard with "") AND stays deletable via long-press menu (without Copy/Edit)!
        val pureToolMsgs = listOf(
            ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("check"))),
            ChatMessage("a_only_tool", ChatRole.Assistant, listOf(ChatMessagePart.Tool("read_file", "ok", running = false))),
        )
        val pages = MutableStateFlow(
            mapOf("s_pure" to PreparedChatContent(pureToolMsgs, emptyMap(), emptyMap(), hasOlder = false, newerCount = 0)),
        )
        val staleCache = LruMap<String, com.mine.mio.feature.chat.pipeline.CachedContent>(4).apply {
            put("s_pure", com.mine.mio.feature.chat.pipeline.CachedContent(pureToolMsgs, emptyMap()))
        }
        var sheetDismissed = false
        var activeSheetId by mutableStateOf<String?>("a_only_tool")
        var deletedId by mutableStateOf<String?>(null)
        compose.setContent {
            MioTheme {
                Box(Modifier.width(360.dp).height(700.dp)) {
                    MessageList(
                        messages = pureToolMsgs,
                        generation = MessageGenerationState(generating = false),
                        actions = MessageListActions(onDelete = { deletedId = it }),
                        innerPadding = PaddingValues(bottom = 80.dp),
                        sessionId = "s_pure",
                        config = MessageDisplayConfig(assistantName = "默认助手", markdownEnabled = true, latexEnabled = false, avatarSurge = false),
                    )
                    activeSheetId?.let { id ->
                        ProcessExecutionSheetHost(
                            messageId = id,
                            sessionId = "s_pure",
                            generating = false,
                            preparedPagesFlow = pages,
                            contentCache = staleCache,
                            displayConfig = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false),
                            onDismiss = {
                                sheetDismissed = true
                                activeSheetId = null
                            },
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        // Only user message u1 exposes Copy button; pure-tool assistant a_only_tool hides Copy so clipboard isn't wiped!
        assertEquals(1, compose.onAllNodesWithContentDescription("复制").fetchSemanticsNodes().size)
        // P1 #6: Deleting a_only_tool from authoritative page MUST dismiss ProcessExecutionSheet even if staleCache still has it!
        compose.runOnIdle {
            pages.value = mapOf(
                "s_pure" to PreparedChatContent(listOf(pureToolMsgs.first()), emptyMap(), emptyMap(), hasOlder = false, newerCount = 0),
            )
        }
        compose.waitForIdle()
        assertTrue("ProcessExecutionSheetHost must dismiss on deletion instead of resurrecting stale contentCache", sheetDismissed)

        // Real long-press on pure-process Turn header opens context menu: Delete works, while blank Copy & Edit are omitted!
        compose.onNodeWithText("默认助手").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithText("删除").assertIsDisplayed()
        assertTrue("Pure-process long-press menu must NOT expose blank Copy", compose.onAllNodesWithText("复制").fetchSemanticsNodes().isEmpty())
        assertTrue("Pure-process long-press menu must NOT expose blank Edit", compose.onAllNodesWithText("编辑").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("删除").performClick()
        compose.waitForIdle()
        assertEquals("a_only_tool", deletedId)
    }

    @Test
    fun deliverableHeadTurnKeepsAvatarAndTrailingEmptyPlaceholderSuppressesDualSpinnerWithCacheParity() {
        // Round 2 P1 #1 regression guard: Deliverable-only Turn head (both followed by prose AND solo) MUST keep its avatar/header!
        val deliverableHeadMsgs = listOf(
            ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("打包发布"))),
            ChatMessage("a1_deliv", ChatRole.Assistant, listOf(ChatMessagePart.Deliverable("file:///out/app-release.apk", "安装包"))),
            ChatMessage("a2_text", ChatRole.Assistant, listOf(ChatMessagePart.Text("安装包已生成完毕。"))),
            ChatMessage("u2", ChatRole.User, listOf(ChatMessagePart.Text("只发产物"))),
            ChatMessage("a3_solo_deliv", ChatRole.Assistant, listOf(ChatMessagePart.Deliverable("file:///out/solo-notes.md", "发布说明"))),
        )
        compose.setContent {
            MioTheme {
                Box(Modifier.width(360.dp).height(760.dp)) {
                    MessageList(
                        messages = deliverableHeadMsgs,
                        generation = MessageGenerationState(generating = false),
                        innerPadding = PaddingValues(bottom = 80.dp),
                        sessionId = "s_deliv_head",
                        config = MessageDisplayConfig(assistantName = "打包助手", markdownEnabled = true, latexEnabled = false, avatarSurge = false),
                    )
                }
            }
        }
        compose.waitUntil(timeoutMillis = 3_000) {
            compose.onAllNodesWithText("安装包已生成完毕。").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        assertEquals("Both deliverable-only head Turns (followed by prose & solo) must keep their avatar headers", 2, compose.onAllNodesWithText("打包助手").fetchSemanticsNodes().size)
        compose.onNodeWithText("安装包已生成完毕。").assertIsDisplayed()
        compose.onNodeWithText("app-release.apk").assertIsDisplayed()
        compose.onNodeWithText("solo-notes.md").assertIsDisplayed()

        // Round 2 P2 #2: Trailing empty assistant placeholder after running process step MUST still suppress duplicate tail spinner.
        val trailingEmpty = listOf(
            ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("查"))),
            ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Tool("read_file", "", running = true))),
            ChatMessage("a2_empty", ChatRole.Assistant, emptyList()),
        )
        val trailingPres = computeTurnPresentations(trailingEmpty, generating = true)
        assertTrue(
            "Trailing empty assistant placeholder must not cause dual-active spinners",
            hasActiveTurnHeaderProcess(trailingPres, trailingEmpty, generating = true, newerCount = 0),
        )

        // Round 2 P2 #4: TurnPresentationCache matches full computeTurnPresentations across streaming updates.
        val cache = TurnPresentationCache()
        val cfg = MessageDisplayConfig(assistantName = "默认助手")
        val prefix = listOf(
            ChatMessage("u0", ChatRole.User, listOf(ChatMessagePart.Text("旧提问"))),
            ChatMessage("a0", ChatRole.Assistant, listOf(ChatMessagePart.Thinking("旧思考", 100L, 600L), ChatMessagePart.Text("旧答复"))),
            ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("新提问"))),
        )
        val stream1 = prefix + ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Tool("grep", "", running = true)))
        val stream2 = prefix + ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Tool("grep", "ok", running = false), ChatMessagePart.Text("结果")))
        val cached1 = cache.resolve(stream1, emptyMap(), generating = true, newerCount = 0, config = cfg)
        val cached2 = cache.resolve(stream2, emptyMap(), generating = false, newerCount = 0, config = cfg)
        assertEquals(computeTurnPresentations(stream1, emptyMap(), generating = true, newerCount = 0, config = cfg), cached1)
        assertEquals(computeTurnPresentations(stream2, emptyMap(), generating = false, newerCount = 0, config = cfg), cached2)
        // Prefix TurnRowPresentation instance must be reused directly on hit!
        assertTrue("Settled historical prefix presentation should be reused by reference", cached1[1] === cached2[1])
    }
}
