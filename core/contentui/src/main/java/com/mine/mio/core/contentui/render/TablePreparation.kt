package com.mine.mio.core.contentui.render

import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import com.mine.mio.core.contentui.SharedPreparation
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.model.cache.WeightedLruCache

internal data class PreparedTableCell(
    val source: Cell,
    val paragraph: RenderedParagraph,
    val key: InlineCacheKey,
    val styled: androidx.compose.ui.text.AnnotatedString,
)

internal class TableGeometry(
    val cells: List<PreparedTableCell>,
    val widths: IntArray,
    val columnLefts: IntArray,
    val tops: IntArray,
    val naturalWidths: IntArray,
    val naturalMeasures: Array<CellMeasure>,
    val cellHeights: IntArray,
    val layouts: List<TextLayoutResult>,
    val paragraphKey: InlineCacheKey,
    val math: Any?,
    val layoutKey: TableLayoutKey,
) {
    val width: Int get() = columnLefts.lastOrNull() ?: 0
    val height: Int get() = tops.lastOrNull() ?: 0
    val hasInlineMath: Boolean = cells.any { it.paragraph.hasInlineMath }
    val hasLinks: Boolean = cells.any { it.styled.hasLinkAnnotations(0, it.styled.length) }
}

internal data class TableEnvironment(
    val paragraph: ParagraphEnvironment,
    val viewportWidth: Int,
    val horizontalPadding: Int,
    val verticalPadding: Int,
    val minCellWidth: Int,
    val density: Float,
    val fontScale: Float,
    val fontResolver: Any,
    val direction: androidx.compose.ui.unit.LayoutDirection,
)

private data class TableKey(val model: TableModel, val paragraph: InlineCacheKey, val math: Any?, val layout: TableLayoutKey)
internal data class TableLayoutKey(
    val viewport: Int,
    val horizontal: Int,
    val vertical: Int,
    val minimum: Int,
    val density: Float,
    val fontScale: Float,
    val resolver: Any,
    val direction: androidx.compose.ui.unit.LayoutDirection,
)

private fun TableEnvironment.layoutKey() = TableLayoutKey(
    viewportWidth, horizontalPadding, verticalPadding, minCellWidth,
    density, fontScale, fontResolver, direction,
)

private fun tableKey(model: TableModel, environment: TableEnvironment) = TableKey(
    model,
    environment.paragraph.key(emptyList()),
    environment.paragraph.math.cacheKey.takeIf { model.hasInlineMath },
    environment.layoutKey(),
)

private data class CellMeasureKey(
    val inline: InlineCacheKey,
    val width: Int,
    val align: TextAlign,
    val environment: TableLayoutKey,
)

internal class CellMeasure(val width: Int, val height: Int, val layout: TextLayoutResult)

private class IdentityTableRef(val block: DocumentBlock.Table) {
    override fun equals(other: Any?): Boolean = other is IdentityTableRef && other.block === block
    override fun hashCode(): Int = System.identityHashCode(block)
}

/** Geometry holds pre-measured TextLayoutResults (no Compose nodes or Placeables) for O(visible) Canvas drawText. */
internal object TablePreparation {
    private val sizes = WeightedLruCache<CellMeasureKey, CellMeasure>(8192, 6L * 1024 * 1024) { key, _ ->
        key.inline.contentSignature.length * 2L + 512L
    }
    private val tables = WeightedLruCache<TableKey, TableGeometry>(64, 12L * 1024 * 1024) { _, table ->
        table.cells.sumOf { 2L * (it.paragraph.text.length + it.key.contentSignature.length) + 512L } + table.tops.size * 4L
    }
    // 流式→终态交接专用小缓存：不挤占已定稿主缓存，供流式末帧在重新挂载/切 cacheable=true 时首帧 0ms 同步命中。
    private val streamingHandoff = WeightedLruCache<TableKey, TableGeometry>(16, 2L * 1024 * 1024) { _, table ->
        table.cells.sumOf { 2L * (it.paragraph.text.length + it.key.contentSignature.length) + 512L } + table.tops.size * 4L
    }
    private val nestedModels = WeightedLruCache<IdentityTableRef, TableModel>(128, 4L * 1024 * 1024) { _, model ->
        model.cells.size * 96L + 256L
    }
    private val pending = SharedPreparation(tables)

    internal fun measureStats() = sizes.stats()

    internal fun trimToFraction(fraction: Float) {
        sizes.trimToFraction(fraction)
        tables.trimToFraction(fraction)
        streamingHandoff.trimToFraction(fraction)
        nestedModels.trimToFraction(fraction)
    }

    internal fun clear() {
        sizes.clear()
        tables.clear()
        streamingHandoff.clear()
        nestedModels.clear()
    }

    fun modelFor(table: DocumentBlock.Table): TableModel? {
        val ref = IdentityTableRef(table)
        nestedModels.get(ref)?.let { return it }
        return buildTableModel(table)?.also { nestedModels.put(ref, it) }
    }

    fun get(model: TableModel, environment: TableEnvironment, promoteToMain: Boolean = false): TableGeometry? {
        val key = tableKey(model, environment)
        tables.get(key)?.let { return it }
        val handoff = streamingHandoff.get(key) ?: return null
        if (promoteToMain) tables.put(key, handoff)
        return handoff
    }

    fun prepareSync(
        model: TableModel,
        environment: TableEnvironment,
        measurer: TextMeasurer,
        cacheable: Boolean,
        previous: TableGeometry? = null,
    ): TableGeometry {
        val key = tableKey(model, environment)
        get(model, environment, promoteToMain = cacheable)?.let { return it }
        val built = buildGeometry(model, environment, measurer, cacheable, previous)
        if (cacheable) tables.put(key, built) else streamingHandoff.put(key, built)
        return built
    }

    suspend fun prepare(
        model: TableModel,
        environment: TableEnvironment,
        measurer: TextMeasurer,
        cacheable: Boolean,
        previous: TableGeometry?,
    ): TableGeometry {
        val key = tableKey(model, environment)
        return if (cacheable) {
            pending.get(key) { streamingHandoff.get(key) ?: buildGeometry(model, environment, measurer, cacheable, previous) }
        } else {
            buildGeometry(model, environment, measurer, cacheable, previous).also { streamingHandoff.put(key, it) }
        }
    }

    private fun buildGeometry(
        model: TableModel,
        environment: TableEnvironment,
        measurer: TextMeasurer,
        cacheable: Boolean,
        previous: TableGeometry?,
    ): TableGeometry {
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
                val old = previous?.cells?.getOrNull(index)?.takeIf {
                    it.source.isHeader == cell.isHeader && it.source.align == cell.align && it.key == key
                }
                if (old != null) old else {
                    val stable = cacheable || index < model.cells.size - model.columnCount
                    val text = RichInlineCache.get(key) ?: env.build(cell.inlines).also { if (stable) RichInlineCache.put(key, it) }
                    PreparedTableCell(cell, text, key, env.fonts.applyTo(text.text, cacheable = stable))
                }
            }
            val sameLayout = previous != null && previous.layoutKey.copy(viewport = 0) == layoutKey.copy(viewport = 0)
            fun unchanged(index: Int) = sameLayout && previous.cells.getOrNull(index) === cells[index]

            fun measure(index: Int, width: Int, align: TextAlign): CellMeasure {
                val cell = cells[index]
                val key = CellMeasureKey(cell.key, width, align, layoutKey)
                sizes.get(key)?.let { return it }
                val text = cell.styled
                val baseStyle = if (cell.paragraph.hasInlineMath) {
                    cell.key.textStyle.copy(lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified)
                } else {
                    cell.key.textStyle
                }
                val style = if (align == TextAlign.Unspecified) baseStyle else baseStyle.copy(textAlign = align)
                val constraints = if (width == Constraints.Infinity || align == TextAlign.Unspecified || align == TextAlign.Left || align == TextAlign.Start) {
                    Constraints(maxWidth = width)
                } else {
                    Constraints(minWidth = width, maxWidth = width)
                }
                val result = measurer.measure(
                    text = text,
                    style = style,
                    placeholders = paragraphPlaceholders(text, cell.paragraph.inlineContents),
                    constraints = constraints,
                    layoutDirection = environment.direction,
                )
                return CellMeasure(result.size.width, result.size.height, result).also {
                    if (cacheable || index < cells.size - model.columnCount) sizes.put(key, it)
                }
            }

            val columns = model.columnCount
            val widths = IntArray(columns) { environment.minCellWidth }
            val naturalWidths = IntArray(cells.size)
            val naturalMeasures = Array(cells.size) { index ->
                val measured = if (unchanged(index)) previous!!.naturalMeasures[index] else measure(index, Constraints.Infinity, TextAlign.Unspecified)
                naturalWidths[index] = measured.width
                val column = index % columns
                widths[column] = maxOf(
                    widths[column],
                    minOf(measured.width + environment.horizontalPadding * 2, environment.viewportWidth.coerceAtLeast(environment.minCellWidth)),
                )
                measured
            }
            val remaining = (environment.viewportWidth - widths.sum()).coerceAtLeast(0)
            widths.indices.forEach { widths[it] += remaining / columns + if (it < remaining % columns) 1 else 0 }

            val columnLefts = IntArray(columns + 1)
            for (c in 0 until columns) columnLefts[c + 1] = columnLefts[c] + widths[c]

            val heights = IntArray(cells.size)
            val layouts = ArrayList<TextLayoutResult>(cells.size)
            val tops = IntArray(cells.size / columns + 1)
            for (row in 0 until tops.lastIndex) {
                var rowHeight = 0
                for (column in 0 until columns) {
                    val index = row * columns + column
                    val contentWidth = (widths[column] - environment.horizontalPadding * 2).coerceAtLeast(1)
                    val natural = naturalMeasures[index]
                    val finalMeasure = when {
                        // Single-line cells that already fit inside contentWidth need no Pass-2 re-measure;
                        // horizontal alignment is applied via O(1) dx offset when drawing on Canvas.
                        natural.width <= contentWidth && natural.layout.lineCount <= 1 -> natural
                        unchanged(index) && contentWidth == previous!!.widths[column] - previous.layoutKey.horizontal * 2 ->
                            CellMeasure(contentWidth, previous.cellHeights[index], previous.layouts[index])
                        else -> measure(index, contentWidth, cells[index].source.align)
                    }
                    heights[index] = finalMeasure.height
                    layouts.add(finalMeasure.layout)
                    rowHeight = maxOf(rowHeight, finalMeasure.height)
                }
                tops[row + 1] = tops[row] + rowHeight + environment.verticalPadding * 2
            }
            return TableGeometry(
                cells = cells,
                widths = widths,
                columnLefts = columnLefts,
                tops = tops,
                naturalWidths = naturalWidths,
                naturalMeasures = naturalMeasures,
                cellHeights = heights,
                layouts = layouts,
                paragraphKey = paragraphKey,
                math = math,
                layoutKey = layoutKey,
            )
    }
}

internal fun alignedOffsetX(align: TextAlign, contentWidth: Int, layoutWidth: Int): Float = when (align) {
    TextAlign.Right, TextAlign.End -> (contentWidth - layoutWidth).coerceAtLeast(0).toFloat()
    TextAlign.Center -> ((contentWidth - layoutWidth) / 2).coerceAtLeast(0).toFloat()
    else -> 0f
}

internal fun handleTableLinkTap(
    geometry: TableGeometry,
    tap: androidx.compose.ui.geometry.Offset,
    padH: Float,
    padV: Float,
    openUri: (String) -> Unit,
) {
    val row = indexInEdges(geometry.tops, tap.y) ?: return
    val col = indexInEdges(geometry.columnLefts, tap.x) ?: return
    val idx = row * geometry.widths.size + col
    val cell = geometry.cells.getOrNull(idx) ?: return
    if (!cell.styled.hasLinkAnnotations(0, cell.styled.length)) return
    val layout = geometry.layouts[idx]
    val contentW = (geometry.widths[col] - geometry.layoutKey.horizontal * 2).coerceAtLeast(1)
    val dx = alignedOffsetX(cell.source.align, contentW, layout.size.width)
    val localX = tap.x - (geometry.columnLefts[col] + padH + dx)
    val localY = tap.y - (geometry.tops[row] + padV)
    if (localX < 0f || localY < 0f || localX > layout.size.width || localY > layout.size.height) return
    val charOffset = layout.getOffsetForPosition(androidx.compose.ui.geometry.Offset(localX, localY))
    val link = cell.styled.getLinkAnnotations(charOffset, charOffset).firstOrNull()?.item ?: return
    when (link) {
        is androidx.compose.ui.text.LinkAnnotation.Url -> runCatching { openUri(link.url) }
        is androidx.compose.ui.text.LinkAnnotation.Clickable -> link.linkInteractionListener?.onClick(link)
    }
}

private fun indexInEdges(edges: IntArray, value: Float): Int? {
    if (edges.size < 2 || value < edges.first() || value >= edges.last()) return null
    var lo = 0
    var hi = edges.lastIndex - 1
    while (lo < hi) {
        val mid = (lo + hi + 1) ushr 1
        if (edges[mid] <= value) lo = mid else hi = mid - 1
    }
    return lo
}
