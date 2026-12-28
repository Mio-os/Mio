package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.render.parseToArtifactCached
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalStaticBlurredBackdrop
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.StaticBlurredBackdropState
import com.mine.mio.core.designsystem.theme.style.SurfaceEngine
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.SurfacePackRecipes
import com.mine.mio.feature.chat.bench.CHAT_BENCH_MODE_SCROLL
import com.mine.mio.feature.chat.bench.ChatBenchHost
import com.mine.mio.feature.chat.bench.buildBenchSessionMessages
import com.mine.mio.feature.chat.message.parts.turnProcessPillTag
import com.mine.mio.feature.chat.pipeline.MarkdownDisplayInputs
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import com.mine.mio.feature.chat.viewstate.SavedScroll
import com.mine.mio.feature.chat.viewstate.SavedScrollStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 极简拍平 TG 积木行架构端到端回归测试：
 * 1. 单条助手消息中「正文1 → 工具 → 正文2 → 工具 → 正文3」严格拆分为 1 独立头 + 3 独立 TG 积木泡（First/Middle/Last）+ 1 底栏，严禁合并；
 * 2. 长篇 Markdown 单批次自动拍平为多条 openTop/openBottom 无缝 LazyColumn 切片，双向滚屏零漂移并能精确按 rowKey 恢复读位；
 * 3. 离线压测语料与静态预模糊玻璃宿主（ChatBenchHost）端到端挂载与滑动无异常。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
class FlatChatTimelineArchitectureTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun singleMessageWithInterleavedToolsSplitsIntoThreeTgStackedBubblesAndOneHeader() {
        val messages = listOf(
            ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("排查性能问题"))),
            ChatMessage(
                id = "a1",
                role = ChatRole.Assistant,
                parts = listOf(
                    ChatMessagePart.Thinking("先读源码结构", createdAt = 100L, finishedAt = 200L),
                    ChatMessagePart.Text("第一批正文：已定位列表结构。"),
                    ChatMessagePart.Tool("read_file", "ok", toolCallId = "t1"),
                    ChatMessagePart.Text("第二批正文：已核对毛玻璃采样路径。"),
                    ChatMessagePart.Tool("run_tests", "passed", toolCallId = "t2"),
                    ChatMessagePart.Text("第三批正文：全部修复完成并已验证。"),
                ),
            ),
        )
        val config = MessageDisplayConfig(
            assistantName = "Mio助手",
            markdownEnabled = true,
            latexEnabled = false,
            avatarSurge = false,
        )
        val turns = computeTurnPresentations(messages, generating = false, config = config)
        val rows = computeChatTimelineRows(messages, turns, generating = false, hasUserMessage = true, config = config)

        // 用户行 + 1 助手独立顶栏 + 3 独立 TG 积木气泡 + 1 助手底栏 = 6 行
        val headerRows = rows.filterIsInstance<ChatTimelineRow.TurnHeader>().filter { !it.isUser }
        val bubbleRows = rows.filterIsInstance<ChatTimelineRow.AssistantBubble>()
        val footerRows = rows.filterIsInstance<ChatTimelineRow.TurnFooter>()
        assertEquals("One assistant turn must emit exactly 1 independent TurnHeader row", 1, headerRows.size)
        assertEquals("Interleaved Text→Tool→Text→Tool→Text MUST split into 3 separate TG bubbles", 3, bubbleRows.size)
        assertEquals("One assistant turn must emit exactly 1 TurnFooter row", 1, footerRows.size)

        // 严格验证 TG 积木圆角位置与 2dp 间距
        assertEquals(BubbleGroupPosition.First, bubbleRows[0].bubblePosition)
        assertEquals(ChatRowGap.FusedBubbleGap, bubbleRows[0].gapAfter)
        assertEquals(BubbleGroupPosition.Middle, bubbleRows[1].bubblePosition)
        assertEquals(ChatRowGap.FusedBubbleGap, bubbleRows[1].gapAfter)
        assertEquals(BubbleGroupPosition.Last, bubbleRows[2].bubblePosition)
        assertEquals(ChatRowGap.ActionRowGap, bubbleRows[2].gapAfter)
        assertTrue(bubbleRows.all { !it.openTop && !it.openBottom })

        // 真实 Compose 挂载验证：唯一头像头 + 右侧流程胶囊 + 三段独立正文全部渲染
        compose.setContent {
            MioTheme {
                Box(Modifier.width(393.dp).height(760.dp)) {
                    MessageList(
                        messages = messages,
                        config = config,
                        innerPadding = PaddingValues(bottom = 64.dp),
                        sessionId = "s-tg-3",
                    )
                }
            }
        }
        compose.waitForIdle()
        assertEquals(1, compose.onAllNodesWithText("Mio助手").fetchSemanticsNodes().size)
        compose.onNodeWithTag(turnProcessPillTag("a1")).assertIsDisplayed()
        compose.onNodeWithText("第一批正文：已定位列表结构。").assertIsDisplayed()
        compose.onNodeWithText("第二批正文：已核对毛玻璃采样路径。").assertIsDisplayed()
        compose.onNodeWithText("第三批正文：全部修复完成并已验证。").assertIsDisplayed()
    }

    @Test
    fun longSingleMarkdownBatchFlattensIntoSeamlessSlicesAndRestoresExactRowKey() {
        val longMarkdown = buildString {
            appendLine("# 长篇性能架构分析")
            appendLine()
            for (i in 1..40) {
                appendLine("第 $i 段正文内容：采用原生 LazyColumn 扁平切片后，每一段都有精确的物理测量高度，彻底消除估算高度引发的滚动漂移。这里再补充一段详细说明以确保整篇报告跨越多个屏幕高度，能够稳定测试中段读位切片锚定。")
                appendLine()
            }
            appendLine("```kotlin")
            appendLine("fun verifyZeroDrift() = println(\"OK\")")
            appendLine("```")
            appendLine()
            appendLine("终章结语：全部验证通过。")
        }
        val messages = listOf(
            ChatMessage("u-long", ChatRole.User, listOf(ChatMessagePart.Text("写一份长报告"))),
            ChatMessage("a-long", ChatRole.Assistant, listOf(ChatMessagePart.Text(longMarkdown))),
        )
        val config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, avatarSurge = false)
        val prepared = mapOf("a-long" to PreparedMessage.plain(messages[1], markdownEnabled = true, latexEnabled = false))
        val turns = computeTurnPresentations(messages, preparedMessages = prepared, config = config)
        val rows = computeChatTimelineRows(messages, turns, preparedMessages = prepared, hasUserMessage = true, config = config)

        val slices = rows.filterIsInstance<ChatTimelineRow.AssistantBubble>()
        assertTrue("Long Markdown batch must flatten into >= 3 native LazyColumn slices, got ${slices.size}", slices.size >= 3)
        assertFalse(slices.first().openTop)
        assertTrue(slices.first().openBottom)
        assertEquals(ChatRowGap.None, slices.first().gapAfter)
        for (i in 1 until slices.lastIndex) {
            assertTrue("Middle slice $i must be openTop", slices[i].openTop)
            assertTrue("Middle slice $i must be openBottom", slices[i].openBottom)
            assertEquals("Middle slice $i must have 0dp gap", ChatRowGap.None, slices[i].gapAfter)
        }
        assertTrue(slices.last().openTop)
        assertFalse(slices.last().openBottom)

        // 验证 SavedScroll.rowKey 精确命中中段切片且向后兼容旧版仅含 anchorId 的记录
        val midSlice = slices[slices.size / 2]
        val savedExact = SavedScroll(anchorId = "a-long", offset = 18, rowKey = midSlice.stableKey)
        assertEquals(rows.indexOf(midSlice), savedExact.rowIndexOf(rows))
        val savedLegacy = SavedScroll(anchorId = "a-long", offset = 12, rowKey = null)
        assertEquals(rows.indexOfFirst { it.messageId == "a-long" }, savedLegacy.rowIndexOf(rows))

        // 挂载列表并双向滚动，校验滚动停稳后能正常捕获带 rowKey 的精确读位
        val store = object : SavedScrollStore {
            val data = mutableMapOf<String, SavedScroll>()
            override fun get(sessionId: String): SavedScroll? = data[sessionId]
            override fun set(sessionId: String, value: SavedScroll) { data[sessionId] = value }
            override fun remove(sessionId: String) { data.remove(sessionId) }
        }
        var mounted by mutableStateOf(true)
        compose.setContent {
            MioTheme {
                Box(Modifier.width(393.dp).height(520.dp)) {
                    if (mounted) {
                        MessageList(
                            messages = messages,
                            preparedMessages = prepared,
                            config = config,
                            innerPadding = PaddingValues(bottom = 48.dp),
                            sessionId = "s-long",
                            savedScroll = store,
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        // 缓速向上回看一小段（手指向下拖动 220px），停留在长回答 a-long 的中段切片上。
        compose.onNodeWithTag(ChatMessageListTestTag).performTouchInput {
            swipeDown(startY = 120f, endY = 340f, durationMillis = 400L)
        }
        compose.waitForIdle()
        compose.runOnIdle { mounted = false }
        compose.waitForIdle()
        val captured = store["s-long"]
        assertNotNull("Detached scroll position must be captured on dispose", captured)
        assertEquals("a-long", captured!!.anchorId)
        assertNotNull("Flattened slice scroll position must capture exact rowKey", captured.rowKey)
        assertTrue(
            "Captured rowKey must belong to a-long slice, got ${captured.rowKey}",
            captured.rowKey!!.startsWith("a-long#"),
        )
    }

    @Test
    fun offlineBenchFixtureMountsWithGlassBackdropAndScrollsCleanly() {
        val backdrop = StaticBlurredBackdropState().apply {
            updateBounds(Offset.Zero, IntSize(786, 1600))
            setPassthroughTint()
        }
        val glassEngine = SurfaceEngine(SurfacePackRecipes.Glass)
        val benchMessages = buildBenchSessionMessages(turns = 10)
        assertTrue(benchMessages.size >= 21)

        compose.setContent {
            MioTheme {
                CompositionLocalProvider(
                    LocalSurfaceEngine provides glassEngine,
                    LocalStaticBlurredBackdrop provides backdrop,
                ) {
                    Box(Modifier.width(393.dp).height(760.dp)) {
                        ChatBenchHost(mode = CHAT_BENCH_MODE_SCROLL)
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(ChatMessageListTestTag).assertIsDisplayed()
        compose.onNodeWithTag(ChatMessageListTestTag).performTouchInput { swipeDown() }
        compose.waitForIdle()
        compose.onNodeWithTag(ChatMessageListTestTag).performTouchInput { swipeUp() }
        compose.waitForIdle()
        compose.onNodeWithTag(ChatMessageListTestTag).assertIsDisplayed()
    }

    @Test
    fun streamingPrefixPeelPreservesFirstBlockBaseKeyAndSkipsRevealFlash() {
        val config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, avatarSurge = false)
        val cache = ChatTimelineRowsCache()
        val inputs = MarkdownDisplayInputs(latex = false, skin = null, macro = null, markdown = true)
        val shortText = (1..3).joinToString("\n\n") { "第 $it 段短流式正文。" }
        val longText = (1..10).joinToString("\n\n") { "第 $it 段长流式正文内容，用于跨过流式前缀剥离阈值并冻结早期段落，确保较早即可按块剥离而不堆成数千像素单泡。" }

        val shortMsg = ChatMessage("a-peel", ChatRole.Assistant, listOf(ChatMessagePart.Text(shortText)))
        val shortMsgs = listOf(
            ChatMessage("u-peel", ChatRole.User, listOf(ChatMessagePart.Text("写长文"))),
            shortMsg,
        )
        val shortArtifact = parseToArtifactCached(shortText, latex = false, cacheResult = false)
        val shortPrep = mapOf("a-peel" to PreparedMessage(shortMsg, shortMsg.parts, mapOf(0 to shortArtifact), 0, inputs))
        val shortTurns = computeTurnPresentations(shortMsgs, preparedMessages = shortPrep, generating = true, config = config)
        val shortBubbles = cache.resolve(shortMsgs, shortTurns, shortPrep, generating = true, newerCount = 0, hasUserMessage = true, config = config, readOnly = false)
            .filterIsInstance<ChatTimelineRow.AssistantBubble>()
        assertEquals(1, shortBubbles.size)
        assertTrue(shouldRevealAssistantBubbleRow(shortBubbles[0]))
        val baseKey = shortBubbles[0].stableKey
        val prePeelContentType = shortBubbles[0].contentType

        val longMsg = ChatMessage("a-peel", ChatRole.Assistant, listOf(ChatMessagePart.Text(longText)))
        val longMsgs = listOf(shortMsgs[0], longMsg)
        val longArtifact = parseToArtifactCached(longText, latex = false, cacheResult = false)
        val longPrep = mapOf("a-peel" to PreparedMessage(longMsg, longMsg.parts, mapOf(0 to longArtifact), 0, inputs))
        val longTurns = computeTurnPresentations(longMsgs, preparedMessages = longPrep, generating = true, config = config)
        val peeledBubbles = cache.resolve(longMsgs, longTurns, longPrep, generating = true, newerCount = 0, hasUserMessage = true, config = config, readOnly = false)
            .filterIsInstance<ChatTimelineRow.AssistantBubble>()
        assertTrue("Streaming long reply must peel frozen prefix rows, got ${peeledBubbles.size}", peeledBubbles.size >= 2)
        assertEquals("First frozen row must keep baseKey so peeling appends below anchor without jump", baseKey, peeledBubbles.first().stableKey)
        assertEquals("First row must keep WholeBatch contentType to avoid slot recreation", prePeelContentType, peeledBubbles.first().contentType)
        for (row in peeledBubbles) {
            assertFalse("Peeled streaming slice ${row.stableKey} must NOT replay alpha=0 reveal fade-in", shouldRevealAssistantBubbleRow(row))
        }
        val prevTailKey = peeledBubbles.last().stableKey
        val prevTailContentType = peeledBubbles.last().contentType
        val prevTailIndex = peeledBubbles.lastIndex

        // Subsequent peel (10 -> 16 blocks): previous tail slice's first block keeps exact same key, contentType,
        // MarkdownBlocks slice type & index so visible tables/code blocks never recreate their Compose subtree.
        val longerText = (1..16).joinToString("\n\n") { "第 $it 段长流式正文内容，用于跨过流式前缀剥离阈值并冻结早期段落，确保较早即可按块剥离而不堆成数千像素单泡。" }
        val longerMsg = ChatMessage("a-peel", ChatRole.Assistant, listOf(ChatMessagePart.Text(longerText)))
        val longerMsgs = listOf(shortMsgs[0], longerMsg)
        val longerArtifact = parseToArtifactCached(longerText, latex = false, cacheResult = false)
        val longerPrep = mapOf("a-peel" to PreparedMessage(longerMsg, longerMsg.parts, mapOf(0 to longerArtifact), 0, inputs))
        val longerTurns = computeTurnPresentations(longerMsgs, preparedMessages = longerPrep, generating = true, config = config)
        val peeledMoreBubbles = cache.resolve(longerMsgs, longerTurns, longerPrep, generating = true, newerCount = 0, hasUserMessage = true, config = config, readOnly = false)
            .filterIsInstance<ChatTimelineRow.AssistantBubble>()
        assertTrue("Subsequent peel must append more rows", peeledMoreBubbles.size > peeledBubbles.size)
        assertEquals(
            "Previous tail slice key must remain anchored at the exact same index when promoted to peeled row",
            prevTailKey,
            peeledMoreBubbles[prevTailIndex].stableKey,
        )
        assertEquals(
            "Promoted tail slice must keep identical contentType to prevent slot recreation",
            prevTailContentType,
            peeledMoreBubbles[prevTailIndex].contentType,
        )
        assertTrue(
            "Promoted tail slice must remain MarkdownBlocks to preserve inner Compose subtree identity",
            peeledMoreBubbles[prevTailIndex].slice is AssistantBubbleSlice.MarkdownBlocks,
        )

        // Settling in-place (including blank Text separator removal shifting raw partIndex 2 -> 1) keeps exact same keys
        val liveWithBlank = ChatMessage(
            "a-peel-blank",
            ChatRole.Assistant,
            listOf(
                ChatMessagePart.Text("\n"),
                ChatMessagePart.Tool("shell", "ok", arguments = "{}", running = false, toolCallId = "t1"),
                ChatMessagePart.Text(longerText),
            ),
        )
        val blankCache = ChatTimelineRowsCache()
        val liveBlankMsgs = listOf(shortMsgs[0], liveWithBlank)
        val liveBlankPrep = mapOf("a-peel-blank" to PreparedMessage(liveWithBlank, liveWithBlank.parts, mapOf(2 to longerArtifact), 0, inputs))
        val liveBlankTurns = computeTurnPresentations(liveBlankMsgs, preparedMessages = liveBlankPrep, generating = true, config = config)
        val liveBlankBubbles = blankCache.resolve(liveBlankMsgs, liveBlankTurns, liveBlankPrep, generating = true, newerCount = 0, hasUserMessage = true, config = config, readOnly = false)
            .filterIsInstance<ChatTimelineRow.AssistantBubble>()
        val persistedNoBlank = ChatMessage(
            "a-peel-blank",
            ChatRole.Assistant,
            listOf(
                ChatMessagePart.Tool("shell", "ok", arguments = "{}", running = false, toolCallId = "t1"),
                ChatMessagePart.Text(longerText),
            ),
        )
        val persistedMsgs = listOf(shortMsgs[0], persistedNoBlank)
        val persistedPrep = mapOf("a-peel-blank" to PreparedMessage(persistedNoBlank, persistedNoBlank.parts, mapOf(1 to longerArtifact), 0, inputs))
        val persistedTurns = computeTurnPresentations(persistedMsgs, preparedMessages = persistedPrep, generating = false, config = config)
        val persistedBubbles = blankCache.resolve(persistedMsgs, persistedTurns, persistedPrep, generating = false, newerCount = 0, hasUserMessage = true, config = config, readOnly = false)
            .filterIsInstance<ChatTimelineRow.AssistantBubble>()
        assertTrue("Multi-part streaming reply should peel", liveBlankBubbles.size >= 2)
        assertEquals(
            "Stripping blank Text parts on persistence must NOT shift peeled slice stableKeys",
            liveBlankBubbles.map { it.stableKey },
            persistedBubbles.map { it.stableKey },
        )

        // Settling in-place keeps the exact same peeled topology and keys
        val settledArtifact = parseToArtifactCached(longerText, latex = false, cacheResult = false)
        val settledPrep = mapOf("a-peel" to PreparedMessage(longerMsg, longerMsg.parts, mapOf(0 to settledArtifact), 0, inputs))
        val settledTurns = computeTurnPresentations(longerMsgs, preparedMessages = settledPrep, generating = false, config = config)
        val settledBubbles = cache.resolve(longerMsgs, settledTurns, settledPrep, generating = false, newerCount = 0, hasUserMessage = true, config = config, readOnly = false)
            .filterIsInstance<ChatTimelineRow.AssistantBubble>()
        assertEquals(peeledMoreBubbles.map { it.stableKey }, settledBubbles.map { it.stableKey })
        assertEquals(prePeelContentType, settledBubbles.first().contentType)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun streamingPrefixPeelDoesNotShiftDetachedReadingPosition() {
        val config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, avatarSurge = false)
        val inputs = MarkdownDisplayInputs(latex = false, skin = null, macro = null, markdown = true)
        fun makeBody(count: Int) = (1..count).joinToString("\n\n") { i ->
            "第 $i 段阅读锚点测试文本：足够长的内容让每段在窄屏下占据五行以上高度，用于验证用户上滑停在未剥离气泡中段或尾块内阅读时，首次剥离与后续流式剥离推进都不会把阅读位置拽飞。继续补充第三句拉高单段渲染像素，确保六段即远超一屏。"
        }
        val userMsg = ChatMessage("u-anchor", ChatRole.User, listOf(ChatMessagePart.Text("写一篇长文章")))
        // Start UNPEELED (6 blocks <= StreamingSliceMinBlocks and < 2400 chars -> WholeBatch)
        var currentText by mutableStateOf(makeBody(6))

        compose.setContent {
            MioTheme {
                val msg = ChatMessage("a-anchor", ChatRole.Assistant, listOf(ChatMessagePart.Text(currentText)))
                val msgs = listOf(userMsg, msg)
                val artifact = parseToArtifactCached(currentText, latex = false, cacheResult = false)
                val prepared = mapOf("a-anchor" to PreparedMessage(msg, msg.parts, mapOf(0 to artifact), 0, inputs))
                Box(Modifier.width(320.dp).height(360.dp)) {
                    MessageList(
                        messages = msgs,
                        preparedMessages = prepared,
                        generation = MessageGenerationState(generating = true),
                        config = config.copy(assistantName = "Mio测试头"),
                        innerPadding = PaddingValues(bottom = 48.dp),
                        sessionId = "s-peel-anchor",
                        restoreCold = true,
                    )
                }
            }
        }
        compose.waitForIdle()
        // Phase 1: detach (> FollowBandDp) inside UNPEELED WholeBatch (header off-screen), then cross WholeBatch -> peeled (6 -> 11).
        compose.onNodeWithTag(ChatMessageListTestTag).performTouchInput {
            swipeDown(startY = 80f, endY = 240f, durationMillis = 350L)
        }
        compose.waitForIdle()
        val headerNodes = compose.onAllNodesWithText("Mio测试头").fetchSemanticsNodes()
        assertTrue(
            "Precondition: assistant header must be scrolled off-screen so anchor is inside unpeeled WholeBatch (headers=${headerNodes.map { it.boundsInRoot }})",
            headerNodes.all { it.boundsInRoot.bottom <= 0f },
        )
        assertTrue(
            "Precondition: reader must be detached from bottom follow before testing peel",
            compose.onAllNodesWithContentDescription("回到底部").fetchSemanticsNodes().isNotEmpty(),
        )
        val phase1AnchorIdx = (2..6).firstOrNull { idx ->
            val nodes = compose.onAllNodesWithText("第 $idx 段阅读锚点测试文本", substring = true).fetchSemanticsNodes()
            nodes.isNotEmpty() && nodes.first().boundsInRoot.top in 0f..340f
        } ?: error("Phase 1: no block in 2..6 visible in viewport")
        val phase1Label = "第 $phase1AnchorIdx 段阅读锚点测试文本"
        val phase1TopBefore = compose.onNodeWithText(phase1Label, substring = true).fetchSemanticsNode().boundsInRoot.top

        compose.runOnIdle { currentText = makeBody(11) }
        compose.waitForIdle()
        val phase1NodesAfter = compose.onAllNodesWithText(phase1Label, substring = true).fetchSemanticsNodes()
        assertTrue("WholeBatch -> peeled anchor ($phase1Label) must remain on screen", phase1NodesAfter.isNotEmpty())
        assertEquals(
            "First peel (WholeBatch -> peeled) must NOT shift detached reading position",
            phase1TopBefore,
            phase1NodesAfter.first().boundsInRoot.top,
            1.5f,
        )

        // Phase 2: scroll down so the current tail region (block 10..11) is visible while staying detached (zero-fling drag),
        // then advance peel (11 -> 18) splitting previous tail slice.
        var tries = 0
        while (tries < 12 && compose.onAllNodesWithText("第 10 段阅读锚点测试文本", substring = true)
                .fetchSemanticsNodes().none { it.boundsInRoot.top in 0f..300f }
        ) {
            compose.onNodeWithTag(ChatMessageListTestTag).performTouchInput {
                swipeUp(startY = 280f, endY = 160f, durationMillis = 800L)
            }
            compose.waitForIdle()
            tries++
        }
        // If scrolling down touched the bottom and re-attached, slowly drag down 70px (zero fling) to detach right on block 10/11.
        if (compose.onAllNodesWithContentDescription("回到底部").fetchSemanticsNodes().isEmpty()) {
            compose.onNodeWithTag(ChatMessageListTestTag).performTouchInput {
                swipeDown(startY = 120f, endY = 190f, durationMillis = 1_000L)
            }
            compose.waitForIdle()
        }
        assertTrue(
            "Precondition: reader must remain detached before Phase 2 peel",
            compose.onAllNodesWithContentDescription("回到底部").fetchSemanticsNodes().isNotEmpty(),
        )
        val tailAnchorIdx = (8..11).firstOrNull { idx ->
            val nodes = compose.onAllNodesWithText("第 $idx 段阅读锚点测试文本", substring = true).fetchSemanticsNodes()
            nodes.isNotEmpty() && nodes.first().boundsInRoot.top in 0f..340f
        } ?: error(
            "Phase 2: no block in 8..11 visible; visible=" + (1..11).mapNotNull { idx ->
                compose.onAllNodesWithText("第 $idx 段阅读锚点测试文本", substring = true)
                    .fetchSemanticsNodes().firstOrNull()?.let { "$idx:${it.boundsInRoot.top}" }
            },
        )
        val tailAnchorLabel = "第 $tailAnchorIdx 段阅读锚点测试文本"
        val tailTopBefore = compose.onNodeWithText(tailAnchorLabel, substring = true).fetchSemanticsNode().boundsInRoot.top

        compose.runOnIdle { currentText = makeBody(18) }
        compose.waitForIdle()
        val tailNodesAfter = compose.onAllNodesWithText(tailAnchorLabel, substring = true).fetchSemanticsNodes()
        assertTrue("Tail slice block ($tailAnchorLabel) must remain visible after subsequent peel (11 -> 18)", tailNodesAfter.isNotEmpty())
        assertEquals(
            "Subsequent peel splitting previous tail slice must NOT teleport viewport",
            tailTopBefore,
            tailNodesAfter.first().boundsInRoot.top,
            1.5f,
        )
    }
}
