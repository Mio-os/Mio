package com.mine.mio.feature.chat.message

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.document.ChatDocumentCompiler
import com.mine.mio.feature.chat.message.document.CompletionMode
import com.mine.mio.feature.chat.message.document.DisplayOptions
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceStamp
import com.mine.mio.feature.chat.message.presentation.TimelinePresentation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineSelectionDocumentsTest {
    @Test fun selectionEntryUsesTheCommittedTextDocumentForPureTextImagesAndMixedContent() {
        val sources = listOf("plain text", "**![ALT](image.png)**", "before ![ALT](image.png) after")
        val messages = sources.mapIndexed { index, source -> ChatMessage("message-$index", ChatRole.Assistant, listOf(ChatMessagePart.Text(source))) }
        val documents = messages.associate { message ->
            val id = DocumentId("session", message.id, PartKey.Body(0))
            id to ChatDocumentCompiler.compileCold(id, SourceStamp(1, 1, CompletionMode.TERMINAL), DisplayOptions(),
                (message.parts.single() as ChatMessagePart.Text).content)
        }
        val bodies = timelineSelectionDocuments(TimelinePresentation(messages = messages, documents = documents),
            "session", MessageDisplayConfig()).bodies
        assertTrue(bodies.getValue(messages[0].id).canSelect)
        assertFalse("Raw image Markdown must not create a phantom text-selection entry", bodies.getValue(messages[1].id).canSelect)
        assertTrue(bodies.getValue(messages[2].id).canSelect)
        assertFalse(bodies.getValue(messages[2].id).canonicalText!!.contains("ALT"))
        assertTrue(MessageSelectionBody(listOf("fallback text"), false, false).canSelect)
        assertFalse(MessageSelectionBody(listOf(" "), false, false).canSelect)
    }

    @Test fun emptyImageDocumentKeepsItsContextWithoutAddingACopySeparator() {
        val sources = listOf("repeat", "**![ALT](image.png)**", "repeat")
        val message = ChatMessage("message", ChatRole.Assistant, sources.map { ChatMessagePart.Text(it) })
        val keys = listOf(PartKey.Body(2), PartKey.Body(5), PartKey.Body(8))
        val options = DisplayOptions(markdownEnabled = true, latexEnabled = true, htmlEnabled = false)
        val documents = sources.mapIndexed { index, source ->
            val id = DocumentId("session", message.id, keys[index])
            id to ChatDocumentCompiler.compileCold(id, SourceStamp(1, 1, CompletionMode.TERMINAL), options, source)
        }.toMap()
        val timeline = TimelinePresentation(messages = listOf(message), documents = documents,
            partKeys = mapOf(message.id to keys))
        val selected = timelineSelectionDocuments(timeline, "session", MessageDisplayConfig())
        val body = selected.bodies.getValue(message.id)
        assertEquals(sources, body.parts)
        assertEquals("repeat\nrepeat", body.canonicalText)
        val first = selected.canonical.getValue(DocumentId("session", message.id, keys[0]))
        val image = selected.canonical.getValue(DocumentId("session", message.id, keys[1]))
        val last = selected.canonical.getValue(DocumentId("session", message.id, keys[2]))
        assertEquals(0, first.baseOffset)
        assertEquals(6, image.baseOffset)
        assertEquals(7, last.baseOffset)
        assertSame(documents[DocumentId("session", message.id, keys[1])], image.document)
        assertEquals("Logical raw part keys survive a different displayed ordinal", keys.toSet(), selected.canonical.keys.map { it.partKey }.toSet())
    }
}
