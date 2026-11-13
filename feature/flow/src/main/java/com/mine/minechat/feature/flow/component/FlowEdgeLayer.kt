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
import kotlin.math.max

// 边路由私有尺寸（画布 dp）：出发段 / 进近段（≥ 箭头高 9 × 1.5）/ 圆角 / 侧通道离卡净距
private const val EdgeStem = 24f
private const val EdgeApproach = 16f
private const val EdgeCorner = 10f
private const val EdgeSideClear = 10f
// 四分之一圆弧的三次贝塞尔近似系数
private const val CornerKappa = 0.5523f

// 单位方向（零长守卫 = 竖直向下）
private fun unitOf(a: Offset, b: Offset): Offset {
    val delta = b - a
    val len = delta.getDistance()
    return if (len < 0.5f) Offset(0f, 1f) else delta / len
}

// 边路由 waypoint（画布 dp）：smoothstep 正交折线（对齐 draw.io「rounded」/ React Flow smoothstep——
// 通用流程图事实标准；2026-11-13 弃固定 40dp 贝塞尔：转弯摊成整条对角线、并排拱深 U、
// 箭头与线尾打滑三病同源）。
// 前向（目标顶在源底之下）：竖直出发 → 中缝横移 → 竖直进近，2 个 90° 弯；x 对齐经共线合并退化为直线。
// 平行/回边（目标顶不低于源底）：横移沉到两张卡底之下 → 侧通道（目标卡半宽 + 10dp 之外）上翻 →
//   越顶横移 → 直落端口，4 个弯——「绕行」本身就是逆流信号（流向语义压过弯数），且两卡体均不穿。
internal fun edgeWaypoints(a: Offset, b: Offset): List<Offset> {
    val raw = if (b.y > a.y) {
        val midY = (a.y + b.y) / 2f
        listOf(a, Offset(a.x, midY), Offset(b.x, midY), b)
    } else {
        val jogY = max(a.y + EdgeStem, b.y + FlowNodeH.value + EdgeSideClear)
        val sideX = b.x + (if (b.x >= a.x) 1f else -1f) * (FlowNodeW.value / 2f + EdgeSideClear)
        val overY = b.y - EdgeApproach
        listOf(a, Offset(a.x, jogY), Offset(sideX, jogY), Offset(sideX, overY), Offset(b.x, overY), b)
    }
    // 去零段 + 同向共线合并（x 对齐前向边自然退化为直线；越顶线与深横移同高时侧通道坍缩成 Z）
    val out = mutableListOf(raw.first())
    for (i in 1 until raw.size) {
        val p = raw[i]
        val last = out.last()
        if ((p - last).getDistance() < 0.5f) continue
        if (out.size >= 2 && (unitOf(out[out.size - 2], last) - unitOf(last, p)).getDistance() < 0.01f) {
            out[out.size - 1] = p
        } else {
            out += p
        }
    }
    return out
}

// 边标签落点 = 最长段中点（chip 永远坐在真实线段上，不悬空）。
internal fun edgeLabelPos(a: Offset, b: Offset): Offset {
    val pts = edgeWaypoints(a, b)
    var best = Offset((a.x + b.x) / 2f, (a.y + b.y) / 2f)
    var bestLen = -1f
    for (i in 1 until pts.size) {
        val len = (pts[i] - pts[i - 1]).getDistance()
        if (len > bestLen) {
            bestLen = len
            best = Offset((pts[i].x + pts[i - 1].x) / 2f, (pts[i].y + pts[i - 1].y) / 2f)
        }
    }
    return best
}

// 边绘制层：底出点 → 顶入点 smoothstep 正交圆角折线；箭头方向 = 末段方向（恒竖直向下入港，
// 与端口切线重合——旧版取曲线 85% 弦，弯晚的边箭头会斜着打滑进港）；连接预览为虚线，同一路由。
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

        // 正交折线 + 90° 弯圆角（半径钳相邻半段长，弧永不越段；kappa 三次近似四分之一圆）
        fun pathOf(pts: List<Offset>): Path = Path().apply {
            moveTo(px(pts.first().x), px(pts.first().y))
            for (i in 1 until pts.size - 1) {
                val v1 = unitOf(pts[i - 1], pts[i])
                val v2 = unitOf(pts[i], pts[i + 1])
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
            val pts = edgeWaypoints(from, to)
            if (pts.size < 2) return@forEach
            drawPath(color = color, path = pathOf(pts), style = Stroke(width = 2f * d))
            drawArrow(to, unitOf(pts[pts.size - 2], to), color)
        }
        if (connectFrom != null) {
            val from = sourceAnchor(connectFrom)
            val pts = edgeWaypoints(from, connectCursor)
            if (pts.size >= 2) {
                drawPath(
                    color = activeColor,
                    path = pathOf(pts),
                    style = Stroke(width = 2f * d, pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f))),
                )
            }
        }
    }
}
