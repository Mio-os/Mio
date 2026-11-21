package com.mine.minechat.feature.chat.component

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.MessageSource
import com.mine.minechat.core.model.ReceiptPlacement
import com.mine.minechat.core.repository.di.repositoryModule
import com.mine.minechat.feature.chat.ChatUiState
import com.mine.minechat.feature.chat.LiveGeneration
import com.mine.minechat.feature.chat.LruMap
import com.mine.minechat.feature.chat.message.MessageDisplayConfig
import com.mine.minechat.feature.chat.message.SavedScroll
import com.mine.minechat.feature.chat.message.SavedScrollStore
import com.mine.minechat.feature.chat.message.bottomAnchorPadding
import com.mine.minechat.feature.chat.message.parts.richtext.FinalMarkdownCache
import com.mine.minechat.feature.chat.message.parts.richtext.FinalMarkdownDiskStore
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentHost
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentPreheat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeReturnBurstTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val files = TemporaryFolder()
    private val home = HomeChatWindow()
    private val projection = MutableStateFlow(ChatUiState())
    private val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry.createUnsafe(this) }
    private val padding = PaddingValues(bottom = 80.dp)
    private var mounted by mutableStateOf(false)
    private var covered by mutableStateOf(false)
    private var lastCollected: ChatUiState? = null
    private lateinit var reader: BurstFrameReader
    private lateinit var markdown: FinalMarkdownCache
    private var anchor: SavedScroll? = null
    private val scroll = object : SavedScrollStore {
        override fun get(sessionId: String) = anchor
        override fun set(sessionId: String, value: SavedScroll) { anchor = value }
        override fun remove(sessionId: String) { anchor = null }
    }

    @Before fun setup() {
        val context: Context = ApplicationProvider.getApplicationContext()
        markdown = FinalMarkdownCache(FinalMarkdownDiskStore(files.newFolder()))
        startKoin {
            androidContext(context)
            modules(repositoryModule, module {
                single { markdown }
                single { RichContentPreheat(get<SettingsRepository>(), RichContentHost(context)) }
            })
        }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MineChatTheme {
                val root = LocalView.current as RootForTest
                val gap = with(LocalDensity.current) { bottomAnchorPadding(padding).roundToPx() }
                val probe = remember(root, gap) { BurstFrameReader(root, gap) }
                SideEffect { reader = probe }
                val holder = rememberSaveableStateHolder()
                Box(Modifier.fillMaxSize()) {
                    if (mounted) holder.SaveableStateProvider(requireNotNull(projection.value.sessionId)) {
                        CompositionLocalProvider(LocalLifecycleOwner provides owner, com.mine.minechat.core.designsystem.component.LocalNavForeground provides !covered) {
                            val state by projection.collectAsStateWithLifecycle()
                            SideEffect { lastCollected = state }
                            Box(Modifier.fillMaxSize().testTag("main-chat")) {
                                ChatSessionSwitcher(state, remember { LruMap(4) }, MessageDisplayConfig(avatarSurge = false),
                                    homeWindow = home, returning = remember { home.departure }, skin = null, skinReady = true,
                                    macroEvaluator = null, savedScroll = scroll, onRegenerate = {}, onSwipeVersion = { _, _ -> },
                                    onDeleteMessage = {}, onEditMessage = { _, _ -> }, onLoadPage = {}, onWarmPages = {},
                                    onJumpToLatest = {}, innerPadding = padding)
                            }
                        }
                    }
                }
            }
        }
    }

    @After fun teardown() { compose.mainClock.autoAdvance = true; stopKoin() }
    @Test fun firstPayload() = runCases(Kind.Empty)
    @Test fun appendToVisibleReply() = runCases(Kind.Append)
    @Test fun appendAndFinish() = runCases(Kind.Finish)
    @Test fun backlogBeforeAndAfterFirstFrame() = runCases(Kind.Split)
    @Test fun firstWrappedParagraph() = runCases(Kind.WrappedFirst)
    @Test fun appendWrappedParagraph() = runCases(Kind.WrappedAppend)
    @Test fun childReceiptAndRunningParent() = runCases(Kind.ChildLive)
    @Test fun childReceiptAndFinishedParent() = runCases(Kind.ChildDone)

    @Test fun departureAndSparseBaselines() {
        val failures = listOf(
            replay(Kind.Empty, "early", 42, 0, false),
            replay(Kind.Empty, "late", 42, 7, false),
            replay(Kind.Empty, "sparse", 42, 7, false, sparse = true),
            replay(Kind.Empty, "foreground-reading", 42, 7, true, leave = false),
            replay(Kind.Empty, "return-with-old-send", 42, 0, true, sentBeforeReturn = true),
            replay(Kind.Finish, "sparse-finish", 42, 7, false, sparse = true),
            replay(Kind.ChildDone, "sparse-receipt", 42, 7, false, sparse = true),
            replay(Kind.Empty, "sparse-stream", 42, 7, false, sparse = true, stream = true),
            replay(Kind.Empty, "immediate-return", 42, 0, false, retain = true),
        )
        assertTrue("baseline cases: $failures", failures.all(String::isEmpty))
    }

    private enum class Kind { Empty, Append, Finish, Split, ChildLive, ChildDone, WrappedFirst, WrappedAppend }
    // A value of 1 publishes immediately AFTER the first returned layout, 7 during the
    // transition and 17 after resume. Zero publishes while the composition is still absent.
    private fun runCases(kind: Kind) {
        val failed = mutableListOf<String>()
        // Each repeated Markdown hard-break record adds 96 px in this fixture. The measured
        // readable viewport is 1344 px, giving 0.5, 3, 8 and 16 viewports of additional text.
        for (lines in listOf(7, 42, 112, 224)) for (delivery in listOf(0, 1, 7, 17)) for (reading in listOf(false, true)) {
            val id = "${kind.name}-$lines-$delivery-${if (reading) "read" else "tail"}"
            val issue = replay(kind, id, lines, delivery, reading)
            if (issue.isNotEmpty()) failed += "$id=$issue"
        }
        assertTrue("Burst acceptance violations: ${failed.joinToString()}", failed.isEmpty())
    }

    private fun replay(kind: Kind, id: String, lines: Int, delivery: Int, reading: Boolean, sparse: Boolean = false,
        leave: Boolean = true, stream: Boolean = false, retain: Boolean = false, sentBeforeReturn: Boolean = false): String {
        val body = "reply-$id"
        val end = "END-$id"
        val coveredBody = if (kind == Kind.Split) body + (1..14).joinToString("") { "  \n后台已到第 $it 行" } else body
        val text = buildString {
            append(coveredBody)
            if (kind == Kind.WrappedFirst || kind == Kind.WrappedAppend) {
                repeat(lines * 2) { append("在首页停留期间，助手仍在逐字生成这段答复。") }
                append(end)
            } else {
                repeat(lines) { append("  \n"); append(if (it == lines - 1) end else "正文第 ${it + 1} 行") }
            }
        }
        val history = if (sparse) listOf(row("h27", "history-27?").copy(role = ChatRole.User))
            else (0..27).map { index ->
                val message = row("h$index", "history-$index")
                if (sentBeforeReturn && index == 27) message.copy(role = ChatRole.User) else message
            }
        val child = kind == Kind.ChildLive || kind == Kind.ChildDone
        val running = kind != Kind.ChildDone && kind != Kind.Finish
        val short = kind in listOf(Kind.Append, Kind.Finish, Kind.Split, Kind.WrappedAppend)
        val previous = when {
            child -> history
            short -> history + row("reply", body)
            else -> history + ChatMessage("reply", ChatRole.Assistant, emptyList())
        }
        val receipt = row("receipt", "child report").copy(role = ChatRole.User, source = MessageSource.SUBAGENT,
            receiptPlacement = ReceiptPlacement.NEW_RUN)
        val latest = history + (if (child) listOf(receipt) else emptyList()) + row("reply", text)
        val initial = ChatUiState(sessionId = id, messages = previous, generating = !child,
            liveReplyId = "reply".takeUnless { child }, awaitingFirstToken = !short && !child)
        val updated = initial.copy(messages = latest, generating = running, liveReplyId = "reply".takeIf { running },
            awaitingFirstToken = false, sentMessageId = history.last().id.takeIf { sentBeforeReturn })
        val marker = if (reading) "history-6" else if (sparse) "history-27?" else "history-27"
        fun sample(number: Int, suffix: String = end) = compose.runOnUiThread { reader.read(number, body, suffix, marker) }
        compose.runOnIdle {
            anchor = if (reading) SavedScroll("h6", 7) else SavedScroll.Bottom
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            projection.value = initial
            mounted = true
        }
        compose.waitUntil(15_000) { frame(); sample(-1).oldY != null }
        repeat(18) { frame() }
        val before = sample(-1)
        if (retain) {
            compose.runOnIdle { home.leave(id); covered = true; projection.value = updated }
            repeat(3) { frame() }
            compose.runOnIdle { covered = false }
        } else if (leave) {
            compose.runOnIdle {
                home.leave(id)
                owner.lifecycle.currentState = Lifecycle.State.CREATED
                mounted = false
            }
            frame()
            assertTrue("chat still mounted $id", compose.onAllNodesWithTag("main-chat").fetchSemanticsNodes().isEmpty())
            compose.mainClock.advanceTimeBy(3000)
            if (delivery == 0) {
                if (child || !running) {
                    val live = if (running) LiveGeneration("reply", id, parts = latest.last().parts) else null
                    runBlocking { requireNotNull(home.departure).prepareTimeline(if (running) latest.dropLast(1) else latest, 0, markdown, live) }
                }
                projection.value = updated
            } else if (kind == Kind.Split) {
                projection.value = initial.copy(messages = history + row("reply", coveredBody))
            }
            compose.runOnIdle {
                owner.lifecycle.currentState = Lifecycle.State.STARTED
                mounted = true
            }
        }
        val frames = mutableListOf<BurstFrame>()
        var firstBaselineMatches = false
        repeat(52) { index ->
            if (index == 16) compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
            if (stream && index in delivery until delivery + 12) compose.runOnIdle {
                val remaining = (delivery + 11 - index) * 3
                projection.value = updated.copy(messages = latest.dropLast(1) + row("reply", text.dropLast(remaining)))
            } else if (delivery > 0 && index == delivery) compose.runOnIdle { projection.value = updated }
            frame()
            frames += sample(index + 1)
            if (index == 0) {
                val first = frames.single()
                firstBaselineMatches = first.oldY != null && first.oldY == before.oldY
                compose.runOnIdle { home.returned() }
            }
        }
        // Detached readers deliberately cannot see the final glyph. Verify publication and
        // allow asynchronous preparation to settle without scrolling the reader to inspect it.
        if (sparse) compose.waitUntil(10_000) {
            frame(); frames += sample(frames.size + 1)
            (frames.last().itemHeight ?: 0) > frames.last().viewport * 2
        }
        repeat(18) { frame(); frames += sample(frames.size + 1) }
        assertEquals("component did not receive latest projection $id", updated, lastCollected)
        val result = assessBurst(frames, before.oldY, true)
        val first = frames.first()
        val last = frames.last()
        if (sparse) assertTrue("test needs visible writing", last.visibleEnd > first.viewport / 2)
        val bad = buildList {
            if (result.missingAllFrames > 0) add("blank")
            if (result.missingHistoryFrames > 0 || result.historyDriftPx > 2) add("read-position")
            if (!firstBaselineMatches) add("wrong-first")
            if (!reading && delivery > 0 && result.firstCurrent) add("early-payload")
            if (!reading && (result.reverseRowPx > 2 || result.reverseTextPx > 2)) add("rebound")
            if (!reading && result.largestTextStep > 20) add("over-20px")
            if (!reading && result.largestTextStep * 2 >= first.viewport) add("half-screen")
        }
        println("BURST|$id|${first.viewport}|${before.itemHeight ?: 0}|${first.itemHeight ?: 0}|${last.itemHeight ?: 0}|" +
            "${result.firstCurrent}|${result.largestHeightStep}|${result.largestTextStep}|${result.reverseRowPx}|${result.reverseTextPx}|" +
            "${result.historyDriftPx}|${result.missingHistoryFrames}|${result.missingAllFrames}|${result.maxHeightFrame}|${result.maxTextFrame}|" +
            "${last.lines}|${last.hasLastLine}|$firstBaselineMatches|${bad.joinToString(",").ifEmpty { "ok" }}")
        frames.forEach { println(it.record(id)) }
        compose.runOnIdle { mounted = false }
        frame()
        // Independent full-tail projection, without driving a gesture or button in the test.
        compose.runOnIdle {
            anchor = SavedScroll.Bottom
            projection.value = updated.copy(sessionId = "$id-latest", coldSessionRestore = true)
            mounted = true
        }
        compose.waitUntil(10_000) { frame(); sample(-1).hasLastLine }
        assertTrue("tail payload incomplete $id", sample(-1).lines >= lines + 1)
        compose.runOnIdle { mounted = false }
        frame()
        return bad.joinToString(",")
    }

    private fun frame() {
        compose.runOnUiThread { Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private fun row(id: String, value: String) = ChatMessage(id, ChatRole.Assistant, listOf(ChatMessagePart.Text(value)))
}
