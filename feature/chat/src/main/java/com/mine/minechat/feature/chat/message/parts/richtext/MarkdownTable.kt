package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import kotlin.math.max

// 表格单元格私有尺寸（集中声明，见 design/claude/ui-rules.md §3.7）
private val CellPaddingHorizontal = 8.dp
private val CellPaddingVertical = 6.dp
private val MinCellWidth = 56.dp

// 表格单元格：是否表头 + 行内节点（复用 Paragraph 行内渲染）+ 对齐。
internal data class Cell(val isHeader: Boolean, val nodes: List<Node>, val align: TextAlign)

// 表格模型：DOM 只读展平一次（cells 按「每行固定 columnCount 格」扁平化）。
internal class TableModel(val cells: List<Cell>, val columnCount: Int)

// 从 th/td 的 align 属性映射到 TextAlign，默认左对齐。
private fun alignOf(cell: Element?): TextAlign = when (cell?.attr("align")?.lowercase()) {
    "center" -> TextAlign.Center
    "right" -> TextAlign.Right
    else -> TextAlign.Left
}

// 展平 DOM → TableModel：jsoup CSS 查询只在元素换身份时跑一次（remember 键 = element）。
internal fun buildTableModel(element: Element): TableModel? {
    val trs = element.select("tr").toList()
    if (trs.isEmpty()) return null
    val headerCells = trs.first().select("th").toList()
    val hasHeader = headerCells.isNotEmpty()
    val dataTrs = if (hasHeader) trs.drop(1) else trs
    val columnCount = if (hasHeader) headerCells.size else dataTrs.firstOrNull()?.select("td")?.size ?: 0
    if (columnCount == 0) return null

    val cells = buildList {
        if (hasHeader) {
            repeat(columnCount) { c ->
                val cell = headerCells.getOrNull(c)
                add(Cell(isHeader = true, nodes = cell?.childNodes() ?: emptyList(), align = alignOf(cell)))
            }
        }
        dataTrs.forEach { tr ->
            val tds = tr.select("td").toList()
            repeat(columnCount) { c ->
                val cell = tds.getOrNull(c)
                add(Cell(isHeader = false, nodes = cell?.childNodes() ?: emptyList(), align = alignOf(cell)))
            }
        }
    }
    return TableModel(cells, columnCount)
}

// Markdown 表格（GFM pipe table）：shapes.small 圆角 + outlineVariant 边框、无内部网格线；单元格文本走 Paragraph。
// 两阶段测量：先按内容量自然列宽（窄表均分填满视口、宽表横向滚动）→ 固定列宽重测拉齐行高；阶段一须按无界宽度量（单元格 fillMaxWidth 依赖）。
@Composable
internal fun MarkdownTable(element: Element, formulas: List<String>, modifier: Modifier = Modifier) {
    val tables = LocalMarkdownArtifact.current?.tables
    val model = if (tables != null && tables.containsKey(element)) tables[element]
        else remember(element) { buildTableModel(element) }
    if (model == null) return
    val shape = MaterialTheme.shapes.small
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
    ) {
        val viewport = if (maxWidth == Dp.Infinity) null else maxWidth
        Box(modifier = Modifier.horizontalScroll(rememberScrollState())) {
            TableLayout(model = model, formulas = formulas, viewport = viewport)
        }
    }
}

@Composable
private fun TableLayout(
    model: TableModel,
    formulas: List<String>,
    viewport: Dp?,
) {
    val cells = model.cells
    val columnCount = model.columnCount
    SubcomposeLayout { constraints ->
        val infinity = Constraints.Infinity
        val unbounded = Constraints(0, infinity, 0, infinity)
        val minW = MinCellWidth.roundToPx()
        val rowCount = cells.size / columnCount

        // 阶段1：按内容量自然列宽（每列各格最大宽，clamp 最小宽）。
        // 阶段一/二必须是两个槽位（同一 Measurable 不得 measure 两次）；第二遍的组合成本由组合外 RichInlineCache 吸收。
        val natural = IntArray(columnCount) { 0 }
        for (i in cells.indices) {
            val p = subcompose("m1_$i") { DisableSelection { MarkdownTableCell(cells[i], formulas) } }
                .first().measure(unbounded)
            natural[i % columnCount] = max(natural[i % columnCount], p.width)
        }
        val colW = IntArray(columnCount) { c -> max(natural[c], minW) }
        var tableW = colW.sum()

        // 窄表：均分剩余空间填满视口
        val vp = viewport?.roundToPx()
        if (vp != null && tableW < vp) {
            val extra = vp - tableW
            val perCol = extra / columnCount
            val rem = extra % columnCount
            for (c in 0 until columnCount) colW[c] += perCol + (if (c < rem) 1 else 0)
            tableW = vp
        }

        // 阶段2：固定列宽重测（另一槽位），得每格高 → 行高取同行最大，拉齐等高
        val placeables = ArrayList<Placeable>(cells.size)
        for (i in cells.indices) {
            val cw = colW[i % columnCount]
            placeables.add(
                subcompose("m2_$i") { MarkdownTableCell(cells[i], formulas) }
                    .first().measure(Constraints(0, cw, 0, infinity))
            )
        }
        val rowHeights = IntArray(rowCount) { 0 }
        for (i in cells.indices) {
            rowHeights[i / columnCount] = max(rowHeights[i / columnCount], placeables[i].height)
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
private fun MarkdownTableCell(cell: Cell, formulas: List<String>) {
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
            Paragraph(cell.nodes, formulas, Modifier.fillMaxWidth(), cell.align)
        }
    }
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun MarkdownTablePreview() {
    MineChatTheme {
        val table = Jsoup.parse(
            "<table><tr><th>工具</th><th>用途</th></tr>" +
                "<tr><td>moegirl_search</td><td><code>搜索</code>条目</td></tr>" +
                "<tr><td>moegirl_page</td><td>读页面正文</td></tr></table>"
        ).selectFirst("table")!!
        MarkdownTable(element = table, formulas = emptyList())
    }
}
