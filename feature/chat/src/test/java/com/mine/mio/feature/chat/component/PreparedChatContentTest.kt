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
    fun visibleStreamingReplyPassesThroughLatestContentWithoutFreezing() {
        val streamingContent = CachedContent(listOf(user, live), emptyMap(), live.id)
        val streaming = page.withPresentedTail(streamingContent, live.id, livePresentedIds = emptySet())
        assertSame(live, streaming.messages.last())

        // 即便 generating 已结束但 liveReplyId 仍在，刷出的最新内容直接直通，绝不冻结旧快照
        val flushed = live.copy(parts = listOf(ChatMessagePart.Text(live.parts.text() + "Flush")))
        val flushedContent = CachedContent(listOf(user, flushed), emptyMap(), live.id)
        val afterFlush = page.withPresentedTail(flushedContent, live.id, livePresentedIds = setOf(live.id))
        assertSame(flushed, afterFlush.messages.last())

        // 原位升格为终态后（liveReplyId=null），已在前台展示过的回复立即直通最新终态内容，不等 FinalMarkdownCache
        val completedContent = CachedContent(listOf(user, finished), emptyMap())
        val promoted = page.withPresentedTail(completedContent, null, livePresentedIds = setOf(live.id))
        assertEquals(streaming.messages.map(ChatMessage::id), promoted.messages.map(ChatMessage::id))
        assertSame(finished, promoted.messages.last())
        assertTrue(promoted.messages.last().parts.text().length > 1_024)

        val artifact = MarkdownArtifact(emptyList(), listOf(DocumentBlock.Paragraph("p0", listOf(InlineNode.Text("Tail")))))
        val body = PreparedMarkdown(finished, finished.parts, mapOf(0 to artifact), 0, MarkdownDisplayInputs(false, null, null))
        val committed = page.copy(messages = completedContent.messages, bodies = mapOf(live.id to body))
            .withPresentedTail(completedContent, null, livePresentedIds = setOf(live.id))
        assertEquals(promoted.messages.map(ChatMessage::id), committed.messages.map(ChatMessage::id))
        assertSame(finished, committed.messages.last())
        assertSame(artifact, committed.bodies.getValue(live.id).artifacts.getValue(0))
    }

    @Test
    fun unseenHistoryStillWaitsAndRemovedRepliesAreNotReinserted() {
        val unseen = CachedContent(listOf(user, finished), emptyMap())
        assertSame(page, page.withPresentedTail(unseen, null, livePresentedIds = emptySet()))
        val removed = CachedContent(listOf(user), emptyMap())
        assertSame(page, page.withPresentedTail(removed, null, livePresentedIds = setOf(live.id)))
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
