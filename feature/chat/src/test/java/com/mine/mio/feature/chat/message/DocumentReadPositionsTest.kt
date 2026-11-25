package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.chat.message.document.ChatDocumentCompiler
import com.mine.mio.feature.chat.message.document.CompletionMode
import com.mine.mio.feature.chat.message.document.DisplayOptions
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.EndpointAffinity
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceSpan
import com.mine.mio.feature.chat.message.document.SourceStamp
import com.mine.mio.feature.chat.message.presentation.ChatRow
import com.mine.mio.feature.chat.message.presentation.GroupDecoration
import com.mine.mio.feature.chat.message.presentation.ReadAnchor
import com.mine.mio.feature.chat.message.presentation.RowContentType
import com.mine.mio.feature.chat.message.presentation.RowKey
import com.mine.mio.feature.chat.message.presentation.RowPayload
import com.mine.mio.feature.chat.message.presentation.SurfaceRole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DocumentReadPositionsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun sourcePointResolvesAfterSplitMergeAndHonoursBoundaryAffinity() {
        val anchor = ReadAnchor("doc", PartKey.Body(0), "old", SourceSpan(70, 70), textPosition = true)
        val split = listOf(row("new-a", 0, 50), row("new-b", 50, 100))
        assertEquals(1, resolveReadRow(anchor, split))
        assertEquals(0, resolveReadRow(anchor, listOf(row("merged", 0, 100))))
        val boundary = anchor.copy(s1Span = SourceSpan(50, 50))
        assertEquals(1, resolveReadRow(boundary, split))
        assertEquals(0, resolveReadRow(boundary.copy(affinity = EndpointAffinity.TRAILING), split))
        val unordered = listOf(row("later", 100, 200), row("earlier", 0, 50))
        assertEquals(0, resolveReadRow(anchor.copy(s1Span = SourceSpan(80, 80)), unordered))
        assertNull(resolveReadRow(anchor.copy(messageId = "other"), split))
        val header = row("process-header", 0, 0).copy(key = RowKey("doc", PartKey.Thinking(0), "process-header"))
        val thought = row("thinking", 0, 100).copy(key = RowKey("doc", PartKey.Thinking(0), "thinking"))
        val opaque = ReadAnchor("doc", PartKey.Thinking(0), "process-header", SourceSpan.EMPTY)
        assertEquals(0, resolveReadRow(opaque, listOf(header, thought)))
        assertEquals(1, resolveReadRow(opaque.copy(textPosition = true), listOf(header, thought)))
    }

    @Test fun captureAndRestoreKeepTheSameSourceCharacterAcrossWidthAndPrecedingHeightChanges() {
        val text = (1..100).joinToString(" ") { "word$it" }
        val doc = ChatDocumentCompiler().compile(DocumentId("s", "doc", PartKey.Body(0)),
            SourceStamp(1, 1, CompletionMode.TERMINAL), DisplayOptions(), text)
        assertEquals(text.length, doc.sourceMap.s2ToS3.toLength)
        val row = row("body", 0, text.length).copy(payload = RowPayload.DocumentBlockPayload(doc.blocks.single(), doc.formulas, text, doc))
        val rows = listOf(row)
        val positions = DocumentReadPositions()
        val list = LazyListState(firstVisibleItemIndex = 0, firstVisibleItemScrollOffset = 100)
        var width by mutableStateOf(240)
        var preceding by mutableStateOf(12)
        var result: TextLayoutResult? = null
        var textCoordinates: LayoutCoordinates? = null
        lateinit var scope: CoroutineScope
        compose.setContent {
            scope = rememberCoroutineScope()
            MioTheme {
                CompositionLocalProvider(LocalDocumentReadPositions provides positions, LocalDocumentReadRowKey provides row.key) {
                    LazyColumn(Modifier.width(width.dp).height(180.dp).onPlaced { positions.viewport = it }, state = list) {
                        items(rows, key = { it.key.toString() }) { current ->
                            val read = requireNotNull(rememberDocumentReadText(CanonicalSelectionDocument(doc, 37), SourceSpan(37, 37 + text.length)))
                            Column(Modifier.onGloballyPositioned { positions.placeRow(current, it) }) {
                                Spacer(Modifier.height(preceding.dp))
                                Text(text, fontSize = 16.sp, lineHeight = 20.sp,
                                    modifier = read.modifier.onGloballyPositioned { textCoordinates = it },
                                    onTextLayout = { result = it; read.onTextLayout(it) })
                            }
                        }
                    }
                }
            }
        }
        lateinit var anchor: ReadAnchor
        compose.runOnIdle {
            assertTrue("Fixture needs real multiline typography, result=${result?.size} lines=${result?.lineCount}", result!!.lineCount > 10)
            assertTrue("Real content must exceed the viewport", result!!.size.height > positions.viewport!!.size.height)
            assertEquals("initial offset, result=${result?.size} lines=${result?.lineCount}", 100, list.firstVisibleItemScrollOffset)
            anchor = requireNotNull(positions.capture(rows, list)?.readAnchor)
            val expectedLine = result!!.getLineForVerticalPosition(88f)
            assertEquals(result!!.getLineStart(expectedLine), anchor.s1Span.start)
            assertTrue(anchor.s1Span.start > 0)
            assertTrue(anchor.textPosition)
            val innerLease = Any()
            positions.beginInnerRestore(row.key, innerLease)
            assertNull(positions.capture(rows, list))
            assertNull(positions.offsetFor(anchor, row))
            assertNotNull(positions.rawOffsetFor(anchor, row.key))
            positions.endInnerRestore(row.key, Any())
            assertNull("An old inner owner cannot release the current restore", positions.offsetFor(anchor, row))
            positions.endInnerRestore(row.key, innerLease)
            assertNotNull(positions.offsetFor(anchor, row))
            width = 120; preceding = 64
        }
        compose.runOnIdle {
            val internalOffset = requireNotNull(positions.offsetFor(anchor, row))
            val expectedLine = result!!.getLineForOffset(anchor.s1Span.start)
            assertEquals(64 + result!!.getLineTop(expectedLine).roundToInt(), internalOffset)
            val index = requireNotNull(resolveReadRow(anchor, rows))
            scope.launch { list.scrollToItem(index, list.layoutInfo.beforeContentPadding + internalOffset - anchor.viewportOffsetPx) }
        }
        compose.runOnIdle {
            val line = result!!.getLineForOffset(anchor.s1Span.start)
            val top = positions.viewport!!.localPositionOf(textCoordinates!!, Offset.Zero).y + result!!.getLineTop(line)
            assertEquals("Same source character remains on its previous viewport line", anchor.viewportOffsetPx.toFloat(), top, 1f)
        }
    }

    private fun row(slot: String, start: Int, end: Int) = ChatRow(RowKey("doc", PartKey.Body(0), slot),
        RowContentType.PARAGRAPH, 1, SourceSpan(start, end),
        GroupDecoration("doc", SurfaceRole.ASSISTANT_BODY, 0, true, true), RowPayload.PlainTextPayload(""))
}
