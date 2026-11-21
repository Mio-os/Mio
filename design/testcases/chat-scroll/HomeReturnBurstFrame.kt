package com.mine.minechat.feature.chat.component

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import kotlin.math.roundToInt

/** Coordinates come from placed production text and its lazy item. The scroll container clips text. */
internal data class BurstFrame(
    val number: Int,
    val viewport: Int,
    val itemHeight: Int?,
    val visibleEnd: Int,
    val lines: Int,
    val hasLastLine: Boolean,
    val visibleRows: Map<String, Int>,
    val oldY: Int?,
) {
    fun record(id: String) = "BURST_FRAME|$id|$number|$viewport|${itemHeight ?: -1}|$visibleEnd|$lines|" +
        "${if (hasLastLine) 1 else 0}|${oldY ?: "NA"}"
}

internal class BurstFrameReader(private val root: RootForTest, private val bottomPaddingPx: Int) {
    fun read(number: Int, body: String, last: String, anchor: String): BurstFrame {
        val tree = root.semanticsOwner.unmergedRootSemanticsNode
        val viewport = tree.size.height - bottomPaddingPx
        var itemHeight: Int? = null
        var visibleEnd = 0
        var lines = 0
        var hasLast = false
        val visibleRows = mutableMapOf<String, Int>()
        fun visit(node: SemanticsNode, list: SemanticsNode?) {
            if (!node.layoutInfo.isPlaced) return
            val scroll = if (node.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null) node else list
            val value = node.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
            val reply = !value.isNullOrEmpty() && (value.startsWith(body) || body.startsWith(value))
            if (scroll != null && value != null && (value.startsWith("history-") || reply) &&
                generateSequence(node.layoutInfo) { it.parentInfo }.all { it.isPlaced }
            ) {
                val coordinates = node.layoutInfo.coordinates
                val y = coordinates.localToRoot(Offset.Zero).y
                val clipped = node.boundsInRoot
                val low = minOf(clipped.bottom, viewport.toFloat())
                val visible = clipped.width > 0 && low > maxOf(0f, clipped.top)
                if (reply) {
                    val item = generateSequence(node.layoutInfo) { it.parentInfo }.first {
                        it.parentInfo === scroll.layoutInfo
                    }
                    itemHeight = item.coordinates.size.height
                    val layout = mutableListOf<TextLayoutResult>()
                    node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layout)
                    val text = layout.firstOrNull()
                    if (text != null && visible) {
                        lines = text.lineCount
                        visibleEnd = (low - y).roundToInt().coerceIn(0, text.size.height)
                        hasLast = value.endsWith(last) && y + text.getLineBaseline(lines - 1) in
                            maxOf(0f, clipped.top)..low
                        visibleRows[body] = y.roundToInt()
                    }
                } else if (visible) visibleRows[value] = y.roundToInt()
            }
            node.children.forEach { visit(it, scroll) }
        }
        visit(tree, null)
        return BurstFrame(number, viewport, itemHeight, visibleEnd, lines, hasLast, visibleRows, visibleRows[anchor])
    }
}

internal data class BurstVerdict(
    val firstCurrent: Boolean,
    val largestHeightStep: Int,
    val largestTextStep: Int,
    val reverseRowPx: Int,
    val reverseTextPx: Int,
    val missingHistoryFrames: Int,
    val historyDriftPx: Int,
    val maxHeightFrame: Int,
    val maxTextFrame: Int,
    val missingAllFrames: Int,
)

internal fun assessBurst(frames: List<BurstFrame>, oldY: Int?, reading: Boolean): BurstVerdict {
    // Start with the first returned frame. The hidden page and the new snapshot are never adjacent visible frames.
    var heightStep = 0
    var textStep = 0
    var heightFrame = 0
    var textFrame = 0
    var reverseRow = 0
    var reverseText = 0
    var furthestText = 0
    val highestRow = mutableMapOf<String, Int>()
    frames.forEachIndexed { index, frame ->
        val prev = frames.getOrNull(index - 1)
        if (prev != null) {
            val growth = (frame.itemHeight ?: 0) - (prev.itemHeight ?: 0)
            if (growth > heightStep) { heightStep = growth; heightFrame = frame.number }
            val progress = frame.visibleEnd - prev.visibleEnd
            if (progress > textStep) { textStep = progress; textFrame = frame.number }
        }
        // Only compare coordinates of the same text in the same message. Include disappearance of already visible text.
        for ((key, y) in frame.visibleRows) {
            val highest = minOf(highestRow[key] ?: y, y)
            highestRow[key] = highest
            reverseRow = maxOf(reverseRow, y - highest)
        }
        furthestText = maxOf(furthestText, frame.visibleEnd)
        reverseText = maxOf(reverseText, furthestText - frame.visibleEnd)
    }
    val missing = if (reading) frames.count { it.oldY == null } else 0
    val drift = if (oldY == null || !reading) 0 else frames.mapNotNull { it.oldY }.maxOfOrNull { kotlin.math.abs(it - oldY) } ?: 0
    return BurstVerdict(frames.first().hasLastLine, heightStep, textStep, reverseRow, reverseText,
        missing, drift, heightFrame, textFrame, frames.count { it.visibleRows.isEmpty() })
}
