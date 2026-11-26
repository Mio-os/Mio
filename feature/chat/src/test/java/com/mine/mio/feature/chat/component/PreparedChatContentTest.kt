package com.mine.mio.feature.chat.component

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScript
import com.mine.mio.feature.chat.message.DisplaySkinSnapshotStore
import com.mine.mio.feature.chat.message.displaySkinHandle
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownDisplayInputs
import com.mine.mio.feature.chat.message.parts.richtext.PreparedMarkdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PreparedChatContentTest {
    @get:Rule val temp = TemporaryFolder()
    private val user = ChatMessage("user", ChatRole.User, listOf(ChatMessagePart.Text("Continue")))
    private val page = PreparedChatContent(listOf(user), emptyMap(), emptyMap(), hasOlder = false, newerCount = 0)
    private val live = ChatMessage("reply", ChatRole.Assistant, listOf(ChatMessagePart.Text("**long**\n\n".repeat(225))))
    private val finished = live.copy(parts = listOf(ChatMessagePart.Text(live.parts.text() + "Tail")), createdAt = 1L)

    @Test
    fun visibleStreamingReplyStaysWholeUntilItsPreparedReplacementArrives() {
        val streamingContent = CachedContent(listOf(user, live), emptyMap(), live.id)
        val streaming = page.withPresentedTail(streamingContent, live.id, generating = true, shownReplies = emptyMap())
        assertSame(live, streaming.messages.last())

        val shown = mapOf(live.id to live)
        val afterStop = page.withPresentedTail(streamingContent, live.id, generating = false, shownReplies = shown)
        assertEquals(setOf(live.id), afterStop.finishingReplies)
        assertSame(live, afterStop.messages.last())

        val completedContent = CachedContent(listOf(user, finished), emptyMap())
        val pending = page.withPresentedTail(completedContent, null, generating = false, shownReplies = shown)
        assertEquals(streaming.messages.map(ChatMessage::id), pending.messages.map(ChatMessage::id))
        assertEquals(setOf(live.id), pending.finishingReplies)
        assertSame(live, pending.messages.last())
        assertTrue(pending.messages.last().parts.text().length > 1_024)

        val artifact = MarkdownArtifact(emptyList(), listOf(DocumentBlock.Paragraph("p0", listOf(InlineNode.Text("Tail")))))
        val body = PreparedMarkdown(finished, finished.parts, mapOf(0 to artifact), 0, MarkdownDisplayInputs(false, null, null))
        val committed = page.copy(messages = completedContent.messages, bodies = mapOf(live.id to body))
            .withPresentedTail(completedContent, null, generating = false, shownReplies = shown)
        assertEquals(pending.messages.map(ChatMessage::id), committed.messages.map(ChatMessage::id))
        assertSame(finished, committed.messages.last())
        assertSame(artifact, committed.bodies.getValue(live.id).artifacts.getValue(0))
        assertTrue(committed.finishingReplies.isEmpty())
    }

    @Test
    fun unseenHistoryStillWaitsAndRemovedRepliesAreNotReinserted() {
        val unseen = CachedContent(listOf(user, finished), emptyMap())
        assertSame(page, page.withPresentedTail(unseen, null, generating = false, shownReplies = emptyMap()))
        val removed = CachedContent(listOf(user), emptyMap())
        assertSame(page, page.withPresentedTail(removed, null, generating = false, shownReplies = mapOf(live.id to live)))
    }

    @Test
    fun displaySkinHandleAndRenderKeyMatchAcrossFreshInstances() {
        val store = DisplaySkinSnapshotStore(temp.newFolder())
        val emptyA = displaySkinHandle(emptyList(), "s1", store)
        val emptyB = displaySkinHandle(emptyList(), "s1", store)
        assertEquals(emptyA, emptyB)
        assertTrue(
            MarkdownDisplayInputs(false, emptyA, null, "m1")
                .sameRenderKey(MarkdownDisplayInputs(false, emptyB, null, "m2")),
        )
        assertFalse(
            MarkdownDisplayInputs(false, emptyA, null, "m1")
                .sameRenderKey(MarkdownDisplayInputs(true, emptyB, null, "m1")),
        )
        val script = RegexScript("r1", "r1", findRegex = "/a/g", replaceString = "b", placement = listOf(RegexPlacement.AI_OUTPUT))
        val skinA = displaySkinHandle(listOf(script), "s1", store)
        val skinB = displaySkinHandle(listOf(script), "s1", store)
        assertEquals(skinA, skinB)
        assertTrue(
            MarkdownDisplayInputs(false, skinA, null, "same")
                .sameRenderKey(MarkdownDisplayInputs(false, skinB, null, "same")),
        )
        assertFalse(
            MarkdownDisplayInputs(false, skinA, null, "m1")
                .sameRenderKey(MarkdownDisplayInputs(false, skinB, null, "m2")),
        )
    }

    private fun List<ChatMessagePart>.text(): String = filterIsInstance<ChatMessagePart.Text>().single().content
}
