package com.mine.mio.core.contentui.render

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText

const val SettledProseChunkSize = 5
internal const val ProseViewportCullBufferPx = 200f
internal const val ProseViewportCullPrefetchMarginPx = 64f

val ProseRunGlyphBoundsLookupKey =
    SemanticsPropertyKey<((String) -> Rect?)>("ProseRunGlyphBoundsLookup")

internal val LocalProseCullObserver = compositionLocalOf<((drawnOps: Int, totalOps: Int) -> Unit)?> { null }
internal val LocalProseOpsObserver = compositionLocalOf<((ops: List<ProseDrawOp>, widthPx: Int) -> Unit)?> { null }

internal sealed interface ProseDrawOp {
    val topY: Float
    val bottomY: Float

    data class Text(val layout: TextLayoutResult, val color: Color, val x: Float, val y: Float) : ProseDrawOp {
        override val topY: Float get() = y
        override val bottomY: Float get() = y + layout.size.height.toFloat()
    }

    data class Line(val color: Color, val y: Float, val strokePx: Float) : ProseDrawOp {
        override val topY: Float get() = y - strokePx / 2f
        override val bottomY: Float get() = y + strokePx / 2f
    }

    data class Bar(
        val color: Color,
        val top: Float,
        val widthPx: Float,
        val heightPx: Float,
        val x: Float = 0f,
    ) : ProseDrawOp {
        override val topY: Float get() = top
        override val bottomY: Float get() = top + heightPx
    }
}

internal class ProseRunLayoutHolder {
    var ops: List<ProseDrawOp> = emptyList()
    var totalHeightPx: Float = 0f
    var originY: Float = Float.NaN
    var recordedTop: Float = Float.POSITIVE_INFINITY
    var recordedBottom: Float = Float.NEGATIVE_INFINITY
    var recordedAll: Boolean = false
    internal var drawNode: SettledProseViewportCullNode? = null

    fun updateOps(nextOps: List<ProseDrawOp>, heightPx: Float) {
        ops = nextOps
        totalHeightPx = heightPx
        resetRecordedWindow()
        drawNode?.invalidateDraw()
    }

    fun resetRecordedWindow() {
        recordedTop = Float.POSITIVE_INFINITY
        recordedBottom = Float.NEGATIVE_INFINITY
        recordedAll = false
    }

    fun recordDrawnWindow(cullWindow: ClosedFloatingPointRange<Float>?) {
        if (cullWindow == null || (cullWindow.start <= 0f && cullWindow.endInclusive >= totalHeightPx)) {
            recordedAll = true
            recordedTop = Float.NEGATIVE_INFINITY
            recordedBottom = Float.POSITIVE_INFINITY
        } else {
            recordedAll = false
            recordedTop = cullWindow.start
            recordedBottom = cullWindow.endInclusive
        }
    }
}

internal fun chunkSettledProseBlocks(
    blocks: List<StableMarkdownBlock>,
    chunkSize: Int = SettledProseChunkSize,
): List<List<StableMarkdownBlock>> {
    require(chunkSize > 0) { "chunkSize must be > 0, got $chunkSize" }
    if (blocks.isEmpty()) return emptyList()
    if (blocks.size <= chunkSize) return listOf(blocks)
    val chunks = ArrayList<List<StableMarkdownBlock>>((blocks.size + chunkSize - 1) / chunkSize)
    var start = 0
    while (start < blocks.size) {
        val end = (start + chunkSize).coerceAtMost(blocks.size)
        chunks.add(blocks.subList(start, end))
        start = end
    }
    return chunks
}

internal fun computeProseCullWindowLocalY(
    viewportBounds: Rect?,
    originYInWindow: Float,
    bufferPx: Float = ProseViewportCullBufferPx,
): ClosedFloatingPointRange<Float>? {
    if (viewportBounds == null || !originYInWindow.isFinite()) return null
    val localTop = viewportBounds.top - originYInWindow - bufferPx
    val localBottom = viewportBounds.bottom - originYInWindow + bufferPx
    if (!localTop.isFinite() || !localBottom.isFinite()) return null
    return localTop..localBottom
}

internal fun isProseOpVisible(
    opTopY: Float,
    opBottomY: Float,
    cullWindowLocalY: ClosedFloatingPointRange<Float>?,
): Boolean {
    if (cullWindowLocalY == null) return true
    return opBottomY >= cullWindowLocalY.start && opTopY <= cullWindowLocalY.endInclusive
}

internal fun needsProseRedrawForViewport(
    recordedAll: Boolean,
    recordedTop: Float,
    recordedBottom: Float,
    totalHeightPx: Float,
    viewportBounds: Rect?,
    originYInWindow: Float,
    prefetchMarginPx: Float = ProseViewportCullPrefetchMarginPx,
): Boolean {
    if (recordedAll || viewportBounds == null || !originYInWindow.isFinite() || totalHeightPx <= 0f) {
        return false
    }
    val rawTop = viewportBounds.top - originYInWindow - prefetchMarginPx
    val rawBottom = viewportBounds.bottom - originYInWindow + prefetchMarginPx
    if (rawBottom <= 0f || rawTop >= totalHeightPx) return false
    val reqTop = rawTop.coerceIn(0f, totalHeightPx)
    val reqBottom = rawBottom.coerceIn(0f, totalHeightPx)
    return recordedTop > reqTop || recordedBottom < reqBottom
}

internal fun findProseOpGlyphBounds(ops: List<ProseDrawOp>, query: String): Rect? {
    if (query.isEmpty()) return null
    for (op in ops) {
        if (op !is ProseDrawOp.Text) continue
        val text = op.layout.layoutInput.text.text
        val start = text.indexOf(query)
        if (start < 0) continue
        var minL = Float.POSITIVE_INFINITY
        var minT = Float.POSITIVE_INFINITY
        var maxR = Float.NEGATIVE_INFINITY
        var maxB = Float.NEGATIVE_INFINITY
        for (i in start until start + query.length) {
            if (query[i - start].isWhitespace()) continue
            val box = op.layout.getBoundingBox(i)
            val l = op.x + box.left
            val t = op.y + box.top
            val r = op.x + box.right
            val b = op.y + box.bottom
            if (l < minL) minL = l
            if (t < minT) minT = t
            if (r > maxR) maxR = r
            if (b > maxB) maxB = b
        }
        if (minL.isFinite() && maxR > minL && maxB > minT) {
            return Rect(minL, minT, maxR, maxB)
        }
    }
    return null
}

internal data class SettledProseDrawElement(
    val holder: ProseRunLayoutHolder,
    val viewport: ContentViewport?,
    val observer: ((drawnOps: Int, totalOps: Int) -> Unit)? = null,
) : ModifierNodeElement<SettledProseViewportCullNode>() {
    override fun create(): SettledProseViewportCullNode =
        SettledProseViewportCullNode(holder, viewport, observer)

    override fun update(node: SettledProseViewportCullNode) {
        val changed = node.holder !== holder || node.viewport !== viewport || node.observer !== observer
        if (node.holder !== holder) {
            if (node.holder.drawNode === node) node.holder.drawNode = null
            node.holder = holder
            holder.drawNode = node
        }
        node.viewport = viewport
        node.observer = observer
        if (changed) node.invalidateDraw()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "settledProseViewportCull"
    }
}

/**
 * Draw-phase viewport Y-interval culling node with synchronous [invalidateDraw] on position changes:
 * zero Snapshot state mutation during scroll, zero 1-frame lag when culled chunks enter the viewport.
 */
internal class SettledProseViewportCullNode(
    var holder: ProseRunLayoutHolder,
    var viewport: ContentViewport?,
    var observer: ((drawnOps: Int, totalOps: Int) -> Unit)?,
) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode {

    override fun onAttach() {
        holder.drawNode = this
    }

    override fun onDetach() {
        if (holder.drawNode === this) holder.drawNode = null
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val vp = viewport ?: return
        val topY = coordinates.positionInWindow().y
        holder.originY = topY
        if (
            needsProseRedrawForViewport(
                recordedAll = holder.recordedAll,
                recordedTop = holder.recordedTop,
                recordedBottom = holder.recordedBottom,
                totalHeightPx = holder.totalHeightPx,
                viewportBounds = vp.boundsInWindow(),
                originYInWindow = topY,
            )
        ) {
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        val cullWindow = computeProseCullWindowLocalY(
            viewportBounds = viewport?.boundsInWindow(),
            originYInWindow = holder.originY,
        )
        holder.recordDrawnWindow(cullWindow)
        var drawn = 0
        for (op in holder.ops) {
            if (!isProseOpVisible(op.topY, op.bottomY, cullWindow)) continue
            drawn++
            when (op) {
                is ProseDrawOp.Text -> drawText(
                    textLayoutResult = op.layout,
                    color = op.color,
                    topLeft = Offset(op.x, op.y),
                )
                is ProseDrawOp.Line -> drawLine(
                    color = op.color,
                    start = Offset(0f, op.y),
                    end = Offset(size.width, op.y),
                    strokeWidth = op.strokePx,
                )
                is ProseDrawOp.Bar -> drawRect(
                    color = op.color,
                    topLeft = Offset(op.x, op.top),
                    size = Size(op.widthPx, op.heightPx),
                )
            }
        }
        observer?.invoke(drawn, holder.ops.size)
        drawContent()
    }
}
