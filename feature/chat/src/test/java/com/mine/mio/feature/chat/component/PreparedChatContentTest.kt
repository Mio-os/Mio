package com.mine.mio.feature.chat.component

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScript
import com.mine.mio.feature.chat.message.DisplaySkinSnapshotStore
import com.mine.mio.feature.chat.message.displaySkinHandle
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.CompletionMode
import com.mine.mio.feature.chat.message.parts.richtext.FinalMarkdownCache
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownDisplayInputs
import com.mine.mio.feature.chat.message.presentation.ChatPresentationProjector
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PreparedChatContentTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val temp = TemporaryFolder()
    private val cache = FinalMarkdownCache()
    private val inputs = MarkdownDisplayInputs(false, null, null)
    private val user = message("user", "Continue", ChatRole.User)

    @Test fun liveAndTerminalSourcesPublishImmediatelyWhileOnlySemanticProductsPrepare() {
        ChatPresentationProjector.Shared.clearForTest()
        val live = message("reply", "**long**\n\n".repeat(225))
        val completed = live.copy(parts = listOf(ChatMessagePart.Text(text(live) + " Tail")))
        var source by mutableStateOf(CachedContent(listOf(user, live), emptyMap(), live.id))
        val deliveries = mutableListOf<PreparedChatContent>()
        compose.setContent {
            val page = rememberPreparedChatContent(cache, null, "one", source, inputs, null,
                source.liveReplyId != null, true, false, true, false, 0)
            SideEffect { if (page != null) deliveries += page }
        }
        compose.runOnIdle {
            assertSame(live, deliveries.last().messages.last())
            assertFalse(deliveries.last().bodies.containsKey(live.id))
            source = CachedContent(listOf(user, completed), emptyMap())
        }
        await { deliveries.any { it.messages.lastOrNull() === completed } }
        val immediate = deliveries.first { it.messages.lastOrNull() === completed }
        assertSame(completed, immediate.messages.last())
        assertFalse("raw terminal source must publish before its cold semantic preparation", immediate.bodies.containsKey(live.id))
        await {
            deliveries.lastOrNull()?.bodies?.get(live.id)?.documents?.get(PartKey.Body(0))?.s1Source == text(completed)
        }
        compose.runOnIdle {
            assertSame(completed, deliveries.last().messages.last())
            val document = deliveries.last().bodies.getValue(live.id).documents.getValue(PartKey.Body(0))
            assertEquals(CompletionMode.TERMINAL, document.stamp.completionMode)
            source = CachedContent(listOf(user), emptyMap())
        }
        await { deliveries.lastOrNull()?.messages == listOf(user) }
        assertFalse(deliveries.last().bodies.containsKey(live.id))
    }

    @Test fun switchingSessionsNeverPublishesThePriorSourcesOrPreparedIdentity() {
        ChatPresentationProjector.Shared.clearForTest()
        val first = message("first", "**same** body")
        val second = message("second", "**same** body")
        var session by mutableStateOf("one")
        var source by mutableStateOf(CachedContent(listOf(first), emptyMap()))
        val deliveries = mutableListOf<Pair<String, PreparedChatContent>>()
        compose.setContent {
            val page = rememberPreparedChatContent(cache, null, session, source, inputs, null,
                false, true, false, true, false, 0)
            SideEffect { if (page != null) deliveries += session to page }
        }
        await { deliveries.lastOrNull()?.second?.bodies?.containsKey(first.id) == true }
        compose.runOnIdle { session = "two"; source = CachedContent(listOf(second), emptyMap()) }
        await { deliveries.lastOrNull()?.first == "two" }
        val secondPages = deliveries.filter { it.first == "two" }.map { it.second }
        assertTrue(secondPages.all { it.messages == listOf(second) && first.id !in it.bodies })
        await {
            deliveries.lastOrNull()?.second?.bodies?.get(second.id)?.documents?.values?.singleOrNull()?.id?.sessionId == "two"
        }
    }

    @Test fun displaySkinHandleAndRenderKeyMatchAcrossFreshInstances() {
        val store = DisplaySkinSnapshotStore(temp.newFolder())
        val emptyA = displaySkinHandle(emptyList(), "s1", store)
        val emptyB = displaySkinHandle(emptyList(), "s1", store)
        assertEquals(emptyA, emptyB)
        assertTrue(MarkdownDisplayInputs(false, emptyA, null, "m1")
            .sameRenderKey(MarkdownDisplayInputs(false, emptyB, null, "m2")))
        assertFalse(inputs.sameRenderKey(inputs.copy(latex = true)))
        assertFalse(inputs.sameRenderKey(inputs.copy(html = true)))
        val script = RegexScript("r1", "r1", findRegex = "/a/g", replaceString = "b",
            placement = listOf(RegexPlacement.AI_OUTPUT))
        val skinA = displaySkinHandle(listOf(script), "s1", store)
        val skinB = displaySkinHandle(listOf(script), "s1", store)
        assertEquals(skinA, skinB)
        assertTrue(MarkdownDisplayInputs(false, skinA, null, "same")
            .sameRenderKey(MarkdownDisplayInputs(false, skinB, null, "same")))
        assertFalse(MarkdownDisplayInputs(false, skinA, null, "m1")
            .sameRenderKey(MarkdownDisplayInputs(false, skinB, null, "m2")))
    }

    private fun message(id: String, text: String, role: ChatRole = ChatRole.Assistant) =
        ChatMessage(id, role, listOf(ChatMessagePart.Text(text)))
    private fun text(message: ChatMessage) = (message.parts.single() as ChatMessagePart.Text).content

    // This component has no drawing node to schedule another display frame after a pure
    // cached-source change. Drive the same snapshot/frame boundary as the real page fixture.
    private fun await(predicate: () -> Boolean) {
        compose.waitUntil(15_000) {
            Snapshot.sendApplyNotifications()
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            predicate()
        }
    }
}
