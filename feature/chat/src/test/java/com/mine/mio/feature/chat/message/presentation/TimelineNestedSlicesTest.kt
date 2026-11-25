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
import com.mine.mio.feature.chat.message.document.inlinesSelectionText
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TimelineNestedSlicesTest {
    @Test fun giantQuotedParagraphKeepsQuoteAndInlineLayersWithExactNonoverlappingSources() {
        val source = "> **" + "quoted😀 word ".repeat(1000) + "end**\n>\n> following paragraph"
        val doc = document(source)
        val original = doc.blocks.single() as DocumentBlock.Blockquote
        assertTrue((original.children.first() as DocumentBlock.Paragraph).inlines.any { it is InlineNode.Strong })
        val rows = rows(doc)
        assertTrue(rows.size > 4)
        val quotes = rows.map { payload(it).block as DocumentBlock.Blockquote }
        assertTrue(quotes.all { it.blockId == original.blockId && it.children.size == 1 })
        val paragraphs = quotes.flatMap { it.children }.map { it as DocumentBlock.Paragraph }
        assertEquals(text(original), paragraphs.joinToString("") { text(it) })
        assertTrue(paragraphs.dropLast(1).all { it.inlines.all { node -> node is InlineNode.Strong } })
        verifySlices(doc, rows, paragraphs)
        assertEquals(rows.map { it.key }, rows(document(source + " appended")).map { it.key })
        assertTrue(rows.drop(1).dropLast(1).all { "/continuation:" in it.key.subSlotId })
        assertFalse("/continuation:" in rows.last().key.subSlotId, "new source paragraph retains its block spacing")
    }

    @Test fun htmlStyledContainerRecursesWithoutLosingStyleOrTextOwnership() {
        val source = "<div style=\"color:#ff0000;text-align:center\"><p><em>" +
            "styled😀 text &amp; ".repeat(900) + "</em></p></div>"
        val doc = document(source)
        val original = doc.blocks.single() as DocumentBlock.StyledContainer
        val rows = rows(doc)
        val containers = rows.map { payload(it).block as DocumentBlock.StyledContainer }
        assertTrue(containers.size > 4)
        assertTrue(containers.all { it.style == original.style && it.textAlign == original.textAlign && it.blockId == original.blockId })
        val paragraphs = containers.flatMap { it.children }.map { it as DocumentBlock.Paragraph }
        assertEquals(text(original), paragraphs.joinToString("") { text(it) })
        verifySlices(doc, rows, paragraphs)
    }

    @Test fun aSingleLongListItemHasOneMarkerAndStableContinuationIdentity() {
        val source = "7. [**" + "list😀 value ".repeat(1000) + "end**](https://example.com)"
        val doc = document(source)
        val original = doc.blocks.single() as DocumentBlock.ListBlock
        val rows = rows(doc)
        val lists = rows.map { payload(it).block as DocumentBlock.ListBlock }
        val items = lists.map { it.items.single() }
        assertTrue(items.size > 4)
        assertTrue(items.all { it.ordinal == 7 && it.blockId == original.items.single().blockId })
        assertFalse(items.first().isContinuation)
        assertTrue(items.drop(1).all { it.isContinuation })
        assertTrue(lists.all { it.ordered == original.ordered && it.tight == original.tight && it.startNumber == 7 })
        val paragraphs = items.flatMap { it.blocks }.map { it as DocumentBlock.Paragraph }
        assertTrue(paragraphs.all { paragraph -> paragraph.inlines.all { node ->
            node is InlineNode.Link && node.children.all { it is InlineNode.Strong }
        } })
        assertEquals(text(original), paragraphs.joinToString("") { text(it) })
        assertTrue(rows.drop(1).all { "/continuation:" in it.key.subSlotId })
        assertEquals(rows.map { it.key }, rows(document(source + " appended")).map { it.key })
        verifySlices(doc, rows, paragraphs)
    }

    @Test fun detailsRemainsOneInteractiveOwnerUntilItsOwnBoundedRendererReplacesIt() {
        val doc = document("<details><summary>title</summary><p>" + "detail ".repeat(2000) + "</p></details>")
        val original = doc.blocks.single() as DocumentBlock.Details
        val output = rows(doc)
        assertEquals(1, output.size)
        assertSame(original, payload(output.single()).block)
    }

    private fun verifySlices(doc: ChatDocument, rows: List<ChatRow>, paragraphs: List<DocumentBlock.Paragraph>) {
        assertEquals(rows.size, rows.map { it.key }.toSet().size)
        assertTrue(rows.all { payload(it).document === doc })
        assertTrue(rows.zipWithNext().all { (a, b) -> a.s1Span.end <= b.s1Span.start })
        paragraphs.forEach { paragraph ->
            assertTrue(inlinesSelectionText(paragraph.inlines).length <= TimelineTextUnit)
            leaves(paragraph.inlines).filterIsInstance<InlineNode.Text>().forEach { value ->
                assertFalse(value.value.firstOrNull()?.isLowSurrogate() == true)
                assertFalse(value.value.lastOrNull()?.isHighSurrogate() == true)
            }
        }
    }

    private fun rows(doc: ChatDocument): List<ChatRow> {
        val message = ChatMessage("m", ChatRole.Assistant, listOf(ChatMessagePart.Text(doc.s1Source)))
        val projector = ChatPresentationProjector()
        return structureTimelineRows(projector.projectRows(listOf(message), mapOf(doc.id to doc), "s"), listOf(message))
            .rows.filter { it.payload is RowPayload.DocumentBlockPayload }
    }

    private fun payload(row: ChatRow) = row.payload as RowPayload.DocumentBlockPayload
    private fun document(source: String) = ChatDocumentCompiler.compileCold(DocumentId("s", "m", PartKey.Body(0)),
        SourceStamp(1, 1, CompletionMode.TERMINAL), DisplayOptions(), source)

    private fun text(block: DocumentBlock): String = when (block) {
        is DocumentBlock.Paragraph -> inlinesSelectionText(block.inlines)
        is DocumentBlock.Blockquote -> block.children.joinToString("") { text(it) }
        is DocumentBlock.StyledContainer -> block.children.joinToString("") { text(it) }
        is DocumentBlock.ListBlock -> block.items.flatMap { it.blocks }.joinToString("") { text(it) }
        else -> error("Unexpected block ${block::class}")
    }

    private fun leaves(nodes: List<InlineNode>): List<InlineNode> = nodes.flatMap { node -> when (node) {
        is InlineNode.Link -> leaves(node.children)
        is InlineNode.Strong -> leaves(node.children)
        is InlineNode.Emphasis -> leaves(node.children)
        is InlineNode.StyledSpan -> leaves(node.children)
        else -> listOf(node)
    } }
}
