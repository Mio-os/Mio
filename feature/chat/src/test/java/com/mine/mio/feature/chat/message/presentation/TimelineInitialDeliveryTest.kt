package com.mine.mio.feature.chat.message.presentation

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.document.*
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.jupiter.api.Test

class TimelineInitialDeliveryTest {
    private val options = DisplayOptions(latexEnabled = false, htmlEnabled = false)
    private val consumer = ConsumerKey("cold-cohort", 1)
    private val thought = ChatMessagePart.Thinking("Recorded thought", createdAt = 1, finishedAt = 2)
    private val original = ChatMessage("reply", ChatRole.Assistant, listOf(thought, ChatMessagePart.Text("Recorded body")))

    @Test fun firstFrozenCohortIsAtomicDespiteContinuingTokensAndANewPart() = runBlocking {
        val queue = QueuedCompiler()
        val owner = TimelineDocuments(ChatPresentationProjector(queue), consumer, "s")
        val initial = input(original, terminal = false)
        owner.submit(initial)
        val worker = launch(start = CoroutineStart.UNDISPATCHED) { owner.consume() }
        try {
            assertEquals(1, queue.pending)
            val later = original.copy(parts = listOf(thought, ChatMessagePart.Text("Recorded body continued"), ChatMessagePart.Text("A later part")))
            owner.submit(input(later, terminal = false, revision = 2))
            assertTrue(queue.runNext()); yield()
            assertFalse(owner.current.initialReady)
            assertTrue("No completed-looking thinking header or body shell may escape the partial cold cohort", owner.current.rows.isEmpty())
            assertEquals(1, queue.pending)
            owner.submit(input(later.copy(parts = later.parts.map { if (it is ChatMessagePart.Text && it.content.startsWith("Recorded"))
                it.copy(content = it.content + " again") else it }), terminal = false, revision = 3))
            assertTrue(queue.runNext()); yield()
            assertTrue("Continuous newer revisions cannot move the first checkpoint or starve it", owner.current.initialReady)
            assertEquals(original.parts, owner.current.messages.single().parts)
            assertEquals(setOf(PartKey.Thinking(0), PartKey.Body(0)), owner.current.documents.keys.map { it.partKey }.toSet())
            assertEquals("Recorded body", owner.current.documents.getValue(DocumentId("s", "reply", PartKey.Body(0))).s1Source)
            assertTrue("The uncompiled later part is not an empty member of the first face", owner.current.rows.none { it.key.partKey == PartKey.Body(1) })
            assertTrue(queue.runNext()); yield() // Same thought at the newer source revision commits first.
            val pendingPart = owner.current.rows.single { it.key.partKey == PartKey.Body(1) }
            assertEquals(RowPayload.ChromePayload("loading"), pendingPart.payload)
            assertTrue(owner.current.pendingDocuments.contains(DocumentId("s", "reply", PartKey.Body(1))))
            assertFalse("A pending part cannot pretend to be readable empty text", pendingPart.payload is RowPayload.PlainTextPayload)
        } finally { stop(worker, queue) }
    }

    @Test fun replacingOptionsDuringTheFirstCompileRestartsTheCohortWithoutPublishingTheOldFace() = runBlocking {
        val queue = QueuedCompiler()
        val owner = TimelineDocuments(ChatPresentationProjector(queue), consumer, "s")
        val configurable = original.copy(parts = listOf(ChatMessagePart.Text("<b>Recorded body</b>"), thought))
        owner.submit(input(configurable))
        val worker = launch(start = CoroutineStart.UNDISPATCHED) { owner.consume() }
        try {
            val replacement = input(configurable).copy(options = options.copy(htmlEnabled = true))
            owner.submit(replacement)
            assertTrue(queue.runNext()); yield()
            assertFalse(owner.current.initialReady)
            assertTrue(owner.current.rows.isEmpty())
            assertTrue(queue.runNext()); yield()
            assertFalse(owner.current.initialReady)
            assertTrue(queue.runNext()); yield()
            assertTrue(owner.current.initialReady)
            val body = owner.current.documents.getValue(DocumentId("s", "reply", PartKey.Body(0)))
            assertTrue(body.options.htmlEnabled)
            assertEquals(configurable.parts, owner.current.messages.single().parts)
            assertTrue(owner.current.pendingDocuments.isEmpty())
        } finally { stop(worker, queue) }
    }

    @Test fun emptyTextCompletesCanonicallyAndPureToolsNeverWaitForUnrelatedResources() = runBlocking {
        val queue = QueuedCompiler()
        val owner = TimelineDocuments(ChatPresentationProjector(queue), consumer, "s")
        val empty = original.copy(parts = listOf(ChatMessagePart.Text("")))
        owner.submit(input(empty))
        val worker = launch(start = CoroutineStart.UNDISPATCHED) { owner.consume() }
        try {
            assertFalse(owner.current.initialReady)
            assertTrue(queue.runNext()); yield()
            assertTrue(owner.current.initialReady)
            assertTrue(owner.current.rows.isEmpty())
            assertTrue(owner.current.pendingDocuments.isEmpty())
        } finally { stop(worker, queue) }
        val tools = TimelineDocuments(ChatPresentationProjector(queue), consumer, "s")
        val tool = original.copy(parts = listOf(ChatMessagePart.Tool("lookup", "{result}", arguments = "{args}", toolCallId = "call")))
        tools.submit(input(tool))
        val toolWorker = launch(start = CoroutineStart.UNDISPATCHED) { tools.consume() }
        try {
            assertTrue(tools.current.initialReady)
            assertTrue(tools.current.rows.any { it.contentType == RowContentType.TOOL_ITEM })
            assertTrue(tools.current.documents.isEmpty())
            assertEquals("No JSON formatting, image, highlighting or tool delivery task belongs to the cold semantic gate", 0, queue.pending)
        } finally { stop(toolWorker, queue) }
    }

    @Test fun coldBootstrapRequiresEveryCurrentSourceAndItsRealCompletionMode() = runBlocking {
        val projector = ChatPresentationProjector(Dispatchers.Unconfined)
        val request = input(original)
        val thinkId = DocumentId("s", "reply", PartKey.Thinking(0))
        val bodyId = DocumentId("s", "reply", PartKey.Body(0))
        projector.prepareDocument(thinkId, thought.content, options.copy(markdownEnabled = false))
        fun bootstrap(requested: TimelineInput) = bootstrapTimeline(null, requested.messages, requested.messages,
            requested.sources, requested.options, "s", projector, consumer, requested.streamingMessageId, requested.partKeys)
        assertNull("A partial L2 hit cannot publish the other historical body as a blank shell", bootstrap(request))
        projector.prepareDocument(bodyId, "Recorded body", options)
        val ready = requireNotNull(bootstrap(request))
        assertTrue(ready.initialReady)
        assertEquals(request.sources.keys, ready.documents.keys)
        assertTrue(ready.pendingDocuments.isEmpty())
        assertTrue(ready.documents.values.all { it.stamp.completionMode == CompletionMode.TERMINAL })
        assertNull("A terminal cache object cannot masquerade as an actual repair-mode first cohort", bootstrap(input(original, terminal = false)))
    }

    @Test fun missingSemanticTextPreservesIdentityWhileCanonicalEmptyTextIsNotLoading() {
        val id = DocumentId("s", "reply", PartKey.Body(0))
        val row = ChatRow(RowKey(id.messageId, id.partKey, "raw"), RowContentType.PARAGRAPH, 7,
            SourceSpan(0, 4), GroupDecoration("reply", SurfaceRole.ASSISTANT_BODY, 0, true, true),
            RowPayload.PlainTextPayload("body"))
        val pending = semanticLoadingRows(listOf(row), setOf(id), emptySet(), "s").single()
        assertEquals(row.key, pending.key)
        assertEquals(row.s1Span, pending.s1Span)
        assertEquals(row.decoration, pending.decoration)
        assertEquals(row.payloadRevision, pending.payloadRevision)
        assertEquals(RowPayload.ChromePayload("loading"), pending.payload)
        val empty = row.copy(payload = RowPayload.PlainTextPayload(""), s1Span = SourceSpan.EMPTY)
        assertEquals("An actually delivered empty source is not unresolved work", empty,
            semanticLoadingRows(listOf(empty), setOf(id), setOf(id), "s").single())
    }

    private fun input(message: ChatMessage, terminal: Boolean = true, revision: Long = 1): TimelineInput {
        val stamp = SourceStamp(1, revision, if (terminal) CompletionMode.TERMINAL else CompletionMode.STREAMING_REPAIR)
        val sources = PartKeyMapper.map(message.parts).mapNotNull { (key, part) ->
            val text = when (part) { is ChatMessagePart.Text -> part.content; is ChatMessagePart.Thinking -> part.content; else -> null }
            text?.let { DocumentId("s", message.id, key) to TextPresentation(it, it, stamp, stamp, false, false) }
        }.toMap()
        return TimelineInput(listOf(message), sources, options, message.id.takeUnless { terminal }, timelinePartKeys(listOf(message)))
    }

    private suspend fun stop(worker: kotlinx.coroutines.Job, queue: QueuedCompiler) {
        worker.cancel()
        while (queue.runNext()) yield()
        worker.join()
    }

    private class QueuedCompiler : CoroutineDispatcher() {
        private val queue = ConcurrentLinkedQueue<Runnable>()
        val pending: Int get() = queue.size
        override fun dispatch(context: CoroutineContext, block: Runnable) { queue += block }
        fun runNext(): Boolean = queue.poll()?.let { it.run(); true } ?: false
    }
}
