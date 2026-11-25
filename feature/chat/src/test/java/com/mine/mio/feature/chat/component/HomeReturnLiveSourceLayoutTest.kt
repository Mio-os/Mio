package com.mine.mio.feature.chat.component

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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.repository.di.repositoryModule
import com.mine.mio.feature.chat.ChatUiState
import com.mine.mio.feature.chat.LruMap
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.SavedScroll
import com.mine.mio.feature.chat.message.SavedScrollStore
import com.mine.mio.feature.chat.message.bottomAnchorPadding
import com.mine.mio.feature.chat.message.parts.richtext.FinalMarkdownCache
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentHost
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentPreheat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

/** The large source is created after the recovery checkpoint, unlike delayed Home backlog publication. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeReturnLiveSourceLayoutTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val files = TemporaryFolder()
    private val home = HomeChatWindow()
    private val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry.createUnsafe(this) }
    private val padding = PaddingValues(bottom = 80.dp)
    private var mounted by mutableStateOf(false)
    private var state by mutableStateOf(ChatUiState())
    private lateinit var root: RootForTest
    private lateinit var fabLabel: String
    private var gap = 0
    private var saved: SavedScroll? = SavedScroll.Bottom
    private val scroll = object : SavedScrollStore {
        override fun get(sessionId: String) = saved
        override fun set(sessionId: String, value: SavedScroll) { saved = value }
        override fun remove(sessionId: String) { saved = null }
    }

    @Before fun setup() {
        val context: Context = ApplicationProvider.getApplicationContext()
        fabLabel = context.getString(R.string.chat_scroll_to_bottom)
        startKoin {
            androidContext(context)
            modules(repositoryModule, module {
                single { FinalMarkdownCache() }
                single { RichContentPreheat(get<SettingsRepository>(), RichContentHost(context)) }
            })
        }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MioTheme {
                val view = LocalView.current as RootForTest
                val bottom = with(LocalDensity.current) { bottomAnchorPadding(padding).roundToPx() }
                SideEffect { root = view; gap = bottom }
                val holder = rememberSaveableStateHolder()
                Box(Modifier.fillMaxSize()) {
                    if (mounted) holder.SaveableStateProvider("session") {
                        CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                            ChatSessionSwitcher(
                                state, remember { LruMap(4) }, MessageDisplayConfig(avatarSurge = false),
                                homeWindow = home, returning = remember { home.departure },
                                skin = null, skinReady = true, macroEvaluator = null, savedScroll = scroll,
                                onRegenerate = {}, onSwipeVersion = { _, _ -> }, onDeleteMessage = {}, onEditMessage = { _, _ -> },
                                onLoadPage = {}, onWarmPages = {}, onJumpToLatest = {}, innerPadding = padding,
                            )
                        }
                    }
                }
            }
        }
    }

    @After fun teardown() { compose.mainClock.autoAdvance = true; stopKoin() }
    @Test fun firstLargePacketCreatedAfterReturnFollows() = verify(emptyReply = true)
    @Test fun largeAppendCreatedAfterReturnFollows() = verify(emptyReply = false)

    private fun verify(emptyReply: Boolean) {
        val history = (0..27).map { ChatMessage("h$it", ChatRole.User, listOf(ChatMessagePart.Text("history-$it"))) }
        val original = if (emptyReply) emptyList() else listOf(ChatMessagePart.Text("Live Reply"))
        val messages = history + ChatMessage("reply", ChatRole.Assistant, original)
        compose.runOnIdle {
            state = ChatUiState(sessionId = "session", messages = messages, generating = true,
                liveReplyId = "reply", awaitingFirstToken = emptyReply, coldSessionRestore = true)
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            mounted = true
        }
        compose.waitUntil(15_000) { frame(); sample().historyY != null }
        repeat(24) { frame() }
        val departed = sample()
        assertFalse("Initial fixture must follow", departed.detached)
        compose.runOnIdle {
            home.leave("session")
            owner.lifecycle.currentState = Lifecycle.State.CREATED
            mounted = false
        }
        frame()
        assertNotNull("The test must capture a real departure read", home.departure?.read)
        compose.runOnIdle {
            // No new source existed while away: the later large payload cannot be classified as backlog.
            home.captureReturnSource(messages)
            owner.lifecycle.currentState = Lifecycle.State.STARTED
            mounted = true
        }
        frame()
        assertEquals("Return must restore the departed content", departed.historyY, sample().historyY)
        compose.runOnIdle { home.returned(); owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        repeat(24) { frame() }
        val before = sample()
        assertFalse("Unchanged recovery must resume following", before.detached)

        val body = "Live Reply" + (1..80).joinToString("") { "  \nLive line $it" } + "  \nLIVE END"
        compose.runOnIdle {
            state = state.copy(messages = history + ChatMessage("reply", ChatRole.Assistant, listOf(ChatMessagePart.Text(body))),
                awaitingFirstToken = false)
        }
        val frames = mutableListOf<Sample>()
        try {
            compose.waitUntil(30_000) { frame(); frames += sample(); frames.last().lastLineVisible }
        } catch (failure: Throwable) {
            throw AssertionError("live append empty=$emptyReply sourceChars=${body.length} actual=${frames.lastOrNull()} saved=$saved " +
                "return=${home.returnSource?.read} generating=${state.generating}", failure)
        }
        repeat(24) { frame(); frames += sample() }
        val last = frames.last()
        assertTrue("The actual text must exceed a viewport", last.textHeight > last.anchor)
        assertTrue("Following must cause real outer-list movement", last.scroll > before.scroll)
        assertTrue("A new live source must never become a Home read hold", frames.none { it.detached })
        assertTrue("The real final baseline must be in the readable viewport", last.lastLineVisible)
    }

    private fun sample(): Sample = compose.runOnUiThread {
        val tree = root.semanticsOwner.unmergedRootSemanticsNode
        val anchor = tree.size.height - gap
        val nodes = flatten(tree).filter { node ->
            generateSequence(node.layoutInfo) { it.parentInfo }.all { it.isPlaced }
        }.toList()
        val scroll = nodes.firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.value?.invoke() } ?: -1f
        val detached = nodes.any { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(fabLabel) == true }
        fun text(node: SemanticsNode) = node.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
        val history = nodes.firstOrNull { text(it) == "history-27" }
        val reply = nodes.firstOrNull { text(it)?.startsWith("Live Reply") == true }
        val layouts = mutableListOf<TextLayoutResult>()
        reply?.config?.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        val layout = layouts.firstOrNull()
        val top = reply?.layoutInfo?.coordinates?.localToRoot(Offset.Zero)?.y
        val lastY = if (layout == null || top == null) null else top + layout.getLineBaseline(layout.lineCount - 1)
        val lastVisible = layout?.layoutInput?.text?.text?.endsWith("LIVE END") == true && lastY != null &&
            lastY in 0f..anchor.toFloat() && reply!!.boundsInRoot.height > 0
        Sample(scroll, detached, history?.layoutInfo?.coordinates?.localToRoot(Offset.Zero)?.y,
            lastVisible, layout?.size?.height ?: 0, anchor, layout?.layoutInput?.text?.text?.length ?: 0,
            layout?.layoutInput?.text?.text?.takeLast(64), lastY)
    }

    private fun frame() {
        compose.runOnUiThread { Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private fun flatten(node: SemanticsNode): Sequence<SemanticsNode> =
        sequenceOf(node) + node.children.asSequence().flatMap(::flatten)

    private data class Sample(
        val scroll: Float, val detached: Boolean, val historyY: Float?,
        val lastLineVisible: Boolean, val textHeight: Int, val anchor: Int,
        val sourceChars: Int, val suffix: String?, val lastBaselineY: Float?,
    )
}
