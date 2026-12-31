package com.mine.mio.core.contentui.selection

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange

private const val StartTextId = "mio.selection.startText"
private val LocalSelectionStart = compositionLocalOf<InlineSelectionStart?> { null }

class InlineSelectionStart(private val point: Offset) {
    var placed by mutableStateOf(false)
    private var nextId = 0
    private val targets = mutableListOf<InlineSelectionText>()

    fun newId(): String = (nextId++).toString()
    fun add(node: InlineSelectionText) { targets += node }
    fun remove(node: InlineSelectionText) { targets -= node }

    fun findRange(texts: List<AnnotatedString>): TextRange? {
        val hits = targets.mapNotNull { it.hit(point) }.sortedBy { it.distance }
        var offset = 0
        val ranges = mutableMapOf<String, Int>()
        for (text in texts) {
            text.getStringAnnotations(StartTextId, 0, text.length).firstOrNull()?.let { ranges[it.item] = offset }
            offset += text.length
        }
        for (hit in hits) {
            val start = ranges[hit.id] ?: continue
            return TextRange(start + hit.range.start, start + hit.range.end)
        }
        return null
    }
}

data class InlineSelectionHit(val id: String, val range: TextRange, val distance: Float)

class InlineSelectionText(private val id: String, val text: AnnotatedString) {
    private var coordinates: LayoutCoordinates? = null
    private var layout: TextLayoutResult? = null
    val modifier = Modifier.onGloballyPositioned { coordinates = it }
    val onTextLayout: (TextLayoutResult) -> Unit = { layout = it }

    fun hit(point: Offset): InlineSelectionHit? {
        val coords = coordinates?.takeIf { it.isAttached } ?: return null
        val layout = layout ?: return null
        val bounds = coords.boundsInWindow()
        if (bounds.isEmpty || text.isEmpty()) return null
        val clamped = if (point == Offset.Unspecified) bounds.topLeft else bounds.closestPoint(point)
        val local = coords.windowToLocal(clamped)
        val range = layout.getWordBoundary(layout.getOffsetForPosition(local).coerceAtMost(text.length - 1))
        if (range.collapsed) return null
        return InlineSelectionHit(id, range, if (point == Offset.Unspecified) bounds.top else (clamped - point).getDistanceSquared())
    }
}

private fun Rect.closestPoint(point: Offset) = Offset(point.x.coerceIn(left, right), point.y.coerceIn(top, bottom))

@Composable
fun inlineSelectionText(text: AnnotatedString): InlineSelectionText? {
    val start = LocalSelectionStart.current ?: return null
    val id = remember(start) { start.newId() }
    val node = remember(start, id, text) {
        val annotated = AnnotatedString.Builder(text).apply { addStringAnnotation(StartTextId, id, 0, text.length) }
        InlineSelectionText(id, annotated.toAnnotatedString())
    }
    DisposableEffect(start, node) {
        start.add(node)
        onDispose { start.remove(node) }
    }
    return node
}

@Composable
fun inlineSelectionText(text: String): InlineSelectionText? {
    if (LocalSelectionStart.current == null) return null
    return inlineSelectionText(remember(text) { AnnotatedString(text) })
}


@Composable
fun isInlineSelectionActive(): Boolean = LocalSelectionStart.current != null

@Composable
fun ContentSelectionStart(start: InlineSelectionStart?, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalSelectionStart provides start, content = content)
}
