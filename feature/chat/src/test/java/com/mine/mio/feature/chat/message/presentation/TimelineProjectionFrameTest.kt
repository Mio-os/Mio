package com.mine.mio.feature.chat.message.presentation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.document.CompletionMode
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.documentSelectionText
import com.mine.mio.feature.chat.message.parts.richtext.LocalChatProjector
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Real projection/frame/compiler commits and first text placement. The main Lazy list and
 * its following/read-position integration remain covered by the separate production-page tests. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TimelineProjectionFrameTest {
    @get:Rule val compose = createComposeRule()

    @Test fun frameDrivenAppendPublishesUniqueCommittedRowsAndCanonicalTerminalThroughActualText() {
        val projector = ChatPresentationProjector()
        val consumer = ConsumerKey("projection-frames", 1)
        val id = DocumentId("session", "reply", PartKey.Body(0))
        val seed = "Live baseline. "
        val first = seed + (1..450).joinToString(" ") { "first$it" } + " FIRST_BURST_END"
        val full = first + (1..350).joinToString(" ", prefix = " ") { "second$it" } + " FINAL_COMMITTED_MARKER"
        val history = (0..3).map { message("history-$it", "History $it") }
        var messages by mutableStateOf(history + message("reply", seed))
        var generating by mutableStateOf(true)
        var latest: PagePresentation? = null
        var actualSource: String? = null
        var actualHeight = 0
        val committed = mutableListOf<Commit>()
        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).also { it.currentState = Lifecycle.State.RESUMED }
        }
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle, LocalChatProjector provides projector) {
                val page = rememberTimelineProjection(messages, generating, "session", 0,
                    MessageDisplayConfig(latexEnabled = false, htmlEnabled = false), null, null, consumer)
                val timeline = page.timeline
                SideEffect {
                    latest = page
                    if (timeline.messages.isNotEmpty()) {
                        val ids = timeline.messages.map { it.id }
                        val keys = timeline.rows.map { it.key }
                        assertEquals("every actual commit has one message per logical identity", ids.size, ids.toSet().size)
                        assertEquals("every actual commit has unique Lazy row identities", keys.size, keys.toSet().size)
                        assertEquals(history.map { it.id } + "reply", ids)
                        committed += Commit(timeline.revision, timeline.documents[id]?.s1Source,
                            timeline.documents[id]?.stamp?.completionMode)
                    }
                }
                Box(Modifier.width(240.dp)) {
                    timeline.documents[id]?.let { document ->
                        val text = documentSelectionText(document)
                        BasicText(text, Modifier.onPlaced {
                            if (it.size.height > 0) page.textStates[id]?.markPlaced()
                        }, onTextLayout = { result ->
                            assertEquals(text, result.layoutInput.text.text)
                            actualSource = document.s1Source
                            actualHeight = result.size.height
                        })
                    }
                }
            }
        }
        compose.mainClock.autoAdvance = false
        try {
            await { actualSource == seed && actualHeight > 0 }
            compose.runOnUiThread { messages = history + message("reply", first) }
            await {
                latest?.timeline?.documents?.get(id)?.let { it.s1Source.length > seed.length && it.s1Source.length < first.length } == true
            }
            repeat(4) { frame() }
            compose.runOnUiThread { messages = history + message("reply", full) }
            await {
                latest?.timeline?.documents?.get(id)?.let { it.s1Source.length > seed.length && it.s1Source.length < full.length } == true
            }
            compose.runOnIdle {
                val prefix = requireNotNull(latest?.timeline?.documents?.get(id))
                assertEquals(CompletionMode.STREAMING_REPAIR, prefix.stamp.completionMode)
                assertTrue("completion occurs with a real compiled prefix still behind", prefix.s1Source.length < full.length)
                generating = false
            }
            await {
                latest?.timeline?.documents?.get(id)?.let {
                    it.s1Source == full && it.stamp.completionMode == CompletionMode.TERMINAL
                } == true && actualSource == full
            }
            repeat(6) { frame() }
            compose.runOnIdle {
                assertEquals(full, actualSource)
                assertTrue(actualHeight > 0)
                assertEquals(full, latest?.timeline?.documents?.get(id)?.s1Source)
                assertEquals(CompletionMode.TERMINAL, latest?.timeline?.documents?.get(id)?.stamp?.completionMode)
                assertTrue(committed.any { it.source?.length?.let { length -> length in (seed.length + 1) until full.length } == true })
                assertEquals(full, committed.last().source)
                assertEquals(CompletionMode.TERMINAL, committed.last().mode)
                assertTrue("real frame releases must publish multiple actual semantic revisions", committed.map { it.revision }.toSet().size > 3)
            }
        } finally { compose.mainClock.autoAdvance = true }
    }

    @Test fun coldActiveSourceIsAFullBaselineButANewLongReplyInTheSameConsumerIsPaced() {
        val projector = ChatPresentationProjector()
        val consumer = ConsumerKey("cold-then-new-reply", 1)
        val coldId = DocumentId("session", "cold-active", PartKey.Body(0))
        val newId = DocumentId("session", "new-reply", PartKey.Body(0))
        val cold = "Existing active body. " + "cold content ".repeat(500) + "COLD_BASELINE_END"
        val fresh = "New assistant begins. " + "new content ".repeat(650) + "NEW_REPLY_TERMINAL_END"
        val initial = listOf(message("history", "History"), message(coldId.messageId, cold))
        var messages by mutableStateOf(initial)
        var generating by mutableStateOf(true)
        var latest: PagePresentation? = null
        val actualSources = mutableMapOf<DocumentId, String>()
        val coldCommits = mutableListOf<String>()
        val newCommits = mutableListOf<Commit>()
        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).also { it.currentState = Lifecycle.State.RESUMED }
        }
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycle, LocalChatProjector provides projector) {
                val page = rememberTimelineProjection(messages, generating, "session", 0,
                    MessageDisplayConfig(latexEnabled = false, htmlEnabled = false), null, null, consumer)
                val timeline = page.timeline
                SideEffect {
                    latest = page
                    if (messages.last().id == newId.messageId && generating) {
                        assertEquals("runtime live identity must not follow a retained historical face", newId.messageId, page.liveMessageId)
                    }
                    if (timeline.messages.isNotEmpty()) {
                        val ids = timeline.messages.map { it.id }
                        val keys = timeline.rows.map { it.key }
                        assertEquals(ids.size, ids.toSet().size)
                        assertEquals(keys.size, keys.toSet().size)
                        assertTrue(ids == initial.map { it.id } || ids == initial.map { it.id } + newId.messageId)
                        timeline.documents[coldId]?.let { coldCommits += it.s1Source }
                        timeline.documents[newId]?.let { newCommits += Commit(timeline.revision, it.s1Source, it.stamp.completionMode) }
                    }
                }
                Box(Modifier.width(240.dp)) {
                    // One real text node supplies first-placement acknowledgement to the
                    // currently displayed source. No synthetic cursor acknowledgement occurs.
                    (timeline.documents[newId] ?: timeline.documents[coldId])?.let { document ->
                        val text = documentSelectionText(document)
                        BasicText(text, Modifier.onPlaced {
                            if (it.size.height > 0) page.textStates[document.id]?.markPlaced()
                        }, onTextLayout = { result ->
                            assertTrue(result.size.height > 0)
                            assertEquals(text, result.layoutInput.text.text)
                            actualSources[document.id] = document.s1Source
                        })
                    }
                }
            }
        }
        compose.mainClock.autoAdvance = false
        try {
            await { actualSources[coldId] == cold }
            compose.runOnIdle {
                assertEquals("an already-existing active source must not replay on cold entry", cold, coldCommits.first())
                assertEquals(cold, latest?.timeline?.documents?.get(coldId)?.s1Source)
                // No empty placeholder was ever published for this new assistant.
                messages = initial + message(newId.messageId, fresh)
            }
            await { actualSources[newId] != null }
            compose.runOnIdle {
                val first = newCommits.first()
                val firstSource = requireNotNull(first.source)
                assertTrue("the first real new-reply document must be a nonempty prefix", firstSource.isNotEmpty())
                assertTrue("a new long first packet must not be treated as a historical snapshot", firstSource.length < fresh.length)
                assertEquals(CompletionMode.STREAMING_REPAIR, first.mode)
                assertTrue(fresh.startsWith(requireNotNull(actualSources[newId])))
                assertTrue(requireNotNull(actualSources[newId]).length < fresh.length)
                generating = false
            }
            await {
                latest?.timeline?.documents?.get(newId)?.let {
                    it.s1Source == fresh && it.stamp.completionMode == CompletionMode.TERMINAL
                } == true && actualSources[newId] == fresh
            }
            repeat(4) { frame() }
            compose.runOnIdle {
                assertEquals(cold, actualSources[coldId])
                assertTrue(coldCommits.all { it == cold })
                assertEquals(fresh, newCommits.last().source)
                assertEquals(CompletionMode.TERMINAL, newCommits.last().mode)
                assertEquals(initial.map { it.id } + newId.messageId, latest?.timeline?.messages?.map { it.id })
            }
        } finally { compose.mainClock.autoAdvance = true }
    }

    private data class Commit(val revision: Long, val source: String?, val mode: CompletionMode?)
    private fun message(id: String, text: String) = ChatMessage(id, ChatRole.Assistant, listOf(ChatMessagePart.Text(text)))
    private fun await(condition: () -> Boolean) { compose.waitUntil(15_000) { frame(); condition() } }
    private fun frame() {
        compose.runOnUiThread { Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }
}
