package com.mine.mio.feature.chat.message.presentation

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.document.*
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TimelineBootstrapTest {
    @Test fun importedReadableVersionsCannotBlockTheNewConsumersFirstLegalCommit() = runBlocking {
        val projector = ChatPresentationProjector(Dispatchers.Unconfined)
        val id = DocumentId("s", "reply", PartKey.Body(0))
        val options = DisplayOptions()
        val oldText = "original"
        val text = "original continued while away"
        val before = message(oldText)
        val after = message(text)
        val old = ChatDocumentCompiler().compile(id, SourceStamp(1, 99, CompletionMode.STREAMING_REPAIR), options, oldText)
        val oldRows = projector.projectRows(listOf(before), mapOf(id to old), "s")
        val snapshot = TimelineSnapshot(TimelinePresentation(listOf(before), mapOf(id to old), oldRows), listOf(before))
        projector.prepareDocument(id, text, options) // Actual prepared background checkpoint.
        val stamp = SourceStamp(1, 1, CompletionMode.STREAMING_REPAIR)
        val input = TextPresentation(text, text, stamp, stamp, false, false)
        val keys = timelinePartKeys(listOf(after))
        val seed = requireNotNull(bootstrapTimeline(snapshot, listOf(after), listOf(after), mapOf(id to input), options,
            "s", projector, ConsumerKey("new", 1), "reply", keys))
        val readable = seed.documents.getValue(id)
        assertEquals(text, readable.s1Source)
        assertEquals(0, readable.stamp.revision)
        assertEquals(CompletionMode.TERMINAL, readable.stamp.completionMode)
        assertTrue(id in seed.pendingDocuments, "A readable terminal face cannot acknowledge a streaming-repair request")
        val owner = TimelineDocuments(projector, ConsumerKey("new", 1), "s", seed)
        owner.submit(TimelineInput(listOf(after), mapOf(id to input), options, "reply", keys))
        val worker = launch(start = CoroutineStart.UNDISPATCHED) { owner.consume() }
        try {
            assertEquals(1, owner.current.documents.getValue(id).stamp.revision)
            assertEquals(CompletionMode.STREAMING_REPAIR, owner.current.documents.getValue(id).stamp.completionMode)
            assertFalse(id in owner.current.pendingDocuments)
        } finally { worker.cancel() }
    }

    @Test fun aReplacedSourceCannotReplayTheDepartedSemanticFace() {
        val projector = ChatPresentationProjector(Dispatchers.Unconfined)
        val id = DocumentId("s", "reply", PartKey.Body(0))
        val options = DisplayOptions()
        val old = ChatDocumentCompiler().compile(id, SourceStamp(1, 10, CompletionMode.TERMINAL), options, "original")
        val before = message("original")
        val after = message("replacement")
        val snapshot = TimelineSnapshot(TimelinePresentation(listOf(before), mapOf(id to old)), listOf(before))
        val stamp = SourceStamp(1, 1, CompletionMode.TERMINAL)
        val input = TextPresentation("replacement", "replacement", stamp, stamp, false, false)
        assertNull(bootstrapTimeline(snapshot, listOf(after), listOf(after), mapOf(id to input), options,
            "s", projector, ConsumerKey("new", 1), null, timelinePartKeys(listOf(after))))
    }

    private fun message(text: String) = ChatMessage("reply", ChatRole.Assistant, listOf(ChatMessagePart.Text(text)))
}
