package com.mine.mio.feature.chat.message

import android.content.ClipData
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.SelectionState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.document.ChatDocument
import com.mine.mio.feature.chat.message.document.ChatDocumentCompiler
import com.mine.mio.feature.chat.message.document.CompletionMode
import com.mine.mio.feature.chat.message.document.DisplayOptions
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceStamp
import com.mine.mio.feature.chat.message.document.documentSelectionText
import com.mine.mio.feature.chat.message.parts.richtext.wholeMarkdownSelectionText
import com.mine.mio.feature.chat.message.presentation.ChatPresentationProjector
import com.mine.mio.feature.chat.message.presentation.ChatRow
import com.mine.mio.feature.chat.message.presentation.RowPayload
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MessageSelectionBoundaryTest {
    @get:Rule val compose = createComposeRule()
    private val paragraphs = listOf("Alpha", "Bravo", "Charlie", "Delta", "Echo", "Foxtrot").map { "$it continues." }
    private val markdown = paragraphs.joinToString("\n\n")
    private val message = reply("reply", markdown)

    @Test fun officialContainerSelectsAcrossSeparateTextNodes() {
        val selection = SelectionState()
        compose.setContent { SelectionContainer(state = selection) { Column { paragraphs.forEach { BasicText(it) } } } }
        assertCrossParagraphSelection(selection)
    }

    @Test fun flatChatRowsSelectInPlaceAndKeepTheNeighbouringMessageOut() {
        val fixture = prepared(message)
        val next = prepared(reply("next", "Neighbouring text."))
        val state = MessageInteractionState()
        compose.setContent {
            SelectionFixture(state, LazyListState()) {
                Column { fixture.rows.forEach { ReplyRow(fixture, it) }; next.rows.forEach { ReplyRow(next, it) } }
            }
        }
        compose.runOnIdle { assertTrue(state.selection.getSelectableTexts().isEmpty()) }
        openSelection(state, fixture, fixture.rows.first().key.toString())
        assertCrossParagraphSelection(state.selection)
    }

    @Test fun flatRowsUseTheActualStartTextAndKeepTheReadingPosition() {
        val fixture = prepared(message)
        val state = MessageInteractionState()
        val list = LazyListState(firstVisibleItemIndex = 2)
        compose.setContent {
            SelectionFixture(state, list) {
                LazyColumn(state = list) { items(fixture.rows, key = { it.key.toString() }) { ReplyRow(fixture, it) } }
            }
        }
        val before = compose.runOnIdle { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }
        val tap = compose.onNodeWithText(paragraphs[2]).fetchSemanticsNode().positionInWindow + Offset(6f, 8f)
        openSelection(state, fixture, fixture.rows[2].key.toString(), tap)
        compose.runOnIdle {
            assertEquals("Charlie", state.selection.selectedTexts.joinToString("") { it.text })
            assertEquals(before, list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset)
        }
    }

    @Test fun nativeSelectAllCopiesUncomposedParagraphsWithoutExpandingTheLazyList() {
        val all = (1..60).map { "Text part $it" }
        val fixture = prepared(reply("long", all.joinToString("\n\n")))
        val list = LazyListState()
        val state = MessageInteractionState()
        lateinit var clipboard: Clipboard
        var copied = ""
        compose.setContent {
            val original = LocalClipboard.current
            val recording = remember(original) { object : Clipboard by original {
                override suspend fun setClipEntry(clipEntry: ClipEntry?) { copied = clipEntry?.clipData?.getItemAt(0)?.text.toString() }
            } }
            CompositionLocalProvider(LocalClipboard provides recording) {
                val adapter = remember(recording, state) { NativeMessageSelectionAdapter(recording, null, null, state, "Select all") }
                SideEffect { clipboard = adapter.clipboard }
                SelectionFixture(state, list) {
                    LazyColumn(Modifier.height(240.dp), state = list) {
                        items(fixture.rows, key = { it.key.toString() }) { ReplyRow(fixture, it) }
                    }
                }
            }
        }
        openSelection(state, fixture, fixture.rows.first().key.toString())
        compose.runOnIdle {
            (state.active as MessageInteraction.Selecting).selectAll(state.selection)
            assertTrue(state.selection.selectedTexts.size < all.size)
        }
        runBlocking { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("selection", "visible paragraphs"))) }
        assertEquals(all.joinToString("\n"), copied)
        compose.runOnIdle { state.selection.select(TextRange(0, 4)) }
        runBlocking { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("selection", "Text"))) }
        assertEquals("Text", copied)
    }

    @Test fun fullMarkdownCopyIncludesCodeTableAndFormulaWithoutDialogRendering() = runBlocking {
        val code = (1..65).joinToString("\n") { "code line $it" }
        val body = MessageSelectionBody(listOf("Opening.\n\n~~~text\n$code\n~~~",
            "| Column | Value |\n| --- | --- |\n| Table cell | Data |\n\nClosing ${'$'}a+b${'$'}."), true, true)
        val full = wholeMarkdownSelectionText(body)
        assertTrue(full.startsWith("Opening.\n"))
        assertTrue(code in full)
        assertEquals(1, Regex("Table cell").findAll(full).count())
        assertTrue(full.endsWith("Closing ${'$'}a+b${'$'}."))
    }

    private fun assertCrossParagraphSelection(selection: SelectionState) = compose.runOnIdle {
        val from = paragraphs[0].length - 3
        val to = paragraphs[0].length + paragraphs[1].length + 3
        val expected = listOf(paragraphs[0].takeLast(3), paragraphs[1], paragraphs[2].take(3))
        selection.select(TextRange(from, to))
        assertEquals(expected, selection.selectedTexts.map { it.text })
        selection.select(TextRange(to, from))
        assertEquals(expected, selection.selectedTexts.map { it.text })
        selection.selectAll()
        assertEquals(paragraphs, selection.selectedTexts.map { it.text })
    }

    private fun openSelection(state: MessageInteractionState, fixture: FlatReply, row: String, point: Offset = Offset.Unspecified) {
        compose.runOnIdle {
            state.open(row, IntOffset.Zero, point)
            state.select(state.active as MessageInteraction.Menu, fixture.message, fixture.body)
        }
        compose.mainClock.advanceTimeBy(100)
        compose.runOnIdle { assertTrue(state.selection.selectedTexts.isNotEmpty()) }
    }

    @Composable private fun SelectionFixture(state: MessageInteractionState, list: LazyListState, content: @Composable () -> Unit) {
        MioTheme { CompositionLocalProvider(LocalMessageInteraction provides state) {
            NativeMessageSelection(state, content)
            InlineSelectionLifecycle(state, list)
        } }
    }

    @Composable private fun ReplyRow(fixture: FlatReply, row: ChatRow) {
        CompositionLocalProvider(LocalCanonicalSelectionDocument provides CanonicalSelectionDocument(fixture.document, 0)) {
            FlatMessageRow(row, fixture.message, fixture.message.parts, MessageDisplayConfig(latexEnabled = false, tokenStats = false),
                streaming = false, versions = null, actions = FlatMessageActions({}, { _, _ -> }, {}, { _, _ -> }),
                selectionBody = fixture.body)
        }
    }

    private data class FlatReply(val message: ChatMessage, val document: ChatDocument, val rows: List<ChatRow>, val body: MessageSelectionBody)
    private fun prepared(message: ChatMessage): FlatReply {
        val source = (message.parts.single() as ChatMessagePart.Text).content
        val id = DocumentId("selection", message.id, PartKey.Body(0))
        val doc = ChatDocumentCompiler.compileCold(id, SourceStamp(1, 1, CompletionMode.TERMINAL), DisplayOptions(latexEnabled = false), source)
        val rows = ChatPresentationProjector.Shared.projectRows(listOf(message), mapOf(id to doc), "selection")
            .filter { it.payload is RowPayload.DocumentBlockPayload }
        return FlatReply(message, doc, rows, MessageSelectionBody(listOf(source), true, false, canonicalText = documentSelectionText(doc)))
    }
    private fun reply(id: String, text: String) = ChatMessage(id, ChatRole.Assistant, listOf(ChatMessagePart.Text(text)))
}
