package com.mine.minechat.feature.chat.component

import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.feature.chat.message.parts.richtext.MarkdownArtifact
import com.mine.minechat.feature.chat.message.parts.richtext.MarkdownDisplayInputs
import com.mine.minechat.feature.chat.message.parts.richtext.PreparedMarkdown
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PreparedChatContentTest {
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

        val artifact = MarkdownArtifact(emptyList(), Jsoup.parseBodyFragment("<p>Tail</p>"))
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

    private fun List<ChatMessagePart>.text(): String = filterIsInstance<ChatMessagePart.Text>().single().content
}
