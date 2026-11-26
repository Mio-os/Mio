package com.mine.mio.core.contentui.render

import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.TableCellModel
import com.mine.mio.core.contentui.document.TableRowModel
import com.mine.mio.core.contentui.document.TextAlignKind
import kotlin.math.max

// 表格单元格私有尺寸（集中声明，见 design/claude/ui-rules.md §3.7）
private val CellPaddingHorizontal = 8.dp
private val CellPaddingVertical = 6.dp
private val MinCellWidth = 56.dp

// 表格单元格：是否表头 + AST 行内节点 + 对齐。
data class Cell(val isHeader: Boolean, val inlines: List<InlineNode>, val align: TextAlign)

// 表格模型：按「每行固定 columnCount 格」展平。
class TableModel(val cells: List<Cell>, val columnCount: Int, internal val sourceRows: List<TableRowModel> = emptyList(),
    internal val sourceAlignments: List<TextAlignKind?> = emptyList()) {
    internal val hasInlineMath = cells.any { hasInlineMath(it.inlines) }
}

private fun alignOf(kind: TextAlignKind?): TextAlign = when (kind) {
    TextAlignKind.CENTER -> TextAlign.Center
    TextAlignKind.END -> TextAlign.Right
    else -> TextAlign.Left
}

internal fun buildTableModel(table: DocumentBlock.Table, previous: TableModel? = null): TableModel? {
    val rows = table.rows
    if (rows.isEmpty()) return null
    val columnCount = rows.maxOfOrNull { it.cells.size } ?: 0
    if (columnCount == 0) return null

    val cells = ArrayList<Cell>(rows.size * columnCount)
    for ((rowIndex, row) in rows.withIndex()) {
        if (previous?.columnCount == columnCount && previous.sourceAlignments == table.alignments &&
            previous.sourceRows.getOrNull(rowIndex)?.let { it === row || it == row } == true) {
            cells.addAll(previous.cells.subList(rowIndex * columnCount, (rowIndex + 1) * columnCount))
            continue
        }
        repeat(columnCount) { c ->
            val cell = row.cells.getOrNull(c)
            val align = alignOf(cell?.align ?: table.alignments.getOrNull(c))
            cells += Cell(
                isHeader = cell?.isHeader ?: row.isHeader,
                inlines = cell?.inlines.orEmpty(),
                align = align,
            )
        }
    }
    return TableModel(cells, columnCount, rows, table.alignments)
}

// Markdown 表格（GFM pipe table / HTML table）：shapes.small 圆角 + outlineVariant 边框、无内部网格线。
// 后台按单元格缓存文本及几何；统一列宽和总行高保留，前台只组合宿主视口内的行。
@Composable
fun MarkdownTable(
    table: DocumentBlock.Table,
    modifier: Modifier = Modifier,
    precomputedModel: TableModel? = null,
    htmlEnabled: Boolean = false,
) {
    val model = precomputedModel ?: remember(table) { buildTableModel(table) } ?: return
    val shape = MaterialTheme.shapes.small
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
    ) {
        TableLayout(model, htmlEnabled, Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()))
    }
}

@Composable
private fun TableLayout(model: TableModel, htmlEnabled: Boolean, modifier: Modifier) {
    val paragraph = paragraphEnvironment(htmlEnabled)
    val measurer = androidx.compose.ui.text.rememberTextMeasurer(cacheSize = 128)
    val density = androidx.compose.ui.platform.LocalDensity.current
    val resolver = androidx.compose.ui.platform.LocalFontFamilyResolver.current
    val viewport = LocalContentViewport.current
    var origin by remember { androidx.compose.runtime.mutableStateOf(0f) }
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.onGloballyPositioned { origin = it.positionInWindow().y }) {
        val environment = with(density) { TableEnvironment(paragraph, constraints.minWidth,
            CellPaddingHorizontal.roundToPx(), CellPaddingVertical.roundToPx(), MinCellWidth.roundToPx(),
            density.density, fontScale, resolver, androidx.compose.ui.platform.LocalLayoutDirection.current) }
        val cacheable = LocalCacheableContent.current
        val geometry = androidx.compose.runtime.produceState(TablePreparation.get(model, environment), model, environment, cacheable) {
            value = kotlinx.coroutines.withContext(MarkdownDispatcher) {
                TablePreparation.prepare(model, environment, measurer, cacheable, value)
            }
        }.value
        if (geometry == null) {
            // A cold table reserves its first row while preparation runs off the composition thread.
            androidx.compose.foundation.layout.Spacer(Modifier.fillMaxWidth().height(MinCellWidth))
            return@BoxWithConstraints
        }
        val window = viewport?.bounds?.value
        val rows = if (window == null) 0 until geometry.tops.lastIndex else
            visibleTableRows(geometry.tops, window.top - origin, window.bottom - origin)
        androidx.compose.ui.layout.Layout(content = {
            rows.forEach { row -> androidx.compose.runtime.key(row) {
                for (column in geometry.widths.indices) androidx.compose.runtime.key(column) {
                    PreparedTableCellText(geometry.cells[row * geometry.widths.size + column])
                }
            } }
        }) { measurables, _ ->
            val measured = measurables.mapIndexed { index, cell ->
                val column = index % geometry.widths.size
                cell.measure(Constraints.fixedWidth(geometry.widths[column]))
            }
            layout(geometry.width, geometry.height) {
                measured.forEachIndexed { index, cell ->
                    val row = rows.first + index / geometry.widths.size
                    val column = index % geometry.widths.size
                    var x = 0
                    for (c in 0 until column) x += geometry.widths[c]
                    cell.placeRelativeWithLayer(x, geometry.tops[row])
                }
            }
        }
    }
}

@Composable
private fun PreparedTableCellText(cell: PreparedTableCell) {
    val paragraph = cell.paragraph
    val style = if (paragraph.hasInlineMath) cell.key.textStyle.copy(lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified)
        else cell.key.textStyle
    Box(Modifier.fillMaxWidth().padding(horizontal = CellPaddingHorizontal, vertical = CellPaddingVertical)) {
        StableText(cell.styled, style, Modifier.fillMaxWidth(), textAlign = cell.source.align,
            inlineContent = paragraph.inlineContents)
    }
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun MarkdownTablePreview() {
    MioTheme {
        val table = DocumentBlock.Table(
            blockId = "preview-t",
            alignments = listOf(TextAlignKind.START, TextAlignKind.START),
            rows = listOf(
                TableRowModel(
                    listOf(
                        TableCellModel(listOf(InlineNode.Text("工具")), isHeader = true),
                        TableCellModel(listOf(InlineNode.Text("用途")), isHeader = true),
                    ),
                    isHeader = true,
                ),
                TableRowModel(
                    listOf(
                        TableCellModel(listOf(InlineNode.Text("moegirl_search"))),
                        TableCellModel(listOf(InlineNode.CodeSpan("搜索"), InlineNode.Text("条目"))),
                    ),
                ),
                TableRowModel(
                    listOf(
                        TableCellModel(listOf(InlineNode.Text("moegirl_page"))),
                        TableCellModel(listOf(InlineNode.Text("读页面正文"))),
                    ),
                ),
            ),
        )
        MarkdownTable(table = table)
    }
}
