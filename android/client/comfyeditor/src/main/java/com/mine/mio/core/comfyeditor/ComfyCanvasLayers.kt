package com.mine.mio.core.comfyeditor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.mine.mio.core.comfy.text
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.styleColors
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonObject
import kotlin.math.abs
import kotlin.math.roundToInt

private val MinMinorGridStep = 10.dp
private val MinMajorGridStep = 18.dp

private val WireMainStroke = Stroke(width = 3.2f, cap = StrokeCap.Round)
private val WireHaloStroke = Stroke(width = 5.4f, cap = StrokeCap.Round)
private const val GridMinorStep = 24f
private const val GridMajorEvery = 5

@Composable
internal fun GraphCards(state: ComfyEditorState, layout: ComfyGraphLayout) {
    val cards = remember(state, layout) {
        derivedStateOf {
            val end = Offset(state.viewport.width, state.viewport.height)
            val visible = Rect(state.world(Offset.Zero), state.world(end)).inflate(30f)
            layout.cards.values.filter { visible.overlaps(Rect(state.position(it.id), Size(it.width, it.height))) }
        }
    }.value
    Layout(
        content = { for (card in cards) key(card.id) { ComfyNodeCard(card, layout.wired, state) } },
        modifier = Modifier.fillMaxSize(),
    ) { measurables, constraints ->
        val measured = measurables.map { it.measure(Constraints()) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            measured.forEachIndexed { index, item ->
                val point = (state.pan + state.position(cards[index].id) * state.zoom) * density
                item.placeWithLayer(point.x.roundToInt(), point.y.roundToInt()) {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = state.zoom
                    scaleY = state.zoom
                }
            }
        }
    }
}

@Composable
internal fun ComfyWires(state: ComfyEditorState, layout: ComfyGraphLayout) {
    val colors = MaterialTheme.styleColors.colorScheme
    val minorGrid = colors.outlineVariant.copy(alpha = 0.24f)
    val majorGrid = colors.outlineVariant.copy(alpha = 0.48f)
    val wireHalo = colors.surfaceContainerLow.copy(alpha = 0.72f)
    val groupColor = colors.secondaryContainer.copy(alpha = 0.35f)
    val groupBorder = colors.outlineVariant.copy(alpha = 0.55f)
    val ink = colors.onSurfaceVariant
    val groups = remember(state.doc.original) {
        (state.doc.original?.get("groups") as? JsonArray).orEmpty().mapNotNull {
            val b = (it.jsonObject["bounding"] as? JsonArray).orEmpty()
                .mapNotNull { n -> (n as? JsonPrimitive)?.floatOrNull }
            if (b.size == 4 && b[2] > 0 && b[3] > 0) {
                it.jsonObject.text("title").orEmpty() to Rect(Offset(b[0], b[1]), Size(b[2], b[3]))
            } else null
        }
    }
    val paint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 15f } }
    val wirePath by remember { lazy(LazyThreadSafetyMode.NONE) { Path() } }
    val extColors = MaterialTheme.extendColors
    val sharpGeometry = MaterialTheme.mioShapes.isSharpGeometry

    Canvas(Modifier.fillMaxSize()) {
        val unit = density * state.zoom
        val origin = state.pan * density
        val minorStep = GridMinorStep * unit
        val majorStep = minorStep * GridMajorEvery
        if (minorStep >= MinMinorGridStep.toPx()) drawGridLines(origin, minorStep, minorGrid, 0.7f)
        if (majorStep >= MinMajorGridStep.toPx()) drawGridLines(origin, majorStep, majorGrid, 1.1f)
        val groupRadius = if (sharpGeometry) CornerRadius.Zero else CornerRadius(10f)
        withTransform({ translate(origin.x, origin.y); scale(unit, unit, Offset.Zero) }) {
            for ((title, rect) in groups) {
                drawRoundRect(groupColor, rect.topLeft, rect.size, groupRadius)
                drawRoundRect(groupBorder, rect.topLeft, rect.size, groupRadius, style = Stroke(1.2f))
                paint.color = ink.toArgb()
                drawContext.canvas.nativeCanvas.drawText(title, rect.left + 10f, rect.top + 22f, paint)
            }
            fun anchor(p: Socket) = state.position(p.node) + layout.cards.getValue(p.node).anchor(p)
            fun wire(a: Offset, b: Offset, color: Color) {
                val bend = (abs(b.x - a.x) * .5f).coerceIn(44f, 180f)
                val path = wirePath
                path.rewind()
                path.moveTo(a.x, a.y)
                path.cubicTo(a.x + bend, a.y, b.x - bend, b.y, b.x, b.y)
                drawPath(path, wireHalo, style = WireHaloStroke)
                drawPath(path, color, style = WireMainStroke)
            }
            for (w in layout.wires) wire(anchor(w.from), anchor(w.to), socketColor(w.from.type, extColors))
            val src = state.armed
            val end = state.pointer
            if (src != null && src.node in layout.cards && end != null) {
                val target = layout.hit(end, 23f / state.zoom, state::position)
                val snapped = target?.takeIf { state.compatible(src, it) }?.let(::anchor)
                wire(anchor(src), snapped ?: end, socketColor(src.type, extColors))
                if (snapped != null) {
                    drawCircle(colors.primary, radius = 8f, center = snapped, style = Stroke(2.2f))
                }
            }
        }
    }
}

private fun DrawScope.drawGridLines(origin: Offset, step: Float, color: Color, strokeWidth: Float) {
    var x = (origin.x % step + step) % step
    while (x < size.width) {
        drawLine(color, Offset(x, 0f), Offset(x, size.height), strokeWidth = strokeWidth)
        x += step
    }
    var y = (origin.y % step + step) % step
    while (y < size.height) {
        drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = strokeWidth)
        y += step
    }
}
