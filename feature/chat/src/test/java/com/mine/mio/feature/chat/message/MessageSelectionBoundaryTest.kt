package com.mine.mio.feature.chat.message

import android.content.ClipData
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuData
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSession
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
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
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.render.parseToArtifactCached
import com.mine.mio.feature.chat.message.parts.richtext.wholeMarkdownSelectionText
import kotlinx.coroutines.awaitCancellation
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
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class MessageSelectionBoundaryTest {
    @get:Rule val compose = createComposeRule()

    private val paragraphs = listOf("Alpha", "Bravo", "Charlie", "Delta", "Echo", "Foxtrot").map { "$it continues." }
    private val markdown = paragraphs.joinToString("\n\n")
    private val message = reply("reply", markdown)

    @Test
    fun officialContainerSelectsAcrossSeparateTextNodes() {
        val selection = SelectionState()
        compose.setContent {
            SelectionContainer(state = selection) { Column { paragraphs.forEach { BasicText(it) } } }
        }
        assertCrossParagraphSelection(selection)
    }

    @Test
    fun unslicedChatMarkdownSelectsInPlaceAndKeepsNeighbouringMessageOut() {
        val state = MessageInteractionState()
        compose.setContent {
            SelectionFixture(state, LazyListState()) {
                Column {
                    ReplyBody(message, null)
                    ReplyBody(reply("next", "Neighbouring text."), null)
                }
            }
        }
        compose.runOnIdle { assertTrue(state.selection.getSelectableTexts().isEmpty()) }
        openSelection(state, message, message.id)
        assertCrossParagraphSelection(state.selection)
    }

    @Test
    fun restoredLazyRowsShareOriginalSelectionAndKeepTheReadingPosition() {
        val state = MessageInteractionState()
        val artifact = parseToArtifactCached(markdown, latex = false)
        val paragraphIndices = artifact.blocks.indices.filter { artifact.blocks[it] is DocumentBlock.Paragraph }
        val saved = SavedBodyBlock(0, paragraphIndices[2], 0, 400, 1f, 2f)
        val rows = RestoredBodyPages(saved, artifact.blocks.size, artifact.blockPrefixChars, artifact).slices()
        val list = LazyListState()
        var toolbarData: TextContextMenuDataProvider? = null
        val platform = object : TextContextMenuProvider {
            override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
                toolbarData = dataProvider
                awaitCancellation()
            }
        }
        compose.setContent {
            CompositionLocalProvider(LocalTextContextMenuToolbarProvider provides platform) {
                SelectionFixture(state, list) {
                    LazyColumn(state = list) {
                        items(rows, key = { it.key(message.id) }) { ReplyBody(message, it) }
                        item { ReplyBody(reply("next", "Neighbouring text."), null) }
                    }
                }
            }
        }
        val before = compose.runOnIdle { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }
        val tap = compose.onNodeWithText(paragraphs[2]).fetchSemanticsNode().positionInWindow + Offset(6f, 8f)
        openSelection(state, message, rows.single { it.restore == saved }.key(message.id), tap)
        compose.runOnIdle {
            assertEquals("Charlie", state.selection.selectedTexts.joinToString("") { it.text })
            assertEquals(before, list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset)
            val keys = checkNotNull(toolbarData) { "Selection did not call the original text toolbar provider" }
                .data().components.map { it.key }
            assertTrue(TextContextMenuKeys.CopyKey in keys)
            assertTrue(TextContextMenuKeys.SelectAllKey in keys)
        }
        assertCrossParagraphSelection(state.selection)
    }

    @Test
    fun nativeSelectAllCopiesUncomposedParagraphsWithoutExpandingTheLazyList() {
        val all = (1..60).map { "Text part $it" }
        val text = all.joinToString("\n\n")
        val reply = reply("long", text)
        val artifact = parseToArtifactCached(text, latex = false)
        val rows = artifact.blocks.indices.map { ReadBodySlice(ReadSlice.Body, 0, it..it, artifact = artifact) }
        val list = LazyListState()
        val state = MessageInteractionState()
        lateinit var clipboard: Clipboard
        var copied = ""
        compose.setContent {
            val original = LocalClipboard.current
            val recording = remember(original) { object : Clipboard by original {
                override suspend fun setClipEntry(clipEntry: ClipEntry?) {
                    copied = clipEntry?.clipData?.getItemAt(0)?.text.toString()
                }
            } }
            CompositionLocalProvider(LocalClipboard provides recording) {
                val adapter = remember(recording, state) { NativeMessageSelectionAdapter(recording, null, null, state, "Select all") }
                SideEffect { clipboard = adapter.clipboard }
                SelectionFixture(state, list) {
                    LazyColumn(Modifier.height(240.dp), state = list) {
                        items(rows, key = { it.key(reply.id) }) { ReplyBody(reply, it) }
                    }
                }
            }
        }
        openSelection(state, reply, rows.first().key(reply.id))
        compose.runOnIdle {
            val owner = state.active as MessageInteraction.Selecting
            val entries = adaptSelectAll(TextContextMenuData.Empty, whole = false, label = "Select all") {
                owner.selectAll(state.selection)
            }.components
            val action = entries.single() as TextContextMenuItem
            assertEquals(TextContextMenuKeys.SelectAllKey, action.key)
            action.onClick(object : TextContextMenuSession { override fun close() = Unit })
            assertTrue(state.selection.selectedTexts.size < all.size)
        }
        runBlocking { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("selection", "visible paragraphs"))) }
        assertEquals(all.joinToString("\n"), copied)

        compose.runOnIdle { state.selection.select(TextRange(0, 4)) }
        runBlocking { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("selection", "Text"))) }
        assertEquals("Text", copied)
    }

    @Test
    fun fullMarkdownCopyIncludesCodeTableAndFormulaWithoutDialogRendering() = runBlocking {
        val code = (1..65).joinToString("\n") { "code line $it" }
        val body = MessageSelectionBody(
            parts = listOf(
                "Opening.\n\n~~~text\n$code\n~~~",
                "| Column | Value |\n| --- | --- |\n| Table cell | Data |\n\nClosing \$a+b\$.",
            ),
            markdownEnabled = true,
            latexEnabled = true,
        )
        val full = wholeMarkdownSelectionText(body)
        assertTrue(full.startsWith("Opening.\n"))
        assertTrue(code in full)
        assertEquals(1, Regex("Table cell").findAll(full).count())
        assertTrue(full.endsWith("Closing \$a+b\$."))
    }

    @Test
    fun partialSelectionRetainsInlineAndBlockFormulaText() {
        val selection = SelectionState()
        val artifact = parseToArtifactCached("Left \$a+b\$ Right\n\n\$\$c+d\$\$\n\nAfter\n\nUnselected tail.", latex = true)
        compose.setContent {
            MioTheme {
                SelectionContainer(state = selection) {
                    Column {
                        artifact.blocks.forEach {
                            com.mine.mio.core.contentui.render.MarkdownDocumentBlock(it, hazeState = null, htmlEnabled = false)
                        }
                    }
                }
            }
        }
        compose.waitUntil(10000) { compose.runOnIdle {
            selection.getSelectableTexts().any { "\$a+b\$" in it.text }
        } }
        compose.runOnIdle {
            val registered = selection.getSelectableTexts()
            val tail = registered.last()
            assertTrue(tail.text.contains("Unselected tail"))
            selection.select(TextRange(0, registered.sumOf { it.length } - tail.length))
            val copied = selection.selectedTexts.joinToString("\n") { it.text }
            assertTrue("Inline formula missing from partial selection: [$copied]", "\$a+b\$" in copied)
            assertTrue("Block formula missing from partial selection: [$copied]", "\$\$c+d\$\$" in copied)
            assertTrue("Unselected tail must stay excluded: [$copied]", "Unselected tail" !in copied)
        }
    }

    @Test fun selectingSecondRepeatedInlineFormulaExcludesItsNeighbours() {
        val selection = showFormulaSelection("Left ${'$'}a+b${'$'} middle ${'$'}a+b${'$'} Right\n\nUnselected tail.")
        compose.runOnIdle {
            val paragraph = selection.getSelectableTexts().first().text
            val formula = "${'$'}a+b${'$'}"
            val start = paragraph.lastIndexOf(formula)
            assertTrue("Both repeated formula alternates must really be registered", start > paragraph.indexOf(formula))
            selection.select(TextRange(start, start + formula.length))
            assertEquals(formula, selection.selectedTexts.joinToString("") { it.text })
        }
    }

    @Test fun partialRangeAcrossConsecutiveBlockFormulasPreservesOrder() {
        val selection = showFormulaSelection("Before\n\n${'$'}${'$'}a+b${'$'}${'$'}\n\n${'$'}${'$'}c+d${'$'}${'$'}\n\nAfter")
        compose.runOnIdle {
            val texts = selection.getSelectableTexts()
            assertEquals("Both formula blocks and both neighbours must register", 4, texts.size)
            assertEquals("Before", texts.first().text)
            assertEquals("After", texts.last().text)
            selection.select(TextRange(texts.first().length, texts.sumOf { it.length } - texts.last().length))
            // A boundary range may include an empty slice of Before; it must include no neighbour text.
            assertEquals(listOf("${'$'}${'$'}a+b${'$'}${'$'}", "${'$'}${'$'}c+d${'$'}${'$'}"),
                selection.selectedTexts.filter { it.isNotEmpty() }.map { it.text })
        }
    }

    private fun showFormulaSelection(source: String): SelectionState {
        val selection = SelectionState()
        val artifact = parseToArtifactCached(source, latex = true)
        compose.setContent {
            MioTheme {
                SelectionContainer(state = selection) {
                    Column(Modifier.width(260.dp)) {
                        artifact.blocks.forEach {
                            com.mine.mio.core.contentui.render.MarkdownDocumentBlock(it, hazeState = null, htmlEnabled = false)
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.waitUntil(10000) { compose.runOnIdle {
            val actual = selection.getSelectableTexts().joinToString("\n") { it.text }
            val formulas = artifact.formulas.map { "\$$it\$" }
            formulas.all { it in actual }
        } }
        return selection
    }

    private fun assertCrossParagraphSelection(selection: SelectionState) {
        compose.runOnIdle {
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
    }

    private fun openSelection(state: MessageInteractionState, message: ChatMessage, rowKey: String, point: Offset = Offset.Unspecified) {
        compose.runOnIdle {
            state.open(rowKey, IntOffset.Zero, point)
            state.select(
                state.active as MessageInteraction.Menu, message,
                MessageSelectionBody(messageBodyTextParts(message.parts), true, false),
            )
        }
        compose.mainClock.advanceTimeBy(100)
        compose.runOnIdle {
            val registered = state.selection.getSelectableTexts().map { it.text }
            assertTrue("Active=${state.active}; registered=$registered", state.selection.selectedTexts.isNotEmpty())
        }
    }

    @Composable
    private fun SelectionFixture(state: MessageInteractionState, list: LazyListState, content: @Composable () -> Unit) {
        MioTheme {
            CompositionLocalProvider(LocalMessageInteraction provides state) {
                NativeMessageSelection(state, content)
                InlineSelectionLifecycle(state, list)
            }
        }
    }

    @Composable
    private fun ReplyBody(message: ChatMessage, slice: ReadBodySlice?) {
        CompositionLocalProvider(LocalReadBodySlice provides slice) {
            MessageBubble(
                message = message,
                versions = null,
                onRegenerate = {},
                onSwipeVersion = { _, _ -> },
                onDelete = {},
                onEdit = { _, _ -> },
                config = MessageDisplayConfig(latexEnabled = false, tokenStats = false),
            )
        }
    }

    private fun reply(id: String, text: String) = ChatMessage(id, ChatRole.Assistant, listOf(ChatMessagePart.Text(text)))
}
