package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.component.HomeChatWindow
import com.mine.mio.feature.chat.component.LocalDepartureRead
import com.mine.mio.feature.chat.component.LocalHomeChatWindow
import com.mine.mio.feature.chat.component.PreparedChatContent
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownDisplayInputs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeProcessRecoveryLayoutTest {
    @get:Rule val compose = createComposeRule()
    private val home = HomeChatWindow()
    private val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry.createUnsafe(this) }
    private val history = (0..27).map { ChatMessage("h$it", ChatRole.User, listOf(ChatMessagePart.Text("history-$it"))) }
    private val thought = ChatMessagePart.Thinking("THINK_MARKER short", createdAt = 1000L, finishedAt = 2000L)
    private val tool = ChatMessagePart.Tool("audit", "TOOL_MARKER short", running = true, toolCallId = "tool")
    private var tail by mutableStateOf(ChatMessage("reply", ChatRole.Assistant, listOf(thought, tool)))
    private var mounted by mutableStateOf(true)
    private lateinit var root: RootForTest
    private var saved: SavedScroll? = SavedScroll.Bottom
    private val savedScroll = object : SavedScrollStore {
        override fun get(sessionId: String) = saved
        override fun set(sessionId: String, value: SavedScroll) { saved = value }
        override fun remove(sessionId: String) { saved = null }
    }

    @Test fun delayedExpandedThinkingWaitsForItsActualAnimatedHeight() = verify(thinking = true)
    @Test fun delayedExpandedToolWaitsForItsFormattedContentHeight() = verify(thinking = false)
    @Test fun coldToolPreparationStillPreservesTheReturnedThinkingAnchor() = verify(thinking = true, evictPrepared = true)
    @Test fun coldToolPreparationStillPreservesTheReturnedToolAnchor() = verify(thinking = false, evictPrepared = true)
    @Test fun thinkingSegmentsSurviveTwoHomeTripsWithColdPreparation() = verify(thinking = true, evictPrepared = true, markdown = true, trips = 2)
    @Test fun expandedToolSurvivesTwoHomeTripsWithMarkdownAndMathEnabled() = verify(thinking = false, evictPrepared = true, markdown = true, trips = 2)

    @Test fun leavingAfterScrollingToAnotherRestoredBodyRowSavesCurrentBlock() {
        val localHome = HomeChatWindow()
        val msg = ChatMessage("reply", ChatRole.Assistant, listOf(ChatMessagePart.Text((0..20).joinToString("\n\n") { "body-$it" })))
        val messages = listOf(msg)
        val rows = listOf(MessageReadRow(0))
        val restored = SavedScroll("reply", 7, SavedBodyBlock(0, 0, 7, 393, 1f, 1f))
        // 100.dp at xhdpi (density = 2f) = 200px -> block #4 + 13px = 813px
        val list = LazyListState(firstVisibleItemIndex = 0, firstVisibleItemScrollOffset = 813)
        val positions = BodyReadPositions()
        val follow = FollowState(24f, 12f).also { it.holdRead("fixture") }
        val scroll = MessageScrollController(list, follow, ListTouchFlag())
        compose.setContent {
            MioTheme {
                SideEffect {
                    localHome.displayed("s", PreparedChatContent(messages, emptyMap(), emptyMap(), false, 0),
                        false, MarkdownDisplayInputs(false, null, null), null)
                }
                CompositionLocalProvider(LocalHomeChatWindow provides localHome) {
                    MessageListScrollEffects(scroll, "s", null, 0, 0f, null, false,
                        positions = positions, messages = messages, rows = rows, restoredPosition = restored)
                    LazyColumn(
                        Modifier.width(240.dp).height(180.dp).onGloballyPositioned { positions.viewport = it },
                        state = list,
                    ) {
                        item(key = rows[0].key(messages)) {
                            androidx.compose.foundation.layout.Column {
                                repeat(10) { index ->
                                    Box(Modifier.width(240.dp).height(100.dp).onGloballyPositioned {
                                        positions.place(ReadBlockKey("reply", 0, index), it, 393, Density(1f))
                                    })
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.runOnIdle {
            localHome.leave("s")
            val read = requireNotNull(localHome.departure?.read)
            assertEquals(4, read.position.block?.ordinal)
            assertEquals(13, read.position.block?.offset)
        }
    }

    private fun verify(thinking: Boolean, evictPrepared: Boolean = false, markdown: Boolean = false, trips: Int = 1) {
        if (markdown) tail = tail.copy(parts = listOf(
            thought.copy(content = "THINK_MARKER **short** with ${'$'}a+b${'$'}"), tool,
        ))
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        compose.setContent {
            MioTheme {
                val view = LocalView.current as RootForTest
                SideEffect { root = view }
                val holder = rememberSaveableStateHolder()
                Box(Modifier.width(393.dp).height(800.dp)) {
                    if (mounted) holder.SaveableStateProvider("main") {
                        val returning = remember { home.departure }
                        val recovery = returning?.recovery
                        val messages = history + tail
                        recovery?.observePublication(tail)
                        SideEffect {
                            home.displayed("main", PreparedChatContent(messages, emptyMap(), emptyMap(), false, 0),
                                markdown, MarkdownDisplayInputs(markdown, null, null), null, tail)
                        }
                        CompositionLocalProvider(
                            LocalLifecycleOwner provides owner,
                            LocalHomeChatWindow provides home,
                            LocalDepartureRead provides returning?.read,
                            LocalHomeTextRecovery provides recovery,
                            LocalHomeReturnPresentation provides (returning != null),
                            LocalPendingTail provides (recovery?.pending(tail) == true),
                            LocalTailChange provides rememberTailChange("main", tail),
                            LocalMainTailId provides tail.id,
                        ) {
                            MessageList(messages = messages, generating = true, versions = emptyMap(),
                                onRegenerate = {}, onSwipeVersion = { _, _ -> }, onDelete = {}, onEdit = { _, _ -> },
                                innerPadding = PaddingValues(bottom = 80.dp), sessionId = "main", savedScroll = savedScroll,
                                restoreCold = returning != null,
                                config = MessageDisplayConfig(markdownEnabled = markdown, latexEnabled = markdown, avatarSurge = false))
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        click("正在调用 audit")
        click("思考了", substring = true)
        click("工具：audit")
        compose.mainClock.autoAdvance = false
        try {
            // Formatting runs on Default, outside the virtual Compose frame clock.
            // Start the departure trace only after both real expanded contents arrived.
            compose.waitUntil(20_000) {
                frame()
                sample().let { it.thinkingHeight > 0 && it.toolHeight > 0 }
            }
            repeat(40) { frame() }
            if (sample().detached) compose.onNodeWithContentDescription("回到底部").performClick()
            repeat(35) { frame() }
            repeat(trips) { trip ->
                val before = sample()
                assertEquals("First trip follows; backlog must preserve reading on the next trip", trip > 0, before.detached)
                assertTrue("Both production details must really be open", before.thinkingHeight > 0 && before.toolHeight > 0)
                val currentThought = tail.parts[0] as ChatMessagePart.Thinking
                val currentTool = tail.parts[1] as ChatMessagePart.Tool
                // Two trips remain below the intentional 50-line code preview limit.
                val growthLines = if (trips > 1 && !thinking) 20 else 80
                compose.runOnIdle {
                    home.leave("main")
                    owner.lifecycle.currentState = Lifecycle.State.CREATED
                    mounted = false
                }
                frame()
                assertEquals(!before.detached, checkNotNull(home.departure?.read).following)
                if (evictPrepared) {
                    kotlinx.coroutines.runBlocking {
                        repeat(160) { index ->
                            com.mine.mio.core.contentui.JsonContentCompiler.prepare(com.mine.mio.core.contentui.ContentRequest(
                                com.mine.mio.core.contentui.ContentInput("pressure-$index", "evict-code-cache-$index"), 1, 1))
                        }
                    }
                    assertTrue("The real prepared-code cache must be cold before remount", com.mine.mio.core.contentui.JsonContentCompiler.cached(
                        com.mine.mio.core.contentui.ContentRequest(com.mine.mio.core.contentui.ContentInput("probe", currentTool.content), 1, 1)) == null)
                }
                val target = tail.copy(parts = if (thinking) listOf(
                    currentThought.copy(content = currentThought.content + (1..growthLines).joinToString("") { "\nTHINK $trip $it" }), currentTool,
                ) else listOf(currentThought, currentTool.copy(content = currentTool.content + (1..growthLines).joinToString("") { "\nTOOL $trip $it" }, running = trip < trips - 1)))
                compose.runOnIdle {
                    home.captureReturnSource(history + target)
                    owner.lifecycle.currentState = Lifecycle.State.STARTED
                    mounted = true
                }
                frame()
                assertEquals("The returned first layout must preserve the actual read anchor", before.historyY, sample().historyY, 1f)
                repeat(6) { frame() }
                compose.runOnIdle { home.returned(); owner.lifecycle.currentState = Lifecycle.State.RESUMED; tail = target }
                val trace = mutableListOf<Sample>()
                compose.waitUntil(20_000) {
                    frame(); trace += sample()
                    trace.last().let { if (thinking) it.thinkingHeight > before.thinkingHeight + 100 else it.toolHeight > before.toolHeight + 100 }
                }
                repeat(80) { frame(); trace += sample() }
                val after = trace.last()
                println("HOME_PROCESS thinking=$thinking markdown=$markdown trip=$trip before=$before after=$after")
                assertTrue("The fixture must deliver a real large layout", if (thinking) after.thinkingHeight > before.thinkingHeight + 100
                    else after.toolHeight > before.toolHeight + 100)
                assertTrue("Recovered backlog crossing the band must hold reading", after.detached)
                trace.forEach { assertEquals("Background source must never pull the visible history", before.historyY, it.historyY, 1f) }
                assertEquals("The list offset must remain at the departed read position", before.scroll, after.scroll, 0.001f)
            }
        } finally { compose.mainClock.autoAdvance = true }
    }

    private fun click(text: String, substring: Boolean = false) {
        compose.onNodeWithText(text, substring = substring).performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitForIdle()
    }

    private fun sample(): Sample = compose.runOnUiThread {
        val nodes = flatten(root.semanticsOwner.unmergedRootSemanticsNode).filter { node ->
            generateSequence(node.layoutInfo) { it.parentInfo }.all { it.isPlaced }
        }.toList()
        fun text(node: SemanticsNode) = node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty()
        fun height(marker: String) = nodes.filter { text(it).contains(marker) }.sumOf { it.size.height }
        val y = nodes.firstOrNull { text(it) == "history-27" }?.layoutInfo?.coordinates?.localToRoot(Offset.Zero)?.y ?: Float.NaN
        val axis = nodes.first { it.config.getOrNull(SemanticsActions.ScrollToIndex) != null }
            .config[SemanticsProperties.VerticalScrollAxisRange]
        Sample(axis.value(), y, height("THINK"), height("TOOL"),
            nodes.any { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("回到底部") == true })
    }

    private fun frame() {
        compose.runOnUiThread { Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }
    private fun flatten(node: SemanticsNode): Sequence<SemanticsNode> = sequenceOf(node) + node.children.asSequence().flatMap(::flatten)
    private data class Sample(val scroll: Float, val historyY: Float, val thinkingHeight: Int, val toolHeight: Int, val detached: Boolean)
}
