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
class TableModel(val cells: List<Cell>, val columnCount: Int)

private fun alignOf(kind: TextAlignKind?): TextAlign = when (kind) {
    TextAlignKind.CENTER -> TextAlign.Center
    TextAlignKind.END -> TextAlign.Right
    else -> TextAlign.Left
}

internal fun buildTableModel(table: DocumentBlock.Table): TableModel? {
    val rows = table.rows
    if (rows.isEmpty()) return null
    val columnCount = rows.maxOfOrNull { it.cells.size } ?: 0
    if (columnCount == 0) return null

    val cells = ArrayList<Cell>(rows.size * columnCount)
    for (row in rows) {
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
    return TableModel(cells, columnCount)
}

// Markdown 表格（GFM pipe table / HTML table）：shapes.small 圆角 + outlineVariant 边框、无内部网格线。
// 两阶段测量：先按内容量自然列宽（窄表均分填满视口、宽表横向滚动）→ 固定列宽重测拉齐行高；阶段一须按无界宽度量（单元格 fillMaxWidth 依赖）。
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
private fun TableLayout(
    model: TableModel,
    htmlEnabled: Boolean,
    modifier: Modifier,
) {
    val cells = model.cells
    val columnCount = model.columnCount
    SubcomposeLayout(modifier) { constraints ->
        val infinity = Constraints.Infinity
        val unbounded = Constraints(0, infinity, 0, infinity)
        val minW = MinCellWidth.roundToPx()
        val rowCount = cells.size / columnCount

        val colW = IntArray(columnCount) { minW }
        for (i in cells.indices) {
            val p = subcompose("m1_$i") { DisableSelection { MarkdownTableCell(cells[i], htmlEnabled) } }
                .first().measure(unbounded)
            val column = i % columnCount
            colW[column] = max(colW[column], p.width)
        }
        var tableW = colW.sum()

        val vp = constraints.minWidth
        if (tableW < vp) {
            val extra = vp - tableW
            val perCol = extra / columnCount
            val rem = extra % columnCount
            for (c in 0 until columnCount) colW[c] += perCol + (if (c < rem) 1 else 0)
            tableW = vp
        }

        val placeables = ArrayList<Placeable>(cells.size)
        val rowHeights = IntArray(rowCount)
        for (i in cells.indices) {
            val cw = colW[i % columnCount]
            val cell = subcompose("m2_$i") { MarkdownTableCell(cells[i], htmlEnabled) }
                .first().measure(Constraints(0, cw, 0, infinity))
            placeables.add(cell)
            val row = i / columnCount
            rowHeights[row] = max(rowHeights[row], cell.height)
        }
        val totalH = rowHeights.sum()

        layout(tableW, totalH) {
            var y = 0
            for (r in 0 until rowCount) {
                var x = 0
                for (c in 0 until columnCount) {
                    placeables[r * columnCount + c].place(x, y)
                    x += colW[c]
                }
                y += rowHeights[r]
            }
        }
    }
}

@Composable
private fun MarkdownTableCell(cell: Cell, htmlEnabled: Boolean) {
    val style = if (cell.isHeader) {
        LocalTextStyle.current.copy(fontWeight = FontWeight.SemiBold)
    } else {
        LocalTextStyle.current
    }
    ProvideTextStyle(style) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CellPaddingHorizontal, vertical = CellPaddingVertical),
        ) {
            InlineParagraphBlock(
                nodes = cell.inlines,
                modifier = Modifier.fillMaxWidth(),
                textAlign = cell.align,
                htmlEnabled = htmlEnabled,
            )
        }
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
