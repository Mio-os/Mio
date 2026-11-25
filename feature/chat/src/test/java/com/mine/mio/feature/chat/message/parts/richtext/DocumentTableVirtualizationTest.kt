package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.CanonicalSelectionDocument
import com.mine.mio.feature.chat.message.InlineSelectionBody
import com.mine.mio.feature.chat.message.ListAnchor
import com.mine.mio.feature.chat.message.LocalCanonicalSelectionDocument
import com.mine.mio.feature.chat.message.LocalListAnchor
import com.mine.mio.feature.chat.message.LocalDocumentReadAnchor
import com.mine.mio.feature.chat.message.DocumentReadPositions
import com.mine.mio.feature.chat.message.LocalDocumentReadPositions
import com.mine.mio.feature.chat.message.LocalDocumentReadRowKey
import com.mine.mio.feature.chat.message.MessageInteraction
import com.mine.mio.feature.chat.message.MessageInteractionState
import com.mine.mio.feature.chat.message.MessageSelectionBody
import com.mine.mio.feature.chat.message.NativeMessageSelection
import com.mine.mio.feature.chat.message.canonicalSelectedText
import com.mine.mio.feature.chat.message.document.ChatDocument
import com.mine.mio.feature.chat.message.document.ChatDocumentCompiler
import com.mine.mio.feature.chat.message.document.CompletionMode
import com.mine.mio.feature.chat.message.document.DisplayOptions
import com.mine.mio.feature.chat.message.document.DocumentBlock
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceStamp
import com.mine.mio.feature.chat.message.document.SourceSpan
import com.mine.mio.feature.chat.message.document.documentSelectionText
import com.mine.mio.feature.chat.message.presentation.ReadAnchor
import com.mine.mio.feature.chat.message.presentation.ChatRow
import com.mine.mio.feature.chat.message.presentation.RowKey
import com.mine.mio.feature.chat.message.presentation.RowContentType
import com.mine.mio.feature.chat.message.presentation.RowPayload
import com.mine.mio.feature.chat.message.presentation.GroupDecoration
import com.mine.mio.feature.chat.message.presentation.SurfaceRole
import com.mine.mio.feature.chat.message.rememberChildReadingScroll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DocumentTableVirtualizationTest {
    @get:Rule val compose = createComposeRule()
    private val list = LazyListState()
    private val interaction = MessageInteractionState()
    private lateinit var root: RootForTest
    private lateinit var scope: CoroutineScope
    private lateinit var observed: ScrollableState
    private var tableHeight = 0
    private var heightLimit = 0
    private var readingEvents = 0

    @Test fun longTableHasRealHeightBoundGlobalColumnsAndCanonicalSelectionAcrossUncomposedRows() {
        val doc = document(100)
        val canonical = documentSelectionText(doc)
        val table = doc.blocks.single() as DocumentBlock.Table
        val owner = show(doc)
        var firstWidths = emptyList<Int>()
        compose.runOnIdle {
            assertTrue(tableHeight > 0)
            assertTrue("Actual table viewport must remain bounded", tableHeight <= heightLimit)
            val text = textNodes()
            assertTrue("UI must not compose every cell merely to compute widths", text.size < table.rows.size * 2)
            assertFalse(text.any { "COL0_050" in value(it) })
            assertTrue(canonical.contains("COL0_050") && canonical.contains("COL0_099"))
            firstWidths = listOf("COL0_000", "COL1_000").map { prefix -> text.first { value(it).startsWith(prefix) }.size.width }
            interaction.selection.select(TextRange(0, 1))
            scope.launch { list.scrollToItem(table.rows.lastIndex) }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            val text = textNodes()
            val lastWidths = listOf("COL0_099", "COL1_099").map { prefix -> text.first { value(it).startsWith(prefix) }.size.width }
            assertEquals("Late rows must use the same global physical column plan", firstWidths, lastWidths)
            val last = text.first { value(it).startsWith("COL0_099") }
            assertTrue("Scrolling must reveal an actual late row", last.boundsInRoot.height > 0)
            val registered = interaction.selection.getSelectableTexts()
            assertFalse("Middle row must remain absent from native registration", registered.any { "COL0_050" in it.text })
            interaction.selection.select(TextRange(1, registered.sumOf { it.length } - 2))
            assertEquals(canonical.substring(1, canonical.length - 2), canonicalSelectedText(owner, interaction.selection.selectedTexts))
        }
    }

    @Test fun shortTableWrapsItsActualContentInsteadOfReservingTheMaximumHeight() {
        show(document(2))
        compose.runOnIdle {
            assertTrue(tableHeight > 0)
            assertTrue("Short table must retain natural height", tableHeight < heightLimit)
            assertTrue(textNodes().any { value(it).startsWith("COL0_001") })
        }
    }

    @Test fun aColdSourceAnchorMakesItsUncomposedInnerRowAvailableBeforeOuterAlignment() {
        val doc = document(100)
        val table = doc.blocks.single() as DocumentBlock.Table
        val offset = doc.s1Source.indexOf("COL0_099") + 2
        assertTrue(offset > 2)
        show(doc, ReadAnchor(doc.id.messageId, doc.id.partKey, table.blockId, SourceSpan(offset, offset), textPosition = true), useDefaultState = true)
        compose.runOnIdle {
            val text = textNodes()
            assertTrue("Inner row containing the fixed source point must actually be readable",
                text.any { value(it).startsWith("COL0_099") && it.boundsInRoot.height > 0 })
            assertFalse("A cold source restore must not wait forever on the first row", text.any { value(it).startsWith("COL0_000") })
        }
    }

    @Test fun aDeepSourceLineIsCorrectedInsideTheBoundedCellBeforeReleasingOuterAlignment() {
        val source = "<table><tr><td>" + (0..59).joinToString("<br>") { "CELL_LINE_$it" } + "</td></tr></table>"
        val doc = ChatDocumentCompiler.compileCold(DocumentId("test", "table", PartKey.Body(0)),
            SourceStamp(1, 1, CompletionMode.TERMINAL), DisplayOptions(htmlEnabled = true), source)
        val table = doc.blocks.single() as DocumentBlock.Table
        val point = source.indexOf("CELL_LINE_45")
        assertTrue(point > 0)
        val anchor = ReadAnchor("table", PartKey.Body(0), table.blockId, SourceSpan(point, point),
            innerScrollPx = 30, textPosition = true)
        val key = RowKey("table", PartKey.Body(0), table.blockId)
        val row = ChatRow(key, RowContentType.TABLE, 1L, table.s1Span,
            GroupDecoration("table", SurfaceRole.ASSISTANT_BODY, 0, true, true),
            RowPayload.DocumentBlockPayload(table, doc.formulas, source, doc))
        val positions = DocumentReadPositions()
        compose.setContent {
            MioTheme {
                val limit = with(LocalDensity.current) { DocumentTableMaxHeight.roundToPx() }
                val view = LocalView.current as RootForTest
                SideEffect { root = view; heightLimit = limit }
                Box(Modifier.width(320.dp).onPlaced { positions.viewport = it }) {
                    CompositionLocalProvider(LocalDocumentReadPositions provides positions,
                        LocalDocumentReadRowKey provides key, LocalDocumentReadAnchor provides anchor,
                        LocalCanonicalSelectionDocument provides CanonicalSelectionDocument(doc, 0)) {
                        DocumentTableBlock(table, Modifier.onGloballyPositioned { tableHeight = it.size.height; positions.placeRow(row, it) }, list)
                    }
                }
            }
        }
        compose.waitUntil(15_000) { compose.runOnUiThread { positions.offsetFor(anchor, row)?.let { it in 0..heightLimit } == true } }
        compose.runOnIdle {
            assertTrue("The inner list must really move inside its oversized row", list.firstVisibleItemScrollOffset > 0)
            assertTrue(tableHeight <= heightLimit)
            assertTrue("Natural cell must actually exceed the viewport", textNodes().any { it.size.height > heightLimit })
        }
    }

    @Test fun onlyConsumedChildUserInputOwnsReadingWhileProgrammaticRelocationDoesNot() {
        val doc = document(100)
        val table = doc.blocks.single() as DocumentBlock.Table
        show(doc)
        compose.runOnIdle { scope.launch { list.scrollToItem(2) } }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(0, readingEvents)
            scope.launch { observed.scroll(MutatePriority.UserInput) { scrollBy(180f) } }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals("Real child consumption must enter the existing reading owner", 1, readingEvents)
            assertTrue(list.firstVisibleItemIndex > 2 || list.firstVisibleItemScrollOffset > 0)
            scope.launch { list.scrollToItem(table.rows.lastIndex) }
        }
        compose.waitForIdle()
        compose.runOnIdle { scope.launch { observed.scroll(MutatePriority.UserInput) { scrollBy(100_000f) } } }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("Unconsumed edge input is not a child movement", 1, readingEvents) }
    }

    private fun show(doc: ChatDocument, target: ReadAnchor? = null, useDefaultState: Boolean = false): MessageInteraction.Selecting {
        val canonical = documentSelectionText(doc)
        interaction.open("table", IntOffset.Zero, Offset.Unspecified)
        interaction.select(interaction.active as MessageInteraction.Menu,
            ChatMessage("table", ChatRole.Assistant, listOf(ChatMessagePart.Text(doc.s1Source))),
            MessageSelectionBody(listOf(doc.s1Source), true, true, false, canonical))
        val owner = interaction.active as MessageInteraction.Selecting
        val table = doc.blocks.single() as DocumentBlock.Table
        val anchor = ListAnchor(onRead = { readingEvents++ })
        compose.setContent {
            MioTheme {
                val view = LocalView.current as RootForTest
                val limit = with(LocalDensity.current) { DocumentTableMaxHeight.roundToPx() }
                scope = rememberCoroutineScope()
                CompositionLocalProvider(LocalListAnchor provides anchor, LocalDocumentReadAnchor provides target) {
                    observed = rememberChildReadingScroll(list)
                    SideEffect { root = view; heightLimit = limit }
                    NativeMessageSelection(interaction) {
                        InlineSelectionBody(owner, "table") {
                            CompositionLocalProvider(LocalCanonicalSelectionDocument provides CanonicalSelectionDocument(doc, 0)) {
                                DocumentTableBlock(table, Modifier.onGloballyPositioned { tableHeight = it.size.height }, if (useDefaultState) null else list)
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        return owner
    }

    private fun textNodes(): List<SemanticsNode> = flatten(root.semanticsOwner.unmergedRootSemanticsNode)
        .filter { node -> generateSequence(node.layoutInfo) { it.parentInfo }.all { it.isPlaced } && value(node).isNotEmpty() }.toList()
    private fun flatten(node: SemanticsNode): Sequence<SemanticsNode> = sequenceOf(node) + node.children.asSequence().flatMap(::flatten)
    private fun value(node: SemanticsNode) = node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty()
    private fun document(count: Int): ChatDocument {
        val source = "| H0 | H1 |\n| --- | --- |\n" + (0 until count).joinToString("\n") { row ->
            val id = row.toString().padStart(3, '0')
            val suffix = if (row == count - 1) " longest_column_word".repeat(8) else " text"
            "| COL0_$id | COL1_$id$suffix |"
        }
        return ChatDocumentCompiler.compileCold(DocumentId("test", "table", PartKey.Body(0)),
            SourceStamp(1, 1, CompletionMode.TERMINAL), DisplayOptions(), source)
    }
}
