package com.mine.mio.feature.chat.message.parts.richtext

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScript
import com.mine.mio.feature.chat.component.HomeChatWindow
import com.mine.mio.feature.chat.component.PreparedChatContent
import com.mine.mio.feature.chat.message.DisplayRegexPartCache
import com.mine.mio.feature.chat.message.DisplaySkinSnapshotStore
import com.mine.mio.feature.chat.message.displaySkinHandle
import com.mine.mio.feature.chat.message.document.CompletionMode
import com.mine.mio.feature.chat.message.document.DocumentBlock
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.PartKeyMapper
import com.mine.mio.feature.chat.message.document.documentSelectionText
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.richCodeFences
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.richPartIndex
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichBlockId
import com.mine.mio.feature.chat.message.presentation.ChatPresentationProjector
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class PreparedChatDocumentTest {
    @TempDir lateinit var directory: File
    private val projector = ChatPresentationProjector.Shared
    private val cache = FinalMarkdownCache()
    private val plain = MarkdownDisplayInputs(false, null, null)

    @BeforeEach fun clearSemanticCache() {
        projector.clearForTest()
        DisplayRegexPartCache.clearForTest()
    }

    @Test fun coldMultipartPreparationUsesLogicalPartsAndTheVisibleSemanticCache() = runBlocking {
        val parts = listOf(ChatMessagePart.Text(" "), ChatMessagePart.Thinking("thinking"),
            ChatMessagePart.Text("**first**"), ChatMessagePart.Tool("plain", "tool"),
            ChatMessagePart.Text("second"))
        val message = ChatMessage("reply", ChatRole.Assistant, parts)
        val prepared = cache.prepare("session", message, 0, plain)
        assertEquals(setOf(PartKey.Body(0), PartKey.Body(1)), prepared.documents.keys)
        prepared.documents.forEach { (key, document) ->
            assertEquals(DocumentId("session", "reply", key), document.id)
            assertEquals(CompletionMode.TERMINAL, document.stamp.completionMode)
            assertSame(projector.getCached(document.s1Source, plain.options)!!.blocks, document.blocks)
        }
        val cold = requireNotNull(cachedPreparedMarkdown("session", message, 0, plain))
        val rows = projector.projectRows(listOf(message), cold.documents.values.associateBy { it.id }, "session")
        assertEquals(listOf(PartKey.Body(0), PartKey.Body(1)), rows.filter {
            it.payload is com.mine.mio.feature.chat.message.presentation.RowPayload.DocumentBlockPayload
        }.map { it.key.partKey })
        assertTrue(cold.matches(message, 100, plain))
    }

    @Test fun memoryHitsAlwaysRebindSessionMessageAndPartIdentity() = runBlocking {
        val first = message("first", "same **body**")
        val original = cache.prepare("one", first, 0, plain).documents.getValue(PartKey.Body(0))
        val other = message("other", "same **body**")
        val cached = requireNotNull(cachedPreparedMarkdown("two", other, 0, plain))
        val rebound = cached.documents.getValue(PartKey.Body(0))
        assertEquals(DocumentId("two", "other", PartKey.Body(0)), rebound.id)
        assertSame(original.blocks, rebound.blocks)
        assertFalse(cached.matches(first, 0, plain))
        assertNull(cachedPreparedMarkdown("two", other.copy(parts = listOf(ChatMessagePart.Text("new source"))), 0, plain))
    }

    @Test fun htmlAndLatexConfigurationBelongToPreparationAndMemoryIdentity() = runBlocking {
        val source = "<div style=\"color:#ff0000\">red</div>\n\n\$x+1\$"
        val message = message("configured", source)
        val disabled = cache.prepare("session", message, 0, plain)
        val enabled = plain.copy(latex = true, html = true)
        assertFalse(plain.sameRenderKey(enabled))
        assertFalse(disabled.matches(message, 0, plain.copy(html = true)))
        assertNull(cachedPreparedMarkdown("session", message, 0, plain.copy(html = true)))
        assertNull(cachedPreparedMarkdown("session", message, 0, plain.copy(latex = true)))
        val rich = cache.prepare("session", message, 0, enabled).documents.getValue(PartKey.Body(0))
        assertEquals(enabled.options, rich.options)
        assertTrue(rich.formulas.isNotEmpty())
        assertNotEquals(disabled.documents.getValue(PartKey.Body(0)).blocks, rich.blocks)
        assertTrue(disabled.documents.getValue(PartKey.Body(0)).formulas.isEmpty())
        assertEquals(rich.blocks, requireNotNull(cachedPreparedMarkdown("session", message, 0, enabled))
            .documents.getValue(PartKey.Body(0)).blocks)
    }

    @Test fun skinErasingAnEarlierBodyCannotRenumberTheRemainingDocument() = runBlocking {
        val skin = displaySkinHandle(listOf(RegexScript("erase", "erase", findRegex = "^erase$",
            replaceString = "", placement = listOf(RegexPlacement.AI_OUTPUT), markdownOnly = true)),
            null, DisplaySkinSnapshotStore(directory))
        val inputs = plain.copy(skin = skin)
        val message = ChatMessage("skinned", ChatRole.Assistant,
            listOf(ChatMessagePart.Text("erase"), ChatMessagePart.Tool("plain", "done"), ChatMessagePart.Text("kept")))
        val prepared = cache.prepare("session", message, 2, inputs)
        assertEquals("", (prepared.parts.first() as ChatMessagePart.Text).content)
        assertEquals(setOf(PartKey.Body(1)), prepared.documents.keys)
        assertEquals("kept", documentSelectionText(prepared.documents.getValue(PartKey.Body(1))))
        assertEquals(prepared.documents.keys, requireNotNull(cachedPreparedMarkdown("session", message, 2, inputs)).documents.keys)
        assertFalse(prepared.matches(message, 3, inputs))
    }

    @Test fun coldHistoryWindowAndHomeUseTheRequestedHtmlRenderKey() = runBlocking {
        val rows = listOf(message("older", "**older**"), message("anchor", "<div>anchor</div>"),
            message("newer", "**newer**"))
        val html = plain.copy(html = true)
        cache.warmWith("history", rows, listOf(1), html, newerCount = 5)
        assertNull(cachedPreparedMarkdown("history", rows[0], 7, html))
        val anchor = requireNotNull(cachedPreparedMarkdown("history", rows[1], 6, html))
        assertNull(cachedPreparedMarkdown("history", rows[1], 6, plain))
        val home = HomeChatWindow()
        val page = PreparedChatContent(rows, emptyMap(), mapOf(rows[1].id to anchor), false, 0)
        home.displayed("history", page, true, html, null)
        home.leave("history")
        val original = requireNotNull(home.departure)
        original.prepareTimeline(rows, 0, cache)
        assertEquals(rows.size, original.page.bodies.size)
        assertTrue(original.page.bodies.values.flatMap { it.documents.values }.all { it.options.htmlEnabled })
        home.displayed("history", page, true, plain, null)
        home.leave("history")
        val changed = requireNotNull(home.departure)
        assertNotSame(original, changed)
        changed.prepareTimeline(rows, 0, cache)
        assertTrue(changed.page.bodies.values.flatMap { it.documents.values }.all { !it.options.htmlEnabled })
    }

    @Test fun richSnapshotPreheatConsumesTheSameNestedFenceModelsAndOrdinals() = runBlocking {
        val source = "```mermaid\ngraph TD; A-->B\n```\n\n> ```mermaid\n> graph TD; C-->D\n> ```"
        val prepared = cache.prepare("session", message("rich", source), 0, plain)
        val document = prepared.documents.getValue(PartKey.Body(0))
        val fences = richCodeFences(document.blocks)
        assertEquals(2, fences.size)
        assertEquals(listOf(0, 1), fences.map { it.codeOrdinal })
        assertTrue(document.blocks.any { it is DocumentBlock.Blockquote })
        assertEquals(listOf("graph TD; A-->B", "graph TD; C-->D"), fences.map { it.code.trim() })
        assertEquals(PartKeyMapper.map(prepared.message.parts).first().first, document.id.partKey)
    }

    @Test fun richPreheatAndVisibleRowsUseBodyOrdinalAfterThirtyOneTools() = runBlocking {
        val message = ChatMessage("rich-tools", ChatRole.Assistant, buildList {
            add(ChatMessagePart.Thinking("plan"))
            repeat(31) { add(ChatMessagePart.Tool("plain", "done", toolCallId = "tool-$it")) }
            add(ChatMessagePart.Text("```mermaid\ngraph TD; A-->B\n```"))
        })
        val prepared = cache.prepare("session", message, 0, plain)
        val mapped = PartKeyMapper.map(message.parts)
        val preheated = mapped.flatMapIndexed { index, (key, _) ->
            prepared.documents[key]?.let { document -> richCodeFences(document.blocks).map {
                RichBlockId(message.id, richPartIndex(key, index), it.codeOrdinal)
            } }.orEmpty()
        }
        val rows = projector.projectRows(listOf(message), prepared.documents.values.associateBy { it.id }, "session")
        val visible = rows.mapNotNull { row ->
            val block = (row.payload as? com.mine.mio.feature.chat.message.presentation.RowPayload.DocumentBlockPayload)
                ?.block as? DocumentBlock.CodeFence ?: return@mapNotNull null
            val rawIndex = mapped.indexOfFirst { it.first == row.key.partKey }
            RichBlockId(message.id, richPartIndex(row.key.partKey, rawIndex), block.codeOrdinal)
        }
        assertEquals(listOf(RichBlockId(message.id, 0, 0)), preheated)
        assertEquals(preheated, visible)
    }

    private fun message(id: String, text: String) = ChatMessage(id, ChatRole.Assistant, listOf(ChatMessagePart.Text(text)))
}
