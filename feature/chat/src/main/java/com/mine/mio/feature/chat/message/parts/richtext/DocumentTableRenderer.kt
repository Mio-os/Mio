package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.scrollableArea
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.mine.mio.core.renderengine.latex.LocalLatexMeasurer
import com.mine.mio.core.renderengine.latex.rememberLatexInlineMeasurer
import com.mine.mio.feature.chat.message.NativeListRelocation
import com.mine.mio.feature.chat.message.CanonicalSelectionDocument
import com.mine.mio.feature.chat.message.LocalCanonicalSelectionDocument
import com.mine.mio.feature.chat.message.LocalDocumentReadAnchor
import com.mine.mio.feature.chat.message.LocalDocumentReadViewport
import com.mine.mio.feature.chat.message.LocalDocumentReadVisibility
import com.mine.mio.feature.chat.message.inlineSpan
import com.mine.mio.feature.chat.message.document.DocumentBlock
import com.mine.mio.feature.chat.message.document.TableCellModel
import com.mine.mio.feature.chat.message.document.TableRowModel
import com.mine.mio.feature.chat.message.document.SourceSpan
import com.mine.mio.feature.chat.message.presentation.ReadAnchor
import com.mine.mio.feature.chat.message.rememberChildReadingScroll
import kotlin.math.max

private val DocCellPaddingH = 8.dp
private val DocCellPaddingV = 6.dp
private val DocMinCellWidth = 56.dp
internal val DocumentTableMaxHeight = 320.dp

// One global column plan and horizontal scroll; only viewport rows create cell UI.
@Composable
internal fun DocumentTableBlock(
    table: DocumentBlock.Table,
    modifier: Modifier = Modifier,
    state: LazyListState? = null,
) {
    if (table.rows.isEmpty() || table.rows.none { it.cells.isNotEmpty() }) return
    val source = LocalCanonicalSelectionDocument.current
    val anchor = LocalDocumentReadAnchor.current
    val targetRow = tableAnchorRow(table, source, anchor)
    val list = state ?: rememberLazyListState(initialFirstVisibleItemIndex = targetRow ?: 0)
    RestoreInnerSourcePosition(list, targetRow, anchor)
    var viewport by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val clip = remember { { viewport } }
    val latex = LocalLatexMeasurer.current ?: rememberLatexInlineMeasurer()
    CompositionLocalProvider(LocalLatexMeasurer provides latex, LocalDocumentReadViewport provides clip) {
        val context = rememberDocumentInlineContext()
        val textMeasurer = rememberTextMeasurer(cacheSize = 128)
        val density = LocalDensity.current
        val natural = remember(table, context, textMeasurer, density) {
            naturalColumnWidths(table, context, textMeasurer,
                with(density) { DocMinCellWidth.roundToPx() }, with(density) { DocCellPaddingH.roundToPx() } * 2)
        }
        val shape = MaterialTheme.shapes.small
        BoxWithConstraints(modifier.fillMaxWidth().clip(shape).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)) {
            val widths = distributeTableColumns(natural, with(density) { maxWidth.roundToPx() })
            val horizontal = rememberScrollState()
            val horizontalInput = rememberChildReadingScroll(horizontal)
            val verticalInput = rememberChildReadingScroll(list)
            LazyColumn(
                state = list,
                userScrollEnabled = false,
                overscrollEffect = null,
                modifier = Modifier
                    .scrollableArea(horizontalInput, Orientation.Horizontal, bringIntoViewSpec = NativeListRelocation)
                    .horizontalScroll(horizontal, enabled = false, overscrollEffect = null)
                    .width(with(density) { widths.sum().toDp() })
                    .heightIn(max = DocumentTableMaxHeight)
                    .onPlaced { viewport = it }
                    .scrollableArea(verticalInput, Orientation.Vertical, bringIntoViewSpec = NativeListRelocation),
            ) {
                itemsIndexed(table.rows, key = { index, _ -> "${table.blockId}:$index" }) { index, row ->
                    val visible = remember(list, index) { { list.layoutInfo.visibleItemsInfo.any { it.index == index } } }
                    CompositionLocalProvider(LocalDocumentReadVisibility provides visible) { DocumentTableRow(row, widths) }
                }
            }
        }
    }
}

private fun tableAnchorRow(table: DocumentBlock.Table, source: CanonicalSelectionDocument?, anchor: ReadAnchor?): Int? {
    if (source == null || anchor == null || !anchor.textPosition || source.document.id.messageId != anchor.messageId ||
        source.document.id.partKey != anchor.partKey || anchor.s1Span.start !in table.s1Span.start..table.s1Span.end) return null
    val mapped = source.document.sourceMap.s1ToS3(SourceSpan(anchor.s1Span.start, anchor.s1Span.start), anchor.affinity).span.start + source.baseOffset
    return table.rows.indexOfFirst { row -> row.cells.any { cell -> source.inlineSpan(cell.inlines)?.let { mapped in it.start..it.end } == true } }
        .takeIf { it >= 0 }
}

private fun naturalColumnWidths(
    table: DocumentBlock.Table,
    context: DocumentInlineContext,
    measurer: TextMeasurer,
    minWidth: Int,
    padding: Int,
): IntArray {
    val count = table.rows.maxOf { it.cells.size }
    val widths = IntArray(count) { minWidth }
    for (row in table.rows) for ((column, cell) in row.cells.withIndex()) {
        val style = if (cell.isHeader) context.textStyle.copy(fontWeight = FontWeight.SemiBold) else context.textStyle
        val paragraph = context.paragraph(cell.inlines, style)
        val placeholders = paragraph.text.getStringAnnotations(0, paragraph.text.length).mapNotNull { annotation ->
            paragraph.inlineContents[annotation.item]?.let { AnnotatedString.Range(it.placeholder, annotation.start, annotation.end) }
        }
        val width = measurer.measure(paragraph.text, style = style, softWrap = false, placeholders = placeholders).size.width
        widths[column] = max(widths[column], width + padding)
    }
    return widths
}

private fun distributeTableColumns(natural: IntArray, viewport: Int): IntArray {
    val widths = natural.copyOf()
    val extra = (viewport - widths.sum()).coerceAtLeast(0)
    for (column in widths.indices) widths[column] += extra / widths.size + if (column < extra % widths.size) 1 else 0
    return widths
}

@Composable
private fun DocumentTableRow(row: TableRowModel, widths: IntArray) {
    Layout(content = {
        for (column in widths.indices) {
            DocumentTableCell(row.cells.getOrNull(column) ?: TableCellModel(emptyList(), isHeader = row.isHeader))
        }
    }) { cells, _ ->
        val measured = cells.mapIndexed { column, cell -> cell.measure(Constraints.fixedWidth(widths[column])) }
        layout(widths.sum(), measured.maxOfOrNull { it.height } ?: 0) {
            var left = 0
            measured.forEachIndexed { column, cell -> cell.placeRelative(left, 0); left += widths[column] }
        }
    }
}

@Composable
private fun DocumentTableCell(cell: TableCellModel) {
    val style = rememberDocumentInlineContext().textStyle.let { if (cell.isHeader) it.copy(fontWeight = FontWeight.SemiBold) else it }
    ProvideTextStyle(style) {
        Box(Modifier.fillMaxWidth().padding(horizontal = DocCellPaddingH, vertical = DocCellPaddingV)) {
            DocumentInlineText(cell.inlines, textAlign = cell.align.toComposeTextAlign(), modifier = Modifier.fillMaxWidth())
        }
    }
}
