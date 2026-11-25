package com.mine.mio.feature.chat.message.presentation

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScript
import com.mine.mio.feature.chat.message.DisplayRegexPartCache
import com.mine.mio.feature.chat.message.DisplaySkinSnapshotStore
import com.mine.mio.feature.chat.message.displaySkinHandle
import com.mine.mio.feature.chat.message.document.PartKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TimelineSkinIdentityTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val files = TemporaryFolder()
    @Before fun reset() = DisplayRegexPartCache.clearForTest()

    @Test fun sameSkinHandleCannotRetainAnotherConsumersCommittedMessage() {
        val handle = displaySkinHandle(listOf(script()), null, DisplaySkinSnapshotStore(files.newFolder()))
        val a = ConsumerKey("consumer-A", 1)
        val b = ConsumerKey("consumer-B", 1)
        var consumer by mutableStateOf(a)
        var messages by mutableStateOf(listOf(message("A", "raw-A")))
        val seen = CopyOnWriteArrayList<Pair<ConsumerKey, TimelineSkinSnapshot>>()
        compose.setContent {
            val face = rememberTimelineSkin(messages, 0, handle, null, emptyList(), consumer)
            SideEffect { seen += consumer to face }
            BasicText(text(face.messages))
        }
        awaitSkin { seen.any { it.first == a && text(it.second.messages) == "painted-A" } }
        compose.runOnIdle { consumer = b; messages = listOf(message("B", "raw-B")) }
        awaitSkin { seen.any { it.first == b && text(it.second.messages) == "painted-B" } }
        val newConsumer = seen.filter { it.first == b }.map { it.second }
        assertTrue("The new surface has an immediate empty shell while its own skin prepares", newConsumer.first().messages.isEmpty())
        assertTrue(newConsumer.all { face -> face.messages.none { it.id == "A" } && face.rawMessages.none { it.id == "A" } })
    }

    @Test fun singleTailHomeBaselineUsesItsCurrentFullConversationDepth() {
        val handle = displaySkinHandle(listOf(script().copy(maxDepth = 0)), null, DisplaySkinSnapshotStore(files.newFolder()))
        val tail = message("tail", "raw-tail")
        val baseline = tail.copy(parts = listOf(ChatMessagePart.Text("raw-ta")))
        val latest = AtomicReference<TimelineSkinSnapshot>()
        compose.setContent {
            val face = rememberTimelineSkin(listOf(message("history", "raw-history"), tail), 0, handle, null,
                listOf(baseline), ConsumerKey("home", 1))
            SideEffect { latest.set(face) }
        }
        awaitSkin { latest.get()?.baseline?.isNotEmpty() == true }
        val face = latest.get()
        assertEquals("painted-tail", text(face.messages.takeLast(1)))
        assertEquals("A singleton baseline is still the actual tail at depth zero", "painted-ta", text(face.baseline))
        assertEquals("raw-history", text(face.messages.take(1)))
        assertEquals(listOf(baseline), face.rawBaseline)
    }

    @Test fun blankedDisplayBodyCannotRenumberLaterRawLogicalParts() {
        val raw = message("message", "first").copy(parts = listOf(ChatMessagePart.Text("first"), ChatMessagePart.Text("second")))
        val shown = raw.copy(parts = listOf(ChatMessagePart.Text(""), ChatMessagePart.Text("second")))
        val rows = ChatPresentationProjector().projectRows(listOf(shown), emptyMap(), "session", partKeys = timelinePartKeys(listOf(raw)))
        val second = rows.single { (it.payload as? RowPayload.PlainTextPayload)?.text == "second" }
        assertEquals(PartKey.Body(1), second.key.partKey)
        assertFalse(rows.any { it.key.partKey is PartKey.TransientBlank })
    }

    @Test fun validatedInitialSkinIsTheVeryFirstNewConsumerFace() {
        val handle = displaySkinHandle(listOf(script()), null, DisplaySkinSnapshotStore(files.newFolder()))
        val raw = listOf(message("home", "raw-body"))
        val painted = listOf(message("home", "painted-body"))
        val initial = TimelineSkinSnapshot(painted, emptyList(), raw)
        val seen = CopyOnWriteArrayList<TimelineSkinSnapshot>()
        compose.setContent {
            val face = rememberTimelineSkin(raw, 0, handle, null, emptyList(), ConsumerKey("returned-home", 1), initial)
            SideEffect { seen += face }
            BasicText(text(face.messages))
        }
        compose.runOnIdle {
            assertTrue(seen.isNotEmpty())
            assertEquals("painted-body", text(seen.first().messages))
            assertEquals(raw, seen.first().rawMessages)
        }
    }

    private fun message(id: String, text: String) = ChatMessage(id, ChatRole.Assistant, listOf(ChatMessagePart.Text(text)))
    private fun awaitSkin(condition: () -> Boolean) = compose.waitUntil(10_000) {
        // Explicitly deliver snapshot notifications and a layout frame for the
        // fixture's state change and the worker's asynchronously committed face.
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        condition()
    }
    private fun text(messages: List<ChatMessage>): String = messages.flatMap { it.parts }.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }
    private fun script() = RegexScript("identity-test", "identity-test", findRegex = "raw", replaceString = "painted",
        placement = listOf(RegexPlacement.AI_OUTPUT), markdownOnly = true)
}
