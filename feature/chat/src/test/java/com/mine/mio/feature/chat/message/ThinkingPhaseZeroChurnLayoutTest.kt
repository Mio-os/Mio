package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.render.parseToArtifactCached
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.feature.chat.message.parts.ProcessExecutionSheetHost
import com.mine.mio.feature.chat.pipeline.MarkdownDisplayInputs
import com.mine.mio.feature.chat.pipeline.PreparedChatContent
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(InternalComposeTracingApi::class)
class ThinkingPhaseZeroChurnLayoutTest {
    @get:Rule val compose = createComposeRule()

    @After
    fun tearDown() {
        compose.mainClock.autoAdvance = true
        Composer.setTracer(null)
    }

    private fun advanceFrames(count: Int) {
        repeat(count) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
    }

    private fun buildAssistant(step: Int): ChatMessage {
        val thinkingBody = buildString {
            append("初始思考步骤")
            for (i in 1..step) {
                append("\n第 $i 步深度推演：检查状态流转与布局边界 THINK_LIVE_MARKER_$i")
            }
        }
        return ChatMessage(
            id = "a1",
            role = ChatRole.Assistant,
            parts = listOf(ChatMessagePart.Thinking(thinkingBody, createdAt = 1_000L, finishedAt = null)),
            createdAt = 1_000L,
            usage = TokenUsage(
                promptTokens = 500 + step * 5_000,
                cachedTokens = 100 + step * 2_000,
                completionTokens = 10 + step * 400,
            ),
            stats = GenerationStats(
                requestCount = 1,
                modelTimeMs = 1_500L + step * 150L,
                ttftSumMs = 500L,
                ttftCount = 1,
            ),
        )
    }

    @Test
    fun thinkingDeltasAndLiveStatsCauseZeroBodyRecompositionsWhileSheetStaysLive() {
        compose.mainClock.autoAdvance = false

        var messageListRecomposeCount = 0
        var lazyColumnRecomposeCount = 0
        var followFabRecomposeCount = 0
        var headerRecomposeCount = 0
        var footerRecomposeCount = 0
        Composer.setTracer(
            object : CompositionTracer {
                override fun isTraceInProgress() = true
                override fun traceEventEnd() = Unit
                override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
                    when {
                        info.startsWith("com.mine.mio.feature.chat.message.MessageList (") -> messageListRecomposeCount++
                        info.startsWith("androidx.compose.foundation.lazy.LazyColumn (") -> lazyColumnRecomposeCount++
                        info.startsWith("com.mine.mio.feature.chat.message.FollowFab (") -> followFabRecomposeCount++
                        info.startsWith("com.mine.mio.feature.chat.message.TurnHeaderRowItem (") -> headerRecomposeCount++
                        info.startsWith("com.mine.mio.feature.chat.message.TurnFooterRowItem (") -> footerRecomposeCount++
                    }
                }
            },
        )

        val sid = "s-think-zero-churn"
        val userMsg = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("请做一次深度推理分析")))

        fun buildPrepared(msgs: List<ChatMessage>): Map<String, PreparedMessage> =
            msgs.associate { it.id to PreparedMessage.plain(it, markdownEnabled = true, latexEnabled = false) }

        val initialMsgs = listOf(userMsg, buildAssistant(0))
        val initialPrepared = buildPrepared(initialMsgs)
        var messages by mutableStateOf(initialMsgs)
        var preparedMessages by mutableStateOf(initialPrepared)
        var showSheet by mutableStateOf(false)
        val config = MessageDisplayConfig(
            markdownEnabled = true,
            latexEnabled = false,
            avatarSurge = false,
            tokenStats = true,
        )
        val pagesFlow = MutableStateFlow(
            mapOf(
                sid to PreparedChatContent(
                    messages = initialMsgs,
                    bodies = initialPrepared,
                    versions = emptyMap(),
                    hasOlder = false,
                    newerCount = 0,
                ),
            ),
        )

        compose.setContent {
            MioTheme {
                Box(Modifier.width(300.dp).height(700.dp)) {
                    MessageList(
                        messages = messages,
                        preparedMessages = preparedMessages,
                        generation = MessageGenerationState(generating = true, awaitingFirstToken = false),
                        innerPadding = PaddingValues(bottom = 80.dp),
                        sessionId = sid,
                        config = config,
                    )
                    if (showSheet) {
                        ProcessExecutionSheetHost(
                            messageId = "a1",
                            sessionId = sid,
                            generating = true,
                            preparedPagesFlow = pagesFlow,
                            displayConfig = config,
                            onDismiss = { showSheet = false },
                        )
                    }
                }
            }
        }
        advanceFrames(10)

        // Baseline: initial stats line is visible and initial MessageListBody composition was recorded.
        compose.onNodeWithText("1req · 10.0tok/s", substring = true).assertIsDisplayed()
        val initialStatsHeight = compose.onNodeWithText("1req · 10.0tok/s", substring = true)
            .getUnclippedBoundsInRoot().let { it.bottom - it.top }
        assertTrue("Baseline must have recorded at least one LazyColumn composition", lazyColumnRecomposeCount > 0)
        assertTrue("Baseline must have recorded at least one FollowFab composition", followFabRecomposeCount > 0)

        // Reset counters before feeding 20 pure-thinking + live-stats delta rounds.
        val messageListBefore = messageListRecomposeCount
        val lazyBefore = lazyColumnRecomposeCount
        val fabBefore = followFabRecomposeCount
        val headerBefore = headerRecomposeCount
        val footerBefore = footerRecomposeCount

        for (step in 1..20) {
            val nextMsgs = listOf(userMsg, buildAssistant(step))
            val nextPrepared = buildPrepared(nextMsgs)
            compose.runOnIdle {
                messages = nextMsgs
                preparedMessages = nextPrepared
                pagesFlow.value = mapOf(
                    sid to PreparedChatContent(
                        messages = nextMsgs,
                        bodies = nextPrepared,
                        versions = emptyMap(),
                        hasOlder = false,
                        newerCount = 0,
                    ),
                )
            }
            advanceFrames(3)
        }
        advanceFrames(6)

        val messageListDelta = messageListRecomposeCount - messageListBefore
        val lazyDelta = lazyColumnRecomposeCount - lazyBefore
        val fabDelta = followFabRecomposeCount - fabBefore
        val headerDelta = headerRecomposeCount - headerBefore
        val footerDelta = footerRecomposeCount - footerBefore

        assertEquals(
            "MessageList must recompose exactly once per input emission (no 2x backwards-write recomposition from LiveTurnStatsHolder, got $messageListDelta)",
            20,
            messageListDelta,
        )

        // Latest live stats (step 20: prompt=100500, completion=8010 => 108.5k tok; model=4500ms, ttft=500ms => 2002.5tok/s)
        compose.onNodeWithText("2002.5tok/s", substring = true).assertIsDisplayed()
        compose.onNodeWithText("108.5k tok", substring = true).assertIsDisplayed()
        val finalStatsHeight = compose.onNodeWithText("2002.5tok/s", substring = true)
            .getUnclippedBoundsInRoot().let { it.bottom - it.top }
        assertEquals(
            "Streaming MessageStatsLine must stay fixed single-line height on narrow screen",
            initialStatsHeight.value,
            finalStatsHeight.value,
            1f,
        )

        assertEquals(
            "20 pure-thinking + live-stats updates must skip MessageListBody (0 LazyColumn recompositions, got $lazyDelta)",
            0,
            lazyDelta,
        )
        assertEquals(
            "20 pure-thinking + live-stats updates must skip MessageListBody (0 FollowFab recompositions, got $fabDelta)",
            0,
            fabDelta,
        )
        assertEquals(
            "20 pure-thinking + live-stats updates must cause 0 TurnHeaderRowItem recompositions (got $headerDelta)",
            0,
            headerDelta,
        )
        assertEquals(
            "20 pure-thinking + live-stats updates must cause 0 TurnFooterRowItem recompositions (got $footerDelta)",
            0,
            footerDelta,
        )

        // Verify ProcessExecutionSheetHost on the same preparedPagesFlow still displays live thinking text (zero regression).
        compose.runOnIdle { showSheet = true }
        advanceFrames(15)
        compose.onNodeWithText("思考了", substring = true).performClick()
        advanceFrames(15)
        compose.onNodeWithText("THINK_LIVE_MARKER_20", substring = true).assertExists()

        // Push step 21 while sheet is open and verify live update arrives inside sheet.
        val step21Msgs = listOf(userMsg, buildAssistant(21))
        val step21Prepared = buildPrepared(step21Msgs)
        compose.runOnIdle {
            messages = step21Msgs
            preparedMessages = step21Prepared
            pagesFlow.value = mapOf(
                sid to PreparedChatContent(
                    messages = step21Msgs,
                    bodies = step21Prepared,
                    versions = emptyMap(),
                    hasOlder = false,
                    newerCount = 0,
                ),
            )
        }
        advanceFrames(10)
        compose.onNodeWithText("THINK_LIVE_MARKER_21", substring = true).assertExists()
    }

    @Test
    fun liveTurnStatsUpdateInsideLazyColumnCausesZeroLayoutPasses() {
        compose.mainClock.autoAdvance = false

        val liveStatsHolder = LiveTurnStatsHolder().apply {
            seedInitialIfUnset("a1", buildAssistant(0))
        }
        val stableMsg = buildAssistant(0)
        val stableFooterRow = ChatTimelineRow.TurnFooter(
            stableKey = "a1#ftr",
            messageIndex = 0,
            messageId = "a1",
            turnHeadMessageId = "a1",
            turnActive = true,
            isGreeting = false,
            deliverables = emptyList(),
            copyableText = null,
            statsMessage = null,
            liveStatsEnabled = true,
            gapAfter = ChatRowGap.None,
        )
        var layoutPasses = 0

        compose.setContent {
            MioTheme {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity.density, fontScale = 1.5f),
                    LocalLiveTurnStats provides liveStatsHolder,
                ) {
                    val listState = rememberLazyListState()
                    val follow = remember { FollowState(detachBandPx = 48f, attachBandPx = 24f) }
                    val touch = remember { ListTouchFlag() }
                    val controller = remember(listState, follow, touch) { MessageScrollController(listState, follow, touch) }
                    LaunchedEffect(listState) {
                        snapshotFlow { listState.layoutInfo }.collect { layoutPasses++ }
                    }
                    MessageFollowEffect(scroll = controller, probeSlot = 0)
                    Box(Modifier.width(260.dp).height(500.dp)) {
                        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                            item(key = "a1#ftr") {
                                TurnFooterRowItem(
                                    row = stableFooterRow,
                                    message = stableMsg,
                                    versions = null,
                                    config = MessageDisplayConfig(tokenStats = true),
                                    actions = MessageListActions(),
                                    sessionBusy = true,
                                    ttsPhase = null,
                                    onListen = null,
                                    readOnly = false,
                                )
                            }
                        }
                    }
                }
            }
        }
        advanceFrames(8)
        compose.onNodeWithText("1req · 10.0tok/s", substring = true).assertIsDisplayed()
        assertTrue("Expected initial LazyColumn layout pass", layoutPasses > 0)

        val passesBefore = layoutPasses
        for (step in 1..20) {
            compose.runOnIdle { liveStatsHolder.commit("a1", buildAssistant(step)) }
            advanceFrames(3)
        }
        advanceFrames(4)

        val passesDelta = layoutPasses - passesBefore
        compose.onNodeWithText("2002.5tok/s", substring = true).assertIsDisplayed()
        val speedBounds = compose.onNodeWithText("2002.5tok/s", substring = true).getUnclippedBoundsInRoot()
        val tokBounds = compose.onNodeWithText("108.5k tok", substring = true).getUnclippedBoundsInRoot()
        assertEquals(
            "Streaming MessageStatsLine must keep both blocks on the same single line even at 260dp/1.5x fontScale",
            speedBounds.top.value,
            tokBounds.top.value,
            2f,
        )
        val renderedLineHeightDp = (speedBounds.bottom - speedBounds.top).value
        assertTrue(
            "Streaming MessageStatsLine must scale fixed boundary height for 1.5x fontScale without vertical clipping (got ${renderedLineHeightDp}dp)",
            renderedLineHeightDp >= 22f,
        )
        assertEquals(
            "Live stats updates during streaming must trigger 0 LazyColumn layoutInfo / MessageFollowEffect passes (got $passesDelta)",
            0,
            passesDelta,
        )
    }

    @Test
    fun snapshotCacheRefreshesWhenSummaryCardPreparedArtifactChangesDuringGeneration() {
        val config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, tokenStats = true)
        val inputs = MarkdownDisplayInputs(latex = false, skin = null, macro = null, markdown = true)
        val summaryMsg = ChatMessage(
            id = "sum-1",
            role = ChatRole.Assistant,
            parts = listOf(ChatMessagePart.Summary("**摘要标题**\n\n已完成分析。", "u0", "a0")),
        )
        val liveMsg = buildAssistant(0)
        val msgs = listOf(summaryMsg, liveMsg)

        val plainPrepared = mapOf(
            "sum-1" to PreparedMessage.plain(summaryMsg, markdownEnabled = true, latexEnabled = false),
            "a1" to PreparedMessage.plain(liveMsg, markdownEnabled = true, latexEnabled = false),
        )
        val rowsCache = ChatTimelineRowsCache()
        val turns1 = computeTurnPresentations(msgs, plainPrepared, generating = true, newerCount = 0, config = config)
        val rows1 = rowsCache.resolve(msgs, turns1, plainPrepared, generating = true, newerCount = 0, hasUserMessage = true, config = config, readOnly = false)
        val snapshotCache = MessageListRenderSnapshotCache()
        val snap1 = snapshotCache.resolve(msgs, plainPrepared, rows1, generating = true, newerCount = 0)

        // Async Markdown artifact finishes compiling for SummaryCard while assistant turn is still generating.
        val compiledSummaryArtifact = parseToArtifactCached("**摘要标题**\n\n已完成分析。", latex = false, cacheResult = false)
        val updatedPrepared = mapOf(
            "sum-1" to PreparedMessage(summaryMsg, summaryMsg.parts, mapOf(0 to compiledSummaryArtifact), 1, inputs),
            "a1" to PreparedMessage.plain(liveMsg, markdownEnabled = true, latexEnabled = false),
        )
        val turns2 = computeTurnPresentations(msgs, updatedPrepared, generating = true, newerCount = 0, config = config)
        val rows2 = rowsCache.resolve(msgs, turns2, updatedPrepared, generating = true, newerCount = 0, hasUserMessage = true, config = config, readOnly = false)
        val snap2 = snapshotCache.resolve(msgs, updatedPrepared, rows2, generating = true, newerCount = 0)

        assertNotSame(
            "SummaryCard receiving compiled MarkdownArtifact during active generation must NOT be swallowed by snapshot cache",
            snap1.preparedMessages["sum-1"],
            snap2.preparedMessages["sum-1"],
        )
    }
}
