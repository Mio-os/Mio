package com.mine.mio.feature.chat.message

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.document.*
import com.mine.mio.feature.chat.message.presentation.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w480dp-h900dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LegacyReadPositionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun legacyOrdinalWaitsForItsDocumentThenAdaptsSourceAndOnlyCompatiblePixels() {
        val source = "first paragraph\n\nsecond paragraph\n\nthird paragraph"
        val message = ChatMessage("doc", ChatRole.Assistant, listOf(ChatMessagePart.Thinking("thought"), ChatMessagePart.Text(source)))
        val doc = ChatDocumentCompiler().compile(DocumentId("s", "doc", PartKey.Body(0)),
            SourceStamp(1, 1, CompletionMode.TERMINAL), DisplayOptions(), source)
        val rows = doc.blocks.map { block -> ChatRow(RowKey("doc", PartKey.Body(0), block.blockId), RowContentType.PARAGRAPH,
            1, block.s1Span, GroupDecoration("doc", SurfaceRole.ASSISTANT_BODY, 0, true, true),
            RowPayload.DocumentBlockPayload(block, doc.formulas, source, doc)) }
        val saved = SavedScroll("doc", 999, SavedBodyBlock(1, 2, 21, 480, 1f, 2f, true))
        val pending = TimelinePresentation(listOf(message), rows = rows)
        assertNull("A semantic block ordinal cannot be used as a Lazy row index before compilation",
            adaptLegacyReadPosition(saved, pending, listOf(message), "s", 480, Density(2f), 16))
        val ready = pending.copy(documents = mapOf(doc.id to doc))
        val adapted = requireNotNull(adaptLegacyReadPosition(saved, ready, listOf(message), "s", 480, Density(2f), 16))
        val anchor = requireNotNull(adapted.readAnchor)
        assertEquals(PartKey.Body(0), anchor.partKey)
        assertEquals(doc.blocks[2].s1Span, anchor.s1Span)
        assertEquals(doc.blocks[2].blockId, anchor.blockSlotId)
        assertFalse("The old format has no character geometry", anchor.textPosition)
        assertEquals(true, anchor.expanded)
        assertEquals(21, anchor.innerScrollPx)
        assertEquals(16, anchor.viewportOffsetPx)
        assertNull(adapted.block)
        val resized = requireNotNull(adaptLegacyReadPosition(saved, ready, listOf(message), "s", 320, Density(2f, 1.2f), 16))
        assertEquals(doc.blocks[2].s1Span, resized.readAnchor?.s1Span)
        assertEquals(0, resized.readAnchor?.innerScrollPx)
    }

    @Test fun legacyProcessCardUsesHeaderIdentityAndRetainsItsExplicitExpansion() {
        val thought = ChatMessagePart.Thinking("thought")
        val tool = ChatMessagePart.Tool("lookup", "result", toolCallId = "call")
        val message = ChatMessage("doc", ChatRole.Assistant, listOf(thought, tool))
        val decoration = GroupDecoration("group", SurfaceRole.PROCESS_CARD, 0, true, true)
        val header = ChatRow(RowKey("doc", PartKey.Thinking(0), "process-header"), RowContentType.HEADER,
            1, SourceSpan.EMPTY, decoration, RowPayload.ChromePayload("process:group"))
        val item = header.copy(key = RowKey("doc", PartKey.Tool("call"), "tool"), contentType = RowContentType.TOOL_ITEM,
            payload = RowPayload.PartPayload(tool))
        val rows = listOf(header, item)
        val structure = TimelineRowStructure(rows, mapOf("group" to message.parts), rows.associate { it.key to "group" }, emptyMap())
        val timeline = TimelinePresentation(listOf(message), rows = rows, structure = structure)
        val old = SavedScroll("doc", 3, SavedBodyBlock(0, -1, 500, 480, 1f, 2f, true))
        val migrated = requireNotNull(adaptLegacyReadPosition(old, timeline, listOf(message), "s", 480, Density(2f), 16))
        assertEquals("process-header", migrated.readAnchor?.blockSlotId)
        assertEquals(PartKey.Thinking(0), migrated.readAnchor?.partKey)
        assertEquals(true, migrated.readAnchor?.expanded)
        assertEquals("The old whole-card pixels cannot identify a member of the newly split group", 0, migrated.readAnchor?.innerScrollPx)
    }

    @Test fun coldRealPageRestoresLegacyHistoricalBodyBlockInsteadOfMessageHeader() {
        val saved = SavedScroll("history-12", 0, SavedBodyBlock(0, 2, 0, 480, 1f, 2f))
        val fixture = MessageTimelineIntegrationFixture(compose, withTools = false, initialSaved = saved)
        val paragraphs = (0..3).joinToString("\n\n") { "Historical paragraph $it source ".repeat(25) }
        fixture.messages = fixture.messages.map { if (it.id == "history-12")
            it.copy(parts = listOf(ChatMessagePart.Text(paragraphs))) else it }
        try {
            fixture.mount()
            fixture.await { fixture.document("history-12") != null && !fixture.state.restoring }
            val document = checkNotNull(fixture.document("history-12"))
            val expected = document.blocks[2]
            val actual = checkNotNull(fixture.read().readAnchor)
            assertEquals("history-12", actual.messageId)
            assertEquals(PartKey.Body(0), actual.partKey)
            assertTrue("The first visible source must be in the persisted third block, not the chrome header: $actual", expected.s1Span.contains(actual.s1Span.start))
            assertFalse(fixture.state.follow.isFollowing)
        } finally { fixture.close() }
    }
}
