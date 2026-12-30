package com.mine.mio.feature.datadetails.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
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
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors

// 圆环图专属尺寸（仅本文件使用，私有集中）
private val DonutRingThickness = 20.dp       // 环厚（直径 200 时约 1:10，接近系统存储页观感）
// 相邻弧端点角距，兼作小段保底跨度（几何推演 → design/demo/donut.html）
private val DonutSegmentGapDegrees = 15f
private val DonutDotSweepDegrees = 0.01f     // 小段退化圆点：0.01° 扫角 + 圆帽 ≈ 完整圆豆（直径=环厚）
private val DonutEntranceDurationMs = 600    // 入场展开动画时长

// 三块环段的语义色（文本蓝 / 图片绿 / 文件橙），统一取自扩展色板
@Composable internal fun storageTextColor(): Color = MaterialTheme.extendColors.blue6
@Composable internal fun storageImageColor(): Color = MaterialTheme.extendColors.green6
@Composable internal fun storageDocumentColor(): Color = MaterialTheme.extendColors.orange6

// 通用圆环图：按字节占比描环 + 环心两行文字；入场展开动画，全零画主题容器空环。
@Composable
internal fun StorageDonutChart(
    segments: List<PieSegment>,
    centerTitle: String,
    centerLabel: String,
    modifier: Modifier = Modifier,
) {
    val total = segments.sumOf { it.bytes }
    val emptyRingColor = MaterialTheme.styleColors.colorScheme.surfaceContainerHigh
    // 入场动画：进度 0→1，乘进每段扫角实现整环展开
    val entranceSpec = mioTween<Float>(DonutEntranceDurationMs, easing = FastOutSlowInEasing)
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, entranceSpec)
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
                drawEmptyRing(color = emptyRingColor, strokePx = strokePx, topLeft = topLeft, arcBounds = arcBounds)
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

// 全零空环：整圈主题容器色描边
private fun DrawScope.drawEmptyRing(color: Color, strokePx: Float, topLeft: Offset, arcBounds: Size) {
    drawArc(
        color = color,
        startAngle = 0f,
        sweepAngle = 360f,
        useCenter = false,
        topLeft = topLeft,
        size = arcBounds,
        style = Stroke(width = strokePx),
    )
}

// 逐段描环：扫角乘入场进度；单非零段闭合整圆，多段圆帽留缝、小段保底角预算。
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
    // 角度预算：小段抬到保底跨度后全环归一，预算总和恒 360
    val rawSweeps = live.map { 360f * it.bytes / total }
    val spans = rawSweeps.map { it.coerceAtLeast(DonutSegmentGapDegrees) }
    val spanScale = 360f / spans.sum()

    var startAngle = -90f
    live.forEachIndexed { index, segment ->
        val span = spans[index] * spanScale
        if (span <= DonutSegmentGapDegrees) {
            // 小段退化：预算段中点画圆点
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

// 环心两行文字：标题（全零时占位「—」）+ 副标
@Composable
private fun DonutCenterText(total: Long, centerTitle: String, centerLabel: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = if (total > 0L) centerTitle else "—",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.textColors.primary,
        )
        Text(
            text = centerLabel,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.textColors.secondary,
        )
    }
}

// 环段数据（字节 → 颜色）
internal data class PieSegment(val bytes: Long, val color: Color)

@Preview(showBackground = true)
@Composable
private fun StorageDonutChartPreview() {
    MioTheme {
        StorageDonutChart(
            segments = listOf(
                PieSegment(3_500_000, storageTextColor()),
                PieSegment(1_200_000, storageImageColor()),
                PieSegment(800_000, storageDocumentColor()),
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
    MioTheme {
        StorageDonutChart(
            segments = listOf(PieSegment(0L, storageTextColor())),
            centerTitle = "0 B",
            centerLabel = "总占用",
            modifier = Modifier.size(200.dp),
        )
    }
}

// 单段 100% = 无缝闭合整圆
@Preview(showBackground = true)
@Composable
private fun StorageDonutChartSinglePreview() {
    MioTheme {
        StorageDonutChart(
            segments = listOf(
                PieSegment(5_500_000, storageTextColor()),
                PieSegment(0L, storageImageColor()),
                PieSegment(0L, storageDocumentColor()),
            ),
            centerTitle = "5.5 MB",
            centerLabel = "总占用",
            modifier = Modifier.size(200.dp),
        )
    }
}

// 极端占比 90/8/2：2% 小段退化为圆点
@Preview(showBackground = true)
@Composable
private fun StorageDonutChartTinySegmentPreview() {
    MioTheme {
        StorageDonutChart(
            segments = listOf(
                PieSegment(4_950_000, storageTextColor()),
                PieSegment(440_000, storageImageColor()),
                PieSegment(110_000, storageDocumentColor()),
            ),
            centerTitle = "5.5 MB",
            centerLabel = "总占用",
            modifier = Modifier.size(200.dp),
        )
    }
}

// 极端悬殊占比：小段保底角预算仍整颗可见
@Preview(showBackground = true)
@Composable
private fun StorageDonutChartExtremeRatioPreview() {
    MioTheme {
        StorageDonutChart(
            segments = listOf(
                PieSegment(1_843, storageTextColor()),
                PieSegment(2_621_440, storageImageColor()),
                PieSegment(0L, storageDocumentColor()),
            ),
            centerTitle = "2.5 MB",
            centerLabel = "总占用",
            modifier = Modifier.size(200.dp),
        )
    }
}
