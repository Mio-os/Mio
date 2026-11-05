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

// 边绘制层：底出点 → 顶入点三次贝塞尔 S 形曲线，箭头按曲线末端方向旋转；连接预览为虚线。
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

        // S 形曲线的两个控制点（两端竖直各 40dp）。
        fun c1Of(a: Offset): Offset = Offset(a.x, a.y + 40f)
        fun c2Of(b: Offset): Offset = Offset(b.x, b.y - 40f)

        fun pathOf(a: Offset, b: Offset): Path = Path().apply {
            moveTo(px(a.x), px(a.y))
            val c1 = c1Of(a)
            val c2 = c2Of(b)
            cubicTo(px(c1.x), px(c1.y), px(c2.x), px(c2.y), px(b.x), px(b.y))
        }

        // 曲线参数点（三次贝塞尔，t ∈ [0,1]）。
        fun bezierAt(a: Offset, b: Offset, t: Float): Offset {
            val u = 1f - t
            val c1 = c1Of(a)
            val c2 = c2Of(b)
            return a * (u * u * u) + c1 * (3f * u * u * t) + c2 * (3f * u * t * t) + b * (t * t * t)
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
            // 末端方向 = 曲线最后 15% 的弦（端点导数恒竖直，不适用）
            drawArrow(to, unitOf(bezierAt(from, to, 0.85f), to), color)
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
