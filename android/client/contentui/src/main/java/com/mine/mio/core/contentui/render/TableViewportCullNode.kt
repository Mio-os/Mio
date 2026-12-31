package com.mine.mio.core.contentui.render

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.layout.registerOnLayoutRectChanged
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.ObserverModifierNode
import androidx.compose.ui.node.SemanticsModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.invalidateSemantics
import androidx.compose.ui.node.observeReads
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.drawText

internal val LocalTableCullObserver =
    compositionLocalOf<((drawnCells: Int, totalCells: Int, drawCount: Int) -> Unit)?> { null }

internal fun computeTableVisibleRows(
    geometry: TableGeometry,
    viewportBounds: Rect?,
    originY: Float,
): IntRange {
    val rowCount = geometry.tops.lastIndex
    if (rowCount <= 0) return IntRange.EMPTY
    return when {
        viewportBounds == null -> 0 until rowCount
        originY.isNaN() -> visibleTableRows(geometry.tops, 0f, viewportBounds.height)
        else -> visibleTableRows(geometry.tops, viewportBounds.top - originY, viewportBounds.bottom - originY)
    }
}

internal fun computeTableVisibleColumns(
    geometry: TableGeometry,
    scrollX: Float,
    viewportWidthPx: Int,
): IntRange {
    val columns = geometry.widths.size
    if (columns <= 0) return IntRange.EMPTY
    return if (viewportWidthPx > 0) {
        visibleTableColumns(geometry.columnLefts, scrollX, scrollX + viewportWidthPx)
    } else {
        0 until columns
    }
}

internal fun needsTableRedrawForRange(
    hasDrawn: Boolean,
    lastRows: IntRange,
    lastCols: IntRange,
    nextRows: IntRange,
    nextCols: IntRange,
): Boolean {
    if (!hasDrawn) return true
    return nextRows != lastRows || nextCols != lastCols
}

internal class TableCanvasHolder(
    val mathOriginY: MutableFloatState? = null,
) {
    var geometry: TableGeometry? = null
    var pendingOverlayGeometry: TableGeometry? = null
    var viewportWidthPx: Int = 0
    var originY: Float = Float.NaN
    var hasDrawn: Boolean = false
    var lastDrawnRows: IntRange = IntRange.EMPTY
    var lastDrawnCols: IntRange = IntRange.EMPTY
    var drawCount: Int = 0
    private var cachedSemanticsTexts: List<AnnotatedString>? = null
    internal var drawNode: TableViewportCullNode? = null

    fun plainCellsFor(geometry: TableGeometry): List<AnnotatedString> {
        if (this.geometry === geometry) {
            cachedSemanticsTexts?.let { return it }
        }
        val plain = ArrayList<AnnotatedString>(geometry.cells.size)
        for (cell in geometry.cells) {
            plain.add(AnnotatedString(cell.styled.text))
        }
        if (this.geometry === geometry) {
            cachedSemanticsTexts = plain
        }
        return plain
    }

    fun updateGeometry(next: TableGeometry?, nextViewportWidthPx: Int) {
        if (geometry !== next || viewportWidthPx != nextViewportWidthPx) {
            if (geometry !== next) {
                cachedSemanticsTexts = null
            }
            geometry = next
            viewportWidthPx = nextViewportWidthPx
            hasDrawn = false
            lastDrawnRows = IntRange.EMPTY
            lastDrawnCols = IntRange.EMPTY
            drawNode?.onGeometryUpdated()
        }
    }

    fun updateOriginY(nextOriginY: Float) {
        originY = nextOriginY
        mathOriginY?.floatValue = nextOriginY
    }
}

internal data class TableViewportCullElement(
    val holder: TableCanvasHolder,
    val viewport: ContentViewport,
    val scrollState: ScrollState,
    val observer: ((drawnCells: Int, totalCells: Int, drawCount: Int) -> Unit)? = null,
) : ModifierNodeElement<TableViewportCullNode>() {

    override fun create(): TableViewportCullNode =
        TableViewportCullNode(holder, viewport, scrollState, observer)

    override fun update(node: TableViewportCullNode) {
        val changed = node.holder !== holder ||
            node.viewport !== viewport ||
            node.scrollState !== scrollState ||
            node.observer !== observer
        if (node.holder !== holder) {
            if (node.holder.drawNode === node) node.holder.drawNode = null
            node.holder = holder
            holder.drawNode = node
            if (node.isAttached && node.lastOriginY.isFinite() && holder.originY.isNaN()) {
                holder.updateOriginY(node.lastOriginY)
            }
        }
        node.viewport = viewport
        node.scrollState = scrollState
        node.observer = observer
        if (changed) {
            node.onInputsUpdated()
        }
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "tableViewportCull"
    }
}

/**
 * Draw-phase and Semantics-phase 2D viewport culling node for [MarkdownTable] reading mode.
 *
 * Uses Compose 1.8+ [registerOnLayoutRectChanged] (`throttleMillis = 0, debounceMillis = 0`) and
 * [ObserverModifierNode] (`observeReads`) to observe viewport bounds, vertical window position, and
 * horizontal scroll offset without Snapshot reads inside `draw()`. Only calls [invalidateDraw] (and
 * [invalidateSemantics] when visible rows change) when `(visRows, visCols)` actually changes — zero
 * offscreen layers, zero per-frame display-list re-recording during steady scroll.
 */
internal class TableViewportCullNode(
    var holder: TableCanvasHolder,
    var viewport: ContentViewport,
    var scrollState: ScrollState,
    var observer: ((drawnCells: Int, totalCells: Int, drawCount: Int) -> Unit)?,
) : Modifier.Node(), DrawModifierNode, ObserverModifierNode, SemanticsModifierNode {

    private var rectHandle: DelegatableNode.RegistrationHandle? = null
    internal var lastOriginY: Float = Float.NaN
        private set
    private var observedBounds: Rect? = null
    private var observedScrollX: Int = 0
    private var lastSemanticsRows: IntRange = IntRange.EMPTY
    private var hasPublishedSemantics: Boolean = false

    override fun onAttach() {
        holder.drawNode = this
        hasPublishedSemantics = false
        lastSemanticsRows = IntRange.EMPTY
        if (lastOriginY.isFinite() && holder.originY.isNaN()) {
            holder.updateOriginY(lastOriginY)
        }
        rectHandle = registerOnLayoutRectChanged(throttleMillis = 0L, debounceMillis = 0L) { rect ->
            onOriginYChanged(rect.positionInWindow.y.toFloat())
        }
        refreshObservedReads(invalidateIfChanged = false)
    }

    override fun onDetach() {
        rectHandle?.unregister()
        rectHandle = null
        lastOriginY = Float.NaN
        hasPublishedSemantics = false
        lastSemanticsRows = IntRange.EMPTY
        if (holder.drawNode === this) holder.drawNode = null
    }

    fun onGeometryUpdated() {
        if (!isAttached) return
        hasPublishedSemantics = false
        lastSemanticsRows = IntRange.EMPTY
        invalidateDraw()
        invalidateSemantics()
    }

    fun onInputsUpdated() {
        if (isAttached) {
            refreshObservedReads(invalidateIfChanged = false)
            hasPublishedSemantics = false
            invalidateDraw()
            invalidateSemantics()
        }
    }

    override fun onObservedReadsChanged() {
        refreshObservedReads(invalidateIfChanged = true)
    }

    private fun refreshObservedReads(invalidateIfChanged: Boolean) {
        observeReads {
            observedBounds = viewport.bounds.value
            observedScrollX = scrollState.value
        }
        if (invalidateIfChanged) {
            invalidateIfRangeChanged()
        }
    }

    private fun onOriginYChanged(nextOriginY: Float) {
        lastOriginY = nextOriginY
        if (nextOriginY == holder.originY) return
        holder.updateOriginY(nextOriginY)
        invalidateIfRangeChanged()
    }

    private fun invalidateIfRangeChanged() {
        val g = holder.geometry ?: return
        val nextRows = computeTableVisibleRows(g, observedBounds, holder.originY)
        val nextCols = computeTableVisibleColumns(g, observedScrollX.toFloat(), holder.viewportWidthPx)
        if (needsTableRedrawForRange(holder.hasDrawn, holder.lastDrawnRows, holder.lastDrawnCols, nextRows, nextCols)) {
            invalidateDraw()
        }
        if (!hasPublishedSemantics || nextRows != lastSemanticsRows) {
            invalidateSemantics()
        }
    }

    override fun SemanticsPropertyReceiver.applySemantics() {
        val g = holder.geometry ?: return
        val rows = computeTableVisibleRows(g, observedBounds, holder.originY)
        hasPublishedSemantics = true
        lastSemanticsRows = rows
        if (!rows.isEmpty()) {
            val plainCells = holder.plainCellsFor(g)
            val columns = g.widths.size
            val texts = ArrayList<AnnotatedString>(rows.count() * columns)
            for (r in rows) {
                val base = r * columns
                for (c in 0 until columns) texts.add(plainCells[base + c])
            }
            this[SemanticsProperties.Text] = texts
        }
    }

    override fun ContentDrawScope.draw() {
        val g = holder.geometry
        if (g == null) {
            drawContent()
            return
        }
        val visRows = computeTableVisibleRows(g, observedBounds, holder.originY)
        val visCols = computeTableVisibleColumns(g, observedScrollX.toFloat(), holder.viewportWidthPx)
        holder.hasDrawn = true
        holder.lastDrawnRows = visRows
        holder.lastDrawnCols = visCols
        holder.drawCount++

        var drawnCells = 0
        if (!visRows.isEmpty() && !visCols.isEmpty()) {
            val padH = g.layoutKey.horizontal.toFloat()
            val padV = g.layoutKey.vertical.toFloat()
            val columns = g.widths.size
            for (r in visRows) {
                val y = g.tops[r].toFloat() + padV
                val base = r * columns
                for (c in visCols) {
                    val idx = base + c
                    val cell = g.cells[idx]
                    if (cell.paragraph.hasInlineMath) continue
                    val layout = g.layouts[idx]
                    val contentW = (g.widths[c] - g.layoutKey.horizontal * 2).coerceAtLeast(1)
                    val dx = alignedOffsetX(cell.source.align, contentW, layout.size.width)
                    drawText(
                        textLayoutResult = layout,
                        color = cell.key.contentColor,
                        topLeft = Offset(g.columnLefts[c].toFloat() + padH + dx, y),
                    )
                    drawnCells++
                }
            }
        }
        observer?.invoke(drawnCells, g.cells.size, holder.drawCount)
        drawContent()
    }
}
