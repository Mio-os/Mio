package com.mine.mio.feature.chat.message

import com.mine.mio.feature.chat.pipeline.contentDocumentKeys

import com.mine.mio.core.model.ChatMessagePart
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ChatContentIdentityTest {
    @Test fun removingBlankTextAtCompletionKeepsBodyAndToolDocumentKeys() {
        val streaming = listOf(ChatMessagePart.Text("\n"), ChatMessagePart.Thinking("thought"),
            ChatMessagePart.Tool("search", "result", toolCallId = "call"), ChatMessagePart.Text("answer"))
        val before = contentDocumentKeys("message", streaming)
        val terminal = contentDocumentKeys("message", streaming.drop(1))
        assertEquals(before.drop(1), terminal)
        assertNotEquals(before.last(), contentDocumentKeys("other", streaming).last())
    }

    @Test fun sameNamedToolsWithDifferentCallsDoNotShareADocumentKey() {
        val keys = contentDocumentKeys("message", listOf(
            ChatMessagePart.Tool("search", "one", toolCallId = "one"),
            ChatMessagePart.Tool("search", "two", toolCallId = "two")))
        assertNotEquals(keys[0], keys[1])
    }
}
