package com.mine.minechat.feature.flow.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.model.FlowEdge
import com.mine.minechat.feature.flow.R
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.roundToInt

private const val EdgeCorner = 10f
private const val CornerKappa = 0.5523f

@Composable
internal fun EdgeLayer(edges: List<FlowEdgeLayout>, ports: List<FlowPort>, connection: FlowCanvasConnection) {
    val lineColor = MaterialTheme.colorScheme.onSurfaceVariant
    val activeColor = MaterialTheme.colorScheme.primary
    val strokeWidth = 2f * LocalDensity.current.density
    val lineStroke = remember(strokeWidth) { Stroke(width = strokeWidth) }
    val previewStroke by remember(strokeWidth) {
        lazy(LazyThreadSafetyMode.NONE) {
            Stroke(width = strokeWidth, pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f)))
        }
    }
    val edgePath by remember { lazy(LazyThreadSafetyMode.NONE) { Path() } }
    Canvas(Modifier.fillMaxSize()) {
        val d = density
        fun px(v: Float) = v * d

        // 正交折线 + 90° 弯圆角（半径钳相邻半段长，弧永不越段；kappa 三次近似四分之一圆）
        fun pathOf(pts: List<Offset>): Path = edgePath.apply {
            rewind()
            moveTo(px(pts.first().x), px(pts.first().y))
            for (i in 1 until pts.size - 1) {
                val v1 = edgeUnit(pts[i - 1], pts[i])
                val v2 = edgeUnit(pts[i], pts[i + 1])
                val r = minOf(
                    EdgeCorner,
                    (pts[i] - pts[i - 1]).getDistance() / 2f,
                    (pts[i + 1] - pts[i]).getDistance() / 2f,
                )
                val s = pts[i] - v1 * r
                val e = pts[i] + v2 * r
                lineTo(px(s.x), px(s.y))
                cubicTo(
                    px(s.x + v1.x * r * CornerKappa), px(s.y + v1.y * r * CornerKappa),
                    px(e.x - v2.x * r * CornerKappa), px(e.y - v2.y * r * CornerKappa),
                    px(e.x), px(e.y),
                )
            }
            lineTo(px(pts.last().x), px(pts.last().y))
        }

        fun drawArrow(tip: Offset, unit: Offset, color: Color) {
            val degrees = atan2(unit.y, unit.x) * 180f / PI.toFloat() - 90f
            rotate(degrees = degrees, pivot = Offset(px(tip.x), px(tip.y))) {
                drawPath(
                    color = color,
                    path = edgePath.apply {
                        rewind()
                        moveTo(px(tip.x), px(tip.y))
                        lineTo(px(tip.x - 5f), px(tip.y - 9f))
                        lineTo(px(tip.x + 5f), px(tip.y - 9f))
                        close()
                    },
                )
            }
        }

        edges.forEach { edge ->
            val color = if (edge.edge.route.isNotBlank()) activeColor else lineColor
            val points = edge.route.points
            val target = points.last()
            drawPath(color = color, path = pathOf(points), style = lineStroke)
            drawArrow(target, edgeUnit(points[points.size - 2], target), color)
        }
        val preview = connection.draft?.let { previewFlowEdge(it, ports) }
        if (preview != null) {
            drawPath(
                color = activeColor,
                path = pathOf(preview.points),
                style = previewStroke,
            )
        }
    }
}

@Composable
internal fun FlowEdgeLabels(edges: List<FlowEdgeLayout>, onEdgeTap: (FlowEdge) -> Unit) {
    Layout(
        modifier = Modifier.fillMaxSize(),
        content = {
            for ((edge, _) in edges) {
                key(edge.from, edge.to) {
                    FlowEdgeChip(
                        text = edge.route.ifBlank { stringResource(R.string.flow_edge_edit) },
                        onClick = { onEdgeTap(edge) },
                    )
                }
            }
        },
    ) { measurables, constraints ->
        val itemConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val labels = measurables.map { it.measure(itemConstraints) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            labels.forEachIndexed { index, label ->
                val center = edges[index].route.label
                label.place(
                    x = (center.x.dp.toPx() - label.width / 2f).roundToInt(),
                    y = (center.y.dp.toPx() - label.height / 2f).roundToInt(),
                )
            }
        }
    }
}
