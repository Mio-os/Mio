package com.mine.mio.feature.chat.message.presentation

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScript
import com.mine.mio.feature.chat.message.DisplayRegexPartCache
import com.mine.mio.feature.chat.message.DisplaySkinSnapshotStore
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.displaySkinHandle
import com.mine.mio.feature.chat.message.parts.richtext.LocalChatProjector
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TimelineColdSkinTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val files = TemporaryFolder()
    @Before fun resetSkinCache() { DisplayRegexPartCache.clearForTest() }

    @Test fun pendingColdSkinCannotPublishAnEmptyCompletedTimelineBeforeItsRealSource() {
        val queue = QueuedCompiler()
        val projector = ChatPresentationProjector(queue)
        val handle = skin()
        val raw = ChatMessage("reply", ChatRole.Assistant, listOf(ChatMessagePart.Text("raw body")))
        val seen = mutableListOf<TimelinePresentation>()
        compose.mainClock.autoAdvance = false
        try {
            compose.setContent {
                CompositionLocalProvider(LocalChatProjector provides projector) {
                    MioTheme {
                        val face = rememberTimelineProjection(listOf(raw), false, "skin-cold", 0,
                            MessageDisplayConfig(latexEnabled = false), handle, null, ConsumerKey("skin-cold", 1))
                        SideEffect { seen += face.timeline }
                        Box { }
                    }
                }
            }
            await { queue.pending > 0 }
            assertTrue(seen.isNotEmpty())
            assertTrue("Skin pending is not a completed empty conversation", seen.none { it.initialReady })
            assertTrue("No header-only or blank body row may escape either preparation stage", seen.all { it.rows.isEmpty() })
            assertTrue(queue.runNext())
            await { seen.lastOrNull()?.initialReady == true }
            val first = seen.first { it.initialReady }
            assertEquals("painted body", (first.messages.single().parts.single() as ChatMessagePart.Text).content)
            assertTrue(first.pendingDocuments.isEmpty())
            assertTrue(first.documents.values.any { it.s1Source == "painted body" })
        } finally { compose.mainClock.autoAdvance = true }
    }

    @Test fun aRealEmptySkinnedConversationFinishesWithoutSemanticCompilationOrAnEndlessLoader() {
        val queue = QueuedCompiler()
        val projector = ChatPresentationProjector(queue)
        val handle = skin()
        var face: TimelinePresentation? = null
        compose.mainClock.autoAdvance = false
        try {
            compose.setContent {
                CompositionLocalProvider(LocalChatProjector provides projector) {
                    MioTheme {
                        val shown = rememberTimelineProjection(emptyList(), false, "skin-empty", 0,
                            MessageDisplayConfig(latexEnabled = false), handle, null, ConsumerKey("skin-empty", 1))
                        SideEffect { face = shown.timeline }
                        Box { }
                    }
                }
            }
            await { face?.initialReady == true }
            assertTrue(checkNotNull(face).messages.isEmpty())
            assertTrue(checkNotNull(face).rows.isEmpty())
            assertEquals(0, queue.pending)
        } finally { compose.mainClock.autoAdvance = true }
    }

    private fun skin() = displaySkinHandle(listOf(RegexScript("cold-skin", "cold-skin", findRegex = "/raw/g",
        replaceString = "painted", placement = listOf(RegexPlacement.AI_OUTPUT), markdownOnly = true)),
        null, DisplaySkinSnapshotStore(files.root))

    private fun await(condition: () -> Boolean) = compose.waitUntil(10_000) { frame(); condition() }
    private fun frame() {
        compose.runOnUiThread { Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }
    private class QueuedCompiler : CoroutineDispatcher() {
        private val queue = ConcurrentLinkedQueue<Runnable>()
        val pending: Int get() = queue.size
        override fun dispatch(context: CoroutineContext, block: Runnable) { queue += block }
        fun runNext(): Boolean = queue.poll()?.let { it.run(); true } ?: false
    }
}
