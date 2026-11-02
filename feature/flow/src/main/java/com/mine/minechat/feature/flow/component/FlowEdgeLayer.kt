package com.mine.minechat.feature.flow.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import com.mine.minechat.core.model.FLOW_END
import com.mine.minechat.core.model.FlowGraph
import kotlin.math.PI
import kotlin.math.atan2

/**
 * 边绘制层：底出点 → 顶入点三次贝塞尔 + **按切线方向旋转**的箭头；连接预览 = 虚线跟手。
 *
 * 曲线与箭头共用同一口径：控制点沿「起点→终点」弦方向各退 k（末端切线 = 弦方向），
 * 箭头绕终点旋转到该方向绘制——不再永远竖直（2026-11-03 用户反馈「箭头不跟线」）。
 */
@Composable
internal fun EdgeLayer(
    graph: FlowGraph,
    connectFrom: String?,
    connectCursor: Offset,
    sourceAnchor: (String) -> Offset,
    targetAnchor: (String) -> Offset,
) {
    val lineColor = MaterialTheme.colorScheme.onSurfaceVariant
    val activeColor = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxSize()) {
        val d = density
        fun px(v: Float) = v * d
        fun unitOf(a: Offset, b: Offset): Offset {
            val delta = b - a
            val len = delta.getDistance()
            return if (len < 0.5f) Offset(0f, 1f) else delta / len
        }
        fun pathOf(a: Offset, b: Offset): Path {
            val len = (b - a).getDistance()
            val k = (len * 0.35f).coerceIn(16f, 90f)
            val unit = unitOf(a, b)
            val c1 = a + unit * k
            val c2 = b - unit * k
            return Path().apply {
                moveTo(px(a.x), px(a.y))
                cubicTo(px(c1.x), px(c1.y), px(c2.x), px(c2.y), px(b.x), px(b.y))
            }
        }
        fun drawArrow(tip: Offset, unit: Offset, color: Color) {
            val degrees = atan2(unit.y, unit.x) * 180f / PI.toFloat() - 90f
            rotate(degrees = degrees, pivot = Offset(px(tip.x), px(tip.y))) {
                drawPath(
                    color = color,
                    path = Path().apply {
                        moveTo(px(tip.x), px(tip.y))
                        lineTo(px(tip.x - 5f), px(tip.y - 9f))
                        lineTo(px(tip.x + 5f), px(tip.y - 9f))
                        close()
                    },
                )
            }
        }
        graph.edges.forEach { edge ->
            if (edge.to != FLOW_END && graph.nodes.none { it.id == edge.to }) return@forEach
            val from = sourceAnchor(edge.from)
            val to = targetAnchor(edge.to)
            val color = if (edge.route.isNotBlank()) activeColor else lineColor
            drawPath(color = color, path = pathOf(from, to), style = Stroke(width = 2f * d))
            drawArrow(to, unitOf(from, to), color)
        }
        if (connectFrom != null) {
            val from = sourceAnchor(connectFrom)
            drawPath(
                color = activeColor,
                path = pathOf(from, connectCursor),
                style = Stroke(width = 2f * d, pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f))),
            )
        }
    }
}
