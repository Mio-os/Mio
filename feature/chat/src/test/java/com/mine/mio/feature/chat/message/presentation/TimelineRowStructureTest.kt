package com.mine.mio.feature.chat.message.presentation

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.document.ChatDocument
import com.mine.mio.feature.chat.message.document.ChatDocumentCompiler
import com.mine.mio.feature.chat.message.document.CompletionMode
import com.mine.mio.feature.chat.message.document.DisplayOptions
import com.mine.mio.feature.chat.message.document.DocumentBlock
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.InlineNode
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceStamp
import com.mine.mio.feature.chat.message.document.SpanRelation
import com.mine.mio.feature.chat.message.document.documentSelectionText
import com.mine.mio.feature.chat.message.document.inlinesSelectionText
import com.mine.mio.feature.chat.message.document.preprocessMarkdownForAst
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TimelineRowStructureTest {
    @Test fun thirtyOneToolsStayIndependentWithOneStableProcessHeaderAndSingleImageOwner() {
        val image = ChatMessagePart.Image("file:///tool.png")
        val parts = buildList {
            add(ChatMessagePart.Thinking("plan"))
            repeat(31) { index ->
                add(ChatMessagePart.Tool("run-$index", "result-$index", toolCallId = "call-$index"))
                if (index == 0) add(image)
                add(ChatMessagePart.Text("\n"))
            }
            add(ChatMessagePart.Text("Answer"))
        }
        val projector = ChatPresentationProjector()
        val message = ChatMessage("m", ChatRole.Assistant, parts)
        val original = projector.projectRows(listOf(message), emptyMap(), "s", streamingMessageId = "m")
        val structured = structureTimelineRows(original, listOf(message))
        val tools = structured.rows.filter { it.contentType == RowContentType.TOOL_ITEM }
        assertEquals(31, tools.size)
        assertEquals(original.filter { it.contentType == RowContentType.TOOL_ITEM }.map { it.key }, tools.map { it.key })
        assertEquals(1, structured.processSteps.size)
        val header = structured.rows.single { (it.payload as? RowPayload.ChromePayload)?.tag?.startsWith("process:") == true }
        assertEquals(setOf(structured.processOwners.getValue(header.key)), tools.map { structured.processOwners.getValue(it.key) }.toSet())
        assertEquals(listOf(image), structured.toolImages.getValue(tools.first().key))
        assertFalse(structured.rows.any { (it.payload as? RowPayload.PartPayload)?.part == image })
        assertEquals(1, structured.rows.count { it.key == RowKey("m", PartKey.Body(-2), "footer") })
        val shell = structured.rows.filter { it.decoration.surfaceRole != SurfaceRole.NONE }
        assertTrue(shell.all { it.decoration.surfaceOwnerId == message.id && it.decoration.surfaceRole == SurfaceRole.ASSISTANT_BODY })
        assertEquals(1, shell.map { it.decoration.continuousSegment }.toSet().size)
        assertNotEquals(message.id, structured.processOwners.getValue(header.key), "Fold ownership must remain independent of the message shell")

        val final = message.copy(parts = parts.filterNot { it is ChatMessagePart.Text && it.content.isBlank() })
        val again = structureTimelineRows(projector.projectRows(listOf(final), emptyMap(), "s"), listOf(final))
        assertEquals(structured.processSteps.keys, again.processSteps.keys)
        assertEquals(header.key, again.rows.single { (it.payload as? RowPayload.ChromePayload)?.tag?.startsWith("process:") == true }.key)
    }

    @Test fun bodySeparatesProcessGroupsAndUnpairedImageIsNotDropped() {
        val image = ChatMessagePart.Image("file:///without-tool.png")
        val message = ChatMessage("m", ChatRole.Assistant, listOf(
            ChatMessagePart.Tool("one", toolCallId = "one"), ChatMessagePart.Text("Between"),
            ChatMessagePart.Thinking("second"), image, ChatMessagePart.Text("After"),
        ))
        val original = ChatPresentationProjector().projectRows(listOf(message), emptyMap(), "s")
        val result = structureTimelineRows(original, listOf(message))
        assertEquals(2, result.processSteps.size)
        assertTrue(result.toolImages.isEmpty())
        assertEquals(1, result.rows.count { (it.payload as? RowPayload.PartPayload)?.part == image })
        assertEquals(listOf("Between", "After"), result.rows.mapNotNull { (it.payload as? RowPayload.PlainTextPayload)?.text })
        assertEquals(2, result.rows.count { (it.payload as? RowPayload.ChromePayload)?.tag?.startsWith("process:") == true })
        assertEquals(1, result.rows.filter { it.decoration.surfaceRole != SurfaceRole.NONE }
            .map { it.decoration.surfaceOwnerId to it.decoration.continuousSegment }.toSet().size)
    }

    @Test fun longRichParagraphAndPlainTextHaveBoundedRowsAndPreserveRealSourceAndInlineWrappers() {
        val source = "[**" + "word😀 ".repeat(700) + " &amp; ${'$'}x+y${'$'} tail**](https://example.com)"
        val doc = document(source)
        val paragraph = doc.blocks.single() as DocumentBlock.Paragraph
        val rows = structured(doc).rows.filter { it.payload is RowPayload.DocumentBlockPayload }
        assertTrue(rows.size > 1)
        val chunks = rows.map { (it.payload as RowPayload.DocumentBlockPayload).block as DocumentBlock.Paragraph }
        assertEquals(inlinesSelectionText(paragraph.inlines), chunks.joinToString("") { inlinesSelectionText(it.inlines) })
        assertEquals(rows.size, rows.map { it.key }.toSet().size)
        assertTrue(rows.all { (it.payload as RowPayload.DocumentBlockPayload).document === doc })
        assertTrue(rows.zipWithNext().all { (left, right) -> left.s1Span.end <= right.s1Span.start })
        val originalAtoms = leaves(paragraph.inlines).filter { it is InlineNode.InlineMath || it is InlineNode.Text && it.sourceRelation != SpanRelation.IDENTITY }
        assertEquals(originalAtoms, chunks.flatMap { leaves(it.inlines) }.filter { it is InlineNode.InlineMath || it is InlineNode.Text && it.sourceRelation != SpanRelation.IDENTITY })
        val s2 = preprocessMarkdownForAst(source, true, CompletionMode.TERMINAL).s2Text
        chunks.forEach { chunk ->
            assertTrue(inlinesSelectionText(chunk.inlines).length <= TimelineTextUnit)
            assertTrue(chunk.inlines.all { it is InlineNode.Link })
            assertTrue(chunk.inlines.filterIsInstance<InlineNode.Link>().all { link -> link.children.all { it is InlineNode.Strong } })
            leaves(chunk.inlines).filterIsInstance<InlineNode.Text>().filter { it.sourceRelation == SpanRelation.IDENTITY }.forEach { text ->
                assertEquals(text.value, s2.substring(text.s2Span.start, text.s2Span.end))
                assertFalse(text.value.lastOrNull()?.isHighSurrogate() == true)
                assertFalse(text.value.firstOrNull()?.isLowSurrogate() == true)
            }
        }
        val plain = "x".repeat(TimelineTextUnit - 1) + "\r\n" + "plain😀 ".repeat(1200)
        val message = ChatMessage("plain", ChatRole.Assistant, listOf(ChatMessagePart.Text(plain)))
        val original = ChatPresentationProjector().projectRows(listOf(message), emptyMap(), "s")
        val pieces = structureTimelineRows(original, listOf(message)).rows.mapNotNull { (it.payload as? RowPayload.PlainTextPayload)?.text }
        assertEquals(plain, pieces.joinToString(""))
        assertTrue(pieces.all { it.length <= TimelineTextUnit })
        assertTrue(pieces.none { it.endsWith("\r") || it.startsWith("\n") })
    }

    @Test fun orderedListSplitsByItemWithoutLosingNumberingOrChangingExistingKeysOnAppend() {
        val source = (3..122).joinToString("\n") { "$it. item-$it" }
        val doc = document(source)
        val rows = structured(doc).rows.filter { it.payload is RowPayload.DocumentBlockPayload }
        assertEquals(120, rows.size)
        val blocks = rows.map { (it.payload as RowPayload.DocumentBlockPayload).block as DocumentBlock.ListBlock }
        assertTrue(blocks.all { it.items.size == 1 })
        assertEquals(documentSelectionText(doc), blocks.joinToString("\n") { documentSelectionText(doc.copy(blocks = listOf(it))) })
        val appended = structured(document(source + "\n123. item-123")).rows.filter { it.payload is RowPayload.DocumentBlockPayload }
        assertEquals(rows.map { it.key }, appended.dropLast(1).map { it.key })
    }

    @Test fun tableIsKeptCompleteUntilSharedColumnVirtualRowsHaveARealRenderer() {
        val source = "| a | b |\n|---|---|\n" + (1..400).joinToString("\n") { "| $it | value-$it |" }
        val doc = document(source)
        val table = doc.blocks.single() as DocumentBlock.Table
        val result = structured(doc)
        val output = result.rows.mapNotNull { (it.payload as? RowPayload.DocumentBlockPayload)?.block as? DocumentBlock.Table }.single()
        assertSame(table, output)
        assertEquals(401, output.rows.size)
        assertEquals(1, result.rows.count { it.contentType == RowContentType.FOOTER })
    }

    private fun document(source: String): ChatDocument = ChatDocumentCompiler.compileCold(
        DocumentId("s", "m", PartKey.Body(0)), SourceStamp(1, 1, CompletionMode.TERMINAL), DisplayOptions(), source,
    )

    private fun structured(doc: ChatDocument): TimelineRowStructure {
        val message = ChatMessage("m", ChatRole.Assistant, listOf(ChatMessagePart.Text(doc.s1Source)))
        return structureTimelineRows(ChatPresentationProjector().projectRows(listOf(message), mapOf(doc.id to doc), "s"), listOf(message))
    }

    private fun leaves(nodes: List<InlineNode>): List<InlineNode> = nodes.flatMap { node -> when (node) {
        is InlineNode.Link -> leaves(node.children)
        is InlineNode.Strong -> leaves(node.children)
        is InlineNode.Emphasis -> leaves(node.children)
        is InlineNode.Strikethrough -> leaves(node.children)
        is InlineNode.StyledSpan -> leaves(node.children)
        else -> listOf(node)
    } }
}
