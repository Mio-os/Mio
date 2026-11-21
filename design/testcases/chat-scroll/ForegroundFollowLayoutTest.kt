package com.mine.minechat.feature.chat.component

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.repository.di.repositoryModule
import com.mine.minechat.feature.chat.ChatUiState
import com.mine.minechat.feature.chat.LiveGeneration
import com.mine.minechat.feature.chat.LruMap
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.message.MessageDisplayConfig
import com.mine.minechat.feature.chat.message.SavedScroll
import com.mine.minechat.feature.chat.message.SavedScrollStore
import com.mine.minechat.feature.chat.message.bottomAnchorPadding
import com.mine.minechat.feature.chat.message.parts.richtext.FinalMarkdownCache
import com.mine.minechat.feature.chat.message.parts.richtext.FinalMarkdownDiskStore
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentHost
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentPreheat
import com.mine.minechat.feature.chat.withLive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class ForegroundFollowLayoutTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val files = TemporaryFolder()

    private var state by mutableStateOf(ChatUiState())
    private val home = HomeChatWindow()
    private val padding = PaddingValues(bottom = 80.dp)
    private lateinit var root: RootForTest
    private lateinit var fabLabel: String
    private var gap = 0

    @Before fun setup() {
        val context: Context = ApplicationProvider.getApplicationContext()
        fabLabel = context.getString(R.string.chat_scroll_to_bottom)
        val markdown = FinalMarkdownCache(FinalMarkdownDiskStore(files.newFolder()))
        startKoin {
            androidContext(context)
            modules(repositoryModule, module {
                single { markdown }
                single { RichContentPreheat(get<SettingsRepository>(), RichContentHost(context)) }
            })
        }
        compose.mainClock.autoAdvance = false
    }

    @After fun teardown() { compose.mainClock.autoAdvance = true; stopKoin() }

    @Test fun fullSendWithPlaceholder() = send()
    @Test fun fullSendWithMarkdown() = send(markdown = true)
    @Test fun sendFromHistory() = send(reading = true)
    @Test fun placeholderArrivesBeforeUserRow() = send(split = true)

    @Test fun smallDeltasAcrossViewport() {
        val history = listOf(message("prior", "Initial Question", ChatRole.User))
        val reply = LiveGeneration("reply", "session")
        mount(history.withLive(reply), active = reply)
        var body = "Reply Start"
        val snapshots = (1..45).map { i ->
            body += "\nLine $i"
            val current = reply.copy(parts = listOf(ChatMessagePart.Text(body)))
            publish(history.withLive(current), current)
            sample("Reply Start", "Line $i")
        }
        val last = snapshots.last()
        println("FOLLOW gradual first=${snapshots.first()} last=$last firstDetached=${snapshots.indexOfFirst { it.detached }}")
        assertTrue(last.lastLineVisible)
        assertTrue(snapshots.none { it.detached })
        assertTrue(last.scroll > snapshots.first().scroll)
    }

    @Test fun bigBatchAcrossViewport() = largeBatch(1)

    @Test fun bigBatchFromFullViewport() = largeBatch(28)

    private fun largeBatch(count: Int) {
        val history = (1..count).map { message("prior$it", "Initial Question $it", ChatRole.User) }
        val reply = LiveGeneration("reply", "session")
        mount(history.withLive(reply), active = reply, savedAtBottom = count > 1)
        val marker = "Initial Question $count"
        val before = sample(marker)
        val body = "Reply Start\n" + (1..70).joinToString("\n") { "Line $it" }
        val current = reply.copy(parts = listOf(ChatMessagePart.Text(body)))
        publish(history.withLive(current), current, frames = 320)
        val after = sample("Reply Start", "Line 70")
        println("FOLLOW batch history=$count before=$before after=$after")
        assertFalse(before.detached)
        assertFalse(after.detached)
        assertTrue(after.lastLineVisible)
        assertTrue(after.scroll > before.scroll)
    }

    private fun send(markdown: Boolean = false, reading: Boolean = false, split: Boolean = false) {
        val history = (1..28).map { n -> message("h$n", "Existing number $n.", ChatRole.User) }
        val oldMarker = if (reading) "Existing number 6." else "Existing number 28."
        val sent = "New question marker."
        val reply = LiveGeneration("reply", "session")
        mount(history, markdown = markdown, savedAtBottom = !reading, saved = if (reading) SavedScroll("h5", 0) else null)
        val before = sample(oldMarker)
        assertEquals(reading, before.detached)
        assertTrue(before.inReadableArea)

        if (split) publish(history.withLive(reply), reply)
        val text = sent + "\n" + (1..8).joinToString("\n") { "Question line $it" }
        val projection = (history + message("sent", text, ChatRole.User)).withLive(reply)
        publish(projection, reply, frames = 50, sentId = "sent")
        val after = sample(sent)
        println("FOLLOW send markdown=$markdown reading=$reading split=$split before=$before after=$after")
        assertTrue(after.inReadableArea)
        assertFalse(after.detached)
    }

    private fun mount(
        messages: List<ChatMessage>, active: LiveGeneration? = null, markdown: Boolean = false,
        savedAtBottom: Boolean = false, saved: SavedScroll? = null,
    ) {
        val scroll = object : SavedScrollStore {
            override fun get(sessionId: String) = saved
            override fun set(sessionId: String, value: SavedScroll) = Unit
            override fun remove(sessionId: String) = Unit
        }
        state = ChatUiState(
            messages = messages, liveReplyId = active?.replyId, generating = active != null,
            sessionId = "session", coldSessionRestore = savedAtBottom,
        )
        compose.setContent {
            MineChatTheme {
                val view = LocalView.current as RootForTest
                val bottom = with(LocalDensity.current) { bottomAnchorPadding(padding).roundToPx() }
                SideEffect { root = view; gap = bottom }
                Box(Modifier.fillMaxSize()) {
                    ChatSessionSwitcher(
                        state, remember { LruMap(4) },
                        MessageDisplayConfig(markdownEnabled = markdown, avatarSurge = false),
                        skin = null, skinReady = true, macroEvaluator = null, savedScroll = scroll,
                        onRegenerate = {}, onSwipeVersion = { _, _ -> }, onDeleteMessage = {},
                        onEditMessage = { _, _ -> }, onLoadPage = {}, onWarmPages = {},
                        onJumpToLatest = {}, innerPadding = padding, homeWindow = home,
                    )
                }
            }
        }
        val texts = messages.flatMap { it.parts.filterIsInstance<ChatMessagePart.Text>() }
        val marker = when {
            saved != null -> messages.first { it.id == saved.anchorId }.parts.filterIsInstance<ChatMessagePart.Text>().first()
            savedAtBottom -> texts.last()
            else -> texts.first()
        }.content
        compose.waitUntil(15_000) {
            step()
            sample(marker).inReadableArea
        }
        repeat(24) { step() }
    }

    private fun publish(messages: List<ChatMessage>, live: LiveGeneration?, frames: Int = 18, sentId: String? = null) {
        compose.runOnIdle {
            state = state.copy(messages = messages, liveReplyId = live?.replyId, sentMessageId = sentId,
                generating = live != null, awaitingFirstToken = live != null && live.parts.isEmpty())
        }
        repeat(frames) { step() }
    }

    private fun step() {
        compose.runOnUiThread { Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private data class Sample(
        val scroll: Float, val detached: Boolean, val top: Float?, val bottom: Float?,
        val anchor: Int, val inReadableArea: Boolean, val lastLineVisible: Boolean,
    )

    private fun sample(marker: String, lastLine: String = ""): Sample = compose.runOnUiThread {
        val tree = root.semanticsOwner.unmergedRootSemanticsNode
        val anchor = tree.size.height - gap
        val nodes = flatten(tree)
            .filter { it.layoutInfo.isPlaced }.toList()
        val scroll = nodes.firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.value?.invoke() } ?: -1f
        val fab = nodes.any { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(fabLabel) == true }
        val node = nodes.firstOrNull { entry ->
            entry.config.getOrNull(SemanticsProperties.Text)?.any { it.text.startsWith(marker) } == true
        }
        val top = node?.layoutInfo?.coordinates?.localToRoot(Offset.Zero)?.y
        val bottom = node?.boundsInRoot?.bottom
        val inArea = node != null && minOf(anchor.toFloat(), node.boundsInRoot.bottom) > maxOf(0f, node.boundsInRoot.top)
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        node?.config?.getOrNull(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        val layout = layouts.firstOrNull()
        val lastY = if (layout == null || top == null) null else top + layout.getLineBaseline(layout.lineCount - 1)
        val lastVisible = lastLine.isNotEmpty() && lastY != null && lastY in 0f..anchor.toFloat() &&
            layout!!.layoutInput.text.text.endsWith(lastLine)
        Sample(scroll, fab, top, bottom, anchor, inArea, lastVisible)
    }

    private fun flatten(node: androidx.compose.ui.semantics.SemanticsNode): Sequence<androidx.compose.ui.semantics.SemanticsNode> =
        sequenceOf(node) + node.children.asSequence().flatMap(::flatten)

    private fun message(id: String, text: String, role: ChatRole) =
        ChatMessage(id, role, listOf(ChatMessagePart.Text(text)))
}
