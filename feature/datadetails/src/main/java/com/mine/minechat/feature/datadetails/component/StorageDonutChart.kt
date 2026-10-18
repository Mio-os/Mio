package com.mine.minechat.feature.datadetails.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.MineChatTheme

// 圆环图专属尺寸（仅本文件使用，私有集中）
private val DonutRingThickness = 20.dp       // 环厚（直径 200 时约 1:10，接近系统存储页观感）
// 相邻弧端点角距（方案 A，2026-10-10 用户选定）：圆帽凸出 = 半环厚 10dp ÷ 中线半径 90dp ≈ 6.4°/端，
// 角距 < 2×6.4°≈13° 时圆帽互相重叠咬色（原 3° 缝即此病）；取 15° → 帽间仍剩 ≈3.5dp 可见真缝。
// 同值兼作小段保底跨度（2026-10-18 角度预算制）：豆子占真角预算参与留缝。
// 几何推演与四组对比 → design/demo/donut.html
private val DonutSegmentGapDegrees = 15f
private val DonutDotSweepDegrees = 0.01f     // 小段退化圆点：0.01° 扫角 + 圆帽 ≈ 完整圆豆（直径=环厚）
private val DonutEntranceDurationMs = 600    // 入场展开动画时长

// 三块环段的固定语义色（文本蓝 / 图片绿 / 文件黄），与主页面气泡着色共用。
internal val StorageTextColor = Color(0xFF1F6FEB)
internal val StorageImageColor = Color(0xFF34A853)
internal val StorageDocumentColor = Color(0xFFF9AB00)
// 空数据浅灰环
internal val StorageEmptyColor = Color(0xFFE6E8EF)

/**
 * 通用圆环图：按各扇区字节占比分角度描环（Stroke），环心显示 [centerTitle] / [centerLabel]
 * 两行文字；首次出现时整环 0°→360° 展开动画。全零时画整圈浅灰空环、环心标题占位「—」。
 * **留缝几何（方案 A，2026-10-10 用户选定）**：单非零段 = 无缝闭合整圆；多段 = 15° 端点角距
 * + 全圆帽（圆帽互不镶嵌、帽间留可见真缝）；小段退化为居中圆点且保底 15° 角预算
 * （角度预算制：大段按比例让角、豆沿起算缩让，极端占比下真缝不灭）。
 * 2026-09-26 ④ A批拆包：绘制段下沉 DrawScope 私有扩展 [drawEmptyRing] / [drawDonutSegments]
 * （几何求值留在主件 Canvas 内），环心两行文字拆 [DonutCenterText]。
 */
@Composable
internal fun StorageDonutChart(
    segments: List<PieSegment>,
    centerTitle: String,
    centerLabel: String,
    modifier: Modifier = Modifier,
) {
    val total = segments.sumOf { it.bytes }
    // 入场动画：进度 0→1，乘进每段扫角实现整环展开
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(DonutEntranceDurationMs, easing = FastOutSlowInEasing))
    }

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val strokePx = DonutRingThickness.toPx()
            // 描边路径沿环中线：内缩半个环厚，圆帽/留缝才不会被裁到画布外
            val arcSize = size.minDimension - strokePx
            val topLeft = Offset(
                (size.width - arcSize) / 2f,
                (size.height - arcSize) / 2f,
            )
            val arcBounds = Size(arcSize, arcSize)

            if (total <= 0L) {
                drawEmptyRing(strokePx = strokePx, topLeft = topLeft, arcBounds = arcBounds)
                return@Canvas
            }
            drawDonutSegments(
                segments = segments,
                total = total,
                progress = progress.value,
                strokePx = strokePx,
                topLeft = topLeft,
                arcBounds = arcBounds,
            )
        }
        DonutCenterText(total = total, centerTitle = centerTitle, centerLabel = centerLabel)
    }
}

/** 全零空环：整圈浅灰描边（360°）。 */
private fun DrawScope.drawEmptyRing(strokePx: Float, topLeft: Offset, arcBounds: Size) {
    drawArc(
        color = StorageEmptyColor,
        startAngle = 0f,
        sweepAngle = 360f,
        useCenter = false,
        topLeft = topLeft,
        size = arcBounds,
        style = Stroke(width = strokePx),
    )
}

/**
 * 逐段描环：扫角乘入场进度 [progress]（0→1 整环展开），自 -90° 起顺时针。
 * 单非零段特判闭合整圆（无相邻扇区 ⇒ 留缝失去存在理由；Butt 帽首尾同点无痕——
 * 修复原 357° 破环顶部 ≈0.3dp 凹口）；多段全圆帽 + [DonutSegmentGapDegrees] 角距。
 * **角度预算（2026-10-18 修复极端占比缝消失）**：raw 按 byte 精确分角后，小段先抬到
 * [DonutSegmentGapDegrees] 保底跨度、再全环归一回 360（大段让出的量恰 = 小段抬高的量）——
 * 豆子占有真实角预算、邻段从「豆沿」而非「字节边界」缩让，帽间恒有真缝
 * （旧法 1.8KB 文本 vs 2.5MB 图片时文本 0.25°、绿弧两顶圆帽直接咬进蓝豆两侧，缝为零）。
 */
private fun DrawScope.drawDonutSegments(
    segments: List<PieSegment>,
    total: Long,
    progress: Float,
    strokePx: Float,
    topLeft: Offset,
    arcBounds: Size,
) {
    val live = segments.filter { it.bytes > 0L }
    if (live.size == 1) {
        drawArc(
            color = live[0].color,
            startAngle = -90f,
            sweepAngle = 360f * progress,
            useCenter = false,
            topLeft = topLeft,
            size = arcBounds,
            style = Stroke(width = strokePx),
        )
        return
    }
    // 角度预算：无小段时 spans 即 raw（归一因子 = 1，行为与旧法逐字节一致）；
    // 有小段时大段按比例让角，预算总和恒 360
    val rawSweeps = live.map { 360f * it.bytes / total }
    val spans = rawSweeps.map { it.coerceAtLeast(DonutSegmentGapDegrees) }
    val spanScale = 360f / spans.sum()

    var startAngle = -90f
    live.forEachIndexed { index, segment ->
        val span = spans[index] * spanScale
        if (span <= DonutSegmentGapDegrees) {
            // 小段退化：预算段中点圆点（动画期随 startAngle 推进就位）；
            // 判据用归一后 span（大段被挤到 ≤ 缝宽时同样退豆，绝不整段消失）
            if (progress > 0f) {
                drawArc(
                    color = segment.color,
                    startAngle = startAngle + span * progress / 2f,
                    sweepAngle = DonutDotSweepDegrees,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcBounds,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )
            }
        } else {
            val gap = DonutSegmentGapDegrees / 2f
            val sweep = (span - gap * 2f) * progress
            if (sweep > 0f) {
                drawArc(
                    color = segment.color,
                    startAngle = startAngle + gap,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcBounds,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )
            }
        }
        startAngle += span * progress
    }
}

/** 环心两行文字：标题（全零时占位「—」）+ 副标。 */
@Composable
private fun DonutCenterText(total: Long, centerTitle: String, centerLabel: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = if (total > 0L) centerTitle else "—",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = centerLabel,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// 环段数据（字节 → 颜色）
internal data class PieSegment(val bytes: Long, val color: Color)

@Preview(showBackground = true)
@Composable
private fun StorageDonutChartPreview() {
    MineChatTheme {
        StorageDonutChart(
            segments = listOf(
                PieSegment(3_500_000, StorageTextColor),
                PieSegment(1_200_000, StorageImageColor),
                PieSegment(800_000, StorageDocumentColor),
            ),
            centerTitle = "5.5 MB",
            centerLabel = "总占用",
            modifier = Modifier.size(200.dp),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun StorageDonutChartEmptyPreview() {
    MineChatTheme {
        StorageDonutChart(
            segments = listOf(PieSegment(0L, StorageTextColor)),
            centerTitle = "0 B",
            centerLabel = "总占用",
            modifier = Modifier.size(200.dp),
        )
    }
}

/** 单段 100% = 无缝闭合整圆（方案 A 特判，2026-10-10）。 */
@Preview(showBackground = true)
@Composable
private fun StorageDonutChartSinglePreview() {
    MineChatTheme {
        StorageDonutChart(
            segments = listOf(
                PieSegment(5_500_000, StorageTextColor),
                PieSegment(0L, StorageImageColor),
                PieSegment(0L, StorageDocumentColor),
            ),
            centerTitle = "5.5 MB",
            centerLabel = "总占用",
            modifier = Modifier.size(200.dp),
        )
    }
}

/** 极端占比 90/8/2：2% 段（7.2° ≤ 15° 缝宽）退化为圆点（方案 A 配套规则）。 */
@Preview(showBackground = true)
@Composable
private fun StorageDonutChartTinySegmentPreview() {
    MineChatTheme {
        StorageDonutChart(
            segments = listOf(
                PieSegment(4_950_000, StorageTextColor),
                PieSegment(440_000, StorageImageColor),
                PieSegment(110_000, StorageDocumentColor),
            ),
            centerTitle = "5.5 MB",
            centerLabel = "总占用",
            modifier = Modifier.size(200.dp),
        )
    }
}

/** 极端悬殊 0.07% vs 99.93%（1.8KB 文本 vs 2.5MB 图片）：小段保底 15° 角预算——蓝豆整颗可见、绿弧两帽与豆沿之间真缝 ≈3dp。 */
@Preview(showBackground = true)
@Composable
private fun StorageDonutChartExtremeRatioPreview() {
    MineChatTheme {
        StorageDonutChart(
            segments = listOf(
                PieSegment(1_843, StorageTextColor),
                PieSegment(2_621_440, StorageImageColor),
                PieSegment(0L, StorageDocumentColor),
            ),
            centerTitle = "2.5 MB",
            centerLabel = "总占用",
            modifier = Modifier.size(200.dp),
        )
    }
}
