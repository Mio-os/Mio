package com.mine.mio.core.contentui.render

import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import com.mine.mio.core.contentui.SharedPreparation
import com.mine.mio.core.model.cache.WeightedLruCache

internal data class PreparedTableCell(val source: Cell, val paragraph: RenderedParagraph, val key: InlineCacheKey,
    val styled: androidx.compose.ui.text.AnnotatedString)
internal class TableGeometry(
    val cells: List<PreparedTableCell>, val widths: IntArray, val tops: IntArray,
    val naturalWidths: IntArray, val cellHeights: IntArray, val paragraphKey: InlineCacheKey,
    val math: Any?, val layoutKey: TableLayoutKey,
) {
    val width get() = widths.sum()
    val height get() = tops.last()
}
internal data class TableEnvironment(
    val paragraph: ParagraphEnvironment, val viewportWidth: Int, val horizontalPadding: Int,
    val verticalPadding: Int, val minCellWidth: Int, val density: Float, val fontScale: Float,
    val fontResolver: Any,
    val direction: androidx.compose.ui.unit.LayoutDirection,
)
private data class TableKey(val model: TableModel, val paragraph: InlineCacheKey, val math: Any?, val layout: TableLayoutKey)
internal data class TableLayoutKey(val viewport: Int, val horizontal: Int, val vertical: Int, val minimum: Int,
    val density: Float, val fontScale: Float, val resolver: Any, val direction: androidx.compose.ui.unit.LayoutDirection)
private fun TableEnvironment.layoutKey() = TableLayoutKey(viewportWidth, horizontalPadding, verticalPadding, minCellWidth,
    density, fontScale, fontResolver, direction)
private fun tableKey(model: TableModel, environment: TableEnvironment) = TableKey(model, environment.paragraph.key(emptyList()),
    environment.paragraph.math.takeIf { model.hasInlineMath }, environment.layoutKey())
private data class CellMeasureKey(val inline: InlineCacheKey, val width: Int, val environment: TableLayoutKey)
private data class CellSize(val width: Int, val height: Int)

/** Geometry contains no Compose nodes or Placeables, and is reusable across item recycling. */
internal object TablePreparation {
    private val sizes = WeightedLruCache<CellMeasureKey, CellSize>(8192, 4L * 1024 * 1024) { key, _ ->
        key.inline.contentSignature.length * 2L + 192L
    }
    private val tables = WeightedLruCache<TableKey, TableGeometry>(64, 8L * 1024 * 1024) { _, table ->
        table.cells.sumOf { 2L * (it.paragraph.text.length + it.key.contentSignature.length) + 192L } + table.tops.size * 4L
    }
    private val pending = SharedPreparation(tables)
    internal fun measureStats() = sizes.stats()
    fun get(model: TableModel, environment: TableEnvironment): TableGeometry? = tables.get(tableKey(model, environment))

    suspend fun prepare(model: TableModel, environment: TableEnvironment, measurer: TextMeasurer,
        cacheable: Boolean, previous: TableGeometry?): TableGeometry {
        suspend fun build(): TableGeometry {
            val layoutKey = environment.layoutKey()
            val paragraphKey = environment.paragraph.key(emptyList())
            val math = environment.paragraph.math.takeIf { model.hasInlineMath }
            val sameStyle = previous != null && previous.paragraphKey == paragraphKey && previous.math === math
            val cells = model.cells.mapIndexed { index, cell ->
                val unchanged = previous?.cells?.getOrNull(index)?.takeIf { sameStyle && it.source == cell }
                if (unchanged != null) return@mapIndexed unchanged
                val env = environment.paragraph.let {
                    if (cell.isHeader) it.copy(style = it.style.copy(fontWeight = FontWeight.SemiBold)) else it
                }
                val key = env.key(cell.inlines)
                val old = previous?.cells?.getOrNull(index)?.takeIf { it.source == cell && it.key == key }
                if (old != null) old else {
                    val stable = cacheable || index < model.cells.size - model.columnCount
                    val text = RichInlineCache.get(key) ?: env.build(cell.inlines).also { if (stable) RichInlineCache.put(key, it) }
                    PreparedTableCell(cell, text, key, env.fonts.applyTo(text.text, cacheable = stable))
                }
            }
            val sameLayout = previous != null && previous.layoutKey.copy(viewport = 0) == layoutKey.copy(viewport = 0)
            fun unchanged(index: Int) = sameLayout && previous?.cells?.getOrNull(index) === cells[index]
            val naturalWidths = IntArray(cells.size)
            val heights = IntArray(cells.size)
            fun measure(index: Int, width: Int): CellSize {
                val cell = cells[index]
                val key = CellMeasureKey(cell.key, width, layoutKey)
                sizes.get(key)?.let { return it }
                val text = cell.styled
                val style = if (cell.paragraph.hasInlineMath) cell.key.textStyle.copy(lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified)
                    else cell.key.textStyle
                val result = measurer.measure(text, style = style,
                    placeholders = paragraphPlaceholders(text, cell.paragraph.inlineContents),
                    constraints = Constraints(maxWidth = width))
                return CellSize(result.size.width, result.size.height).also {
                    if (cacheable || index < cells.size - model.columnCount) sizes.put(key, it)
                }
            }
            val columns = model.columnCount
            val widths = IntArray(columns) { environment.minCellWidth }
            cells.indices.forEach { index ->
                val natural = if (unchanged(index)) previous!!.naturalWidths[index] else measure(index, Constraints.Infinity).width
                naturalWidths[index] = natural
                val column = index % columns
                widths[column] = maxOf(widths[column], minOf(natural + environment.horizontalPadding * 2,
                    environment.viewportWidth.coerceAtLeast(environment.minCellWidth)))
            }
            val remaining = (environment.viewportWidth - widths.sum()).coerceAtLeast(0)
            widths.indices.forEach { widths[it] += remaining / columns + if (it < remaining % columns) 1 else 0 }
            val tops = IntArray(cells.size / columns + 1)
            for (row in 0 until tops.lastIndex) {
                var height = 0
                for (column in 0 until columns) {
                    val index = row * columns + column
                    val width = (widths[column] - environment.horizontalPadding * 2).coerceAtLeast(1)
                    val cellHeight = if (unchanged(index) && width == previous!!.widths[column] - previous.layoutKey.horizontal * 2)
                        previous.cellHeights[index] else measure(index, width).height
                    heights[index] = cellHeight
                    height = maxOf(height, cellHeight)
                }
                tops[row + 1] = tops[row] + height + environment.verticalPadding * 2
            }
            return TableGeometry(cells, widths, tops, naturalWidths, heights, paragraphKey, math, layoutKey)
        }
        return if (cacheable) pending.get(tableKey(model, environment)) { build() } else build()
    }
}
