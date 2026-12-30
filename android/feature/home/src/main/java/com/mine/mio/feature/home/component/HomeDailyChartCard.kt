package com.mine.mio.feature.home.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.format.compactNumber
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.DailyUsagePoint
import com.mine.mio.feature.home.HomeTrendMetric
import com.mine.mio.feature.home.HomeTrendWindow
import com.mine.mio.feature.home.R

private val chartCardCorner = 22.dp
private val chartCardPad = 16.dp
private val chartSectionGap = 10.dp
private val chartCanvasHeight = 156.dp
private val chartBarMinHeight = 3.dp
private val chartBarMinWidth = 3.dp
private val chartBarMaxWidth = 24.dp
private val chartBarCorner = 5.dp
private val chartPeakLabelMinHeight = 16.dp
private val chartPeakLabelGap = 5.dp
private val chartDotRadius = 3.dp
private val chipPadH = 10.dp
private val chipPadV = 4.dp
private val chipTrackPad = 2.dp
private val emptyChartPadV = 28.dp

// 按天趋势柱状图卡：纯 Canvas 自绘，支持 7天/30天 × Token/消息 切换，点击或滑动柱子查看当日精确值。
@Composable
internal fun HomeDailyChartCard(
    points: List<DailyUsagePoint>,
    metric: HomeTrendMetric,
    window: HomeTrendWindow,
    onMetricSelect: (HomeTrendMetric) -> Unit,
    onWindowSelect: (HomeTrendWindow) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = LocalMioStyleKit.current.shapes.shapeFor(chartCardCorner)
    val values = remember(points, metric) {
        points.map { if (metric == HomeTrendMetric.Tokens) it.totalTokens else it.totalMessages }
    }
    val hasData = values.any { it > 0L }
    val defaultIndex = remember(points, values) {
        values.indexOfLast { it > 0L }.takeIf { it >= 0 } ?: (points.lastIndex.coerceAtLeast(0))
    }
    var selectedIndex by remember(points.firstOrNull()?.day, points.lastOrNull()?.day, points.size, window) {
        mutableIntStateOf(defaultIndex)
    }
    val safeIndex = selectedIndex.coerceIn(0, (points.lastIndex).coerceAtLeast(0))
    val activePoint = points.getOrNull(safeIndex)
    val activeValue = values.getOrNull(safeIndex) ?: 0L
    val avgValue = remember(values) {
        if (values.isEmpty()) 0L else values.sum() / values.size
    }

    val chartAnimSpec = mioTween<Float>(durationMillis = 220, easing = FastOutSlowInEasing)
    val instantCut = LocalReducedMotion.current ||
        LocalMioStyleKit.current.tokens.motion.paradigm == MotionParadigm.Instant
    val animProgress = remember { Animatable(1f) }
    LaunchedEffect(metric, window, instantCut) {
        if (instantCut) {
            animProgress.snapTo(1f)
        } else {
            animProgress.snapTo(0.35f)
            animProgress.animateTo(1f, chartAnimSpec)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null), shape)
            .padding(chartCardPad),
        verticalArrangement = Arrangement.spacedBy(chartSectionGap),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
        ) {
            Text(
                text = stringResource(R.string.home_trend_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.textColors.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.sm)) {
                MiniSwitchPill(
                    firstLabel = stringResource(R.string.home_trend_tokens),
                    secondLabel = stringResource(R.string.home_trend_messages),
                    secondSelected = metric == HomeTrendMetric.Messages,
                    onFirstClick = { onMetricSelect(HomeTrendMetric.Tokens) },
                    onSecondClick = { onMetricSelect(HomeTrendMetric.Messages) },
                )
                MiniSwitchPill(
                    firstLabel = stringResource(R.string.home_range_7d),
                    secondLabel = stringResource(R.string.home_range_30d),
                    secondSelected = window == HomeTrendWindow.Days30,
                    onFirstClick = { onWindowSelect(HomeTrendWindow.Days7) },
                    onSecondClick = { onWindowSelect(HomeTrendWindow.Days30) },
                )
            }
        }

        if (!hasData || points.isEmpty()) {
            EmptyStateHint(
                text = stringResource(R.string.home_empty),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = emptyChartPadV),
            )
        } else {
            val unit = if (metric == HomeTrendMetric.Tokens) {
                stringResource(R.string.home_stats_token_unit)
            } else {
                stringResource(R.string.home_trend_msg_unit)
            }
            if (activePoint != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "${shortDayLabel(activePoint.day)} · ${activeValue.compactNumber()} $unit",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.textColors.link,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(R.string.home_trend_avg, avgValue.compactNumber()),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.textColors.tertiary,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            val maxVal = values.maxOrNull()?.coerceAtLeast(1L) ?: 1L
            val activeColor = MaterialTheme.styleColors.colorScheme.primary
            val idleColor = MaterialTheme.styleColors.colorScheme.primary.copy(alpha = 0.28f)
            val zeroColor = MaterialTheme.styleColors.colorScheme.outlineVariant.copy(alpha = 0.35f)
            val gridColor = MaterialTheme.styleColors.colorScheme.outlineVariant.copy(alpha = 0.35f)
            val avgLineColor = MaterialTheme.styleColors.colorScheme.primary.copy(alpha = 0.38f)
            val guideColor = MaterialTheme.styleColors.colorScheme.primary.copy(alpha = 0.16f)
            var peakLabelHeightPx by remember { mutableIntStateOf(0) }

            Box(modifier = Modifier.fillMaxWidth()) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(chartCanvasHeight)
                        .pointerInput(points, window) {
                            detectTapGestures { offset ->
                                if (points.isNotEmpty() && size.width > 0) {
                                    selectedIndex = ((offset.x / size.width) * points.size).toInt()
                                        .coerceIn(0, points.lastIndex)
                                }
                            }
                        }
                        .pointerInput(points, window) {
                            detectHorizontalDragGestures { change, _ ->
                                if (points.isNotEmpty() && size.width > 0) {
                                    selectedIndex = ((change.position.x / size.width) * points.size).toInt()
                                        .coerceIn(0, points.lastIndex)
                                }
                            }
                        },
                ) {
                    val count = values.size
                    val dotR = chartDotRadius.toPx()
                    val vertical = computeChartVerticalLayout(
                        canvasHeightPx = size.height,
                        peakLabelHeightPx = maxOf(peakLabelHeightPx.toFloat(), chartPeakLabelMinHeight.toPx()),
                        labelGapPx = chartPeakLabelGap.toPx(),
                        dotRadiusPx = dotR,
                    )
                    val topPadPx = vertical.plotTopPx
                    val plotHeight = vertical.plotHeightPx
                    val slotW = size.width / count.toFloat()
                    val barW = computeChartBarWidth(
                        canvasWidthPx = size.width,
                        count = count,
                        minBarWidthPx = chartBarMinWidth.toPx(),
                        maxBarWidthPx = chartBarMaxWidth.toPx(),
                    )
                    val minBarH = chartBarMinHeight.toPx()
                    val radius = CornerRadius(chartBarCorner.toPx(), chartBarCorner.toPx())
                    val progress = animProgress.value

                    // 顶部刻度线 & 日均虚线参考线
                    drawLine(gridColor, Offset(0f, topPadPx), Offset(size.width, topPadPx), strokeWidth = 1f)
                    if (avgValue > 0L) {
                        val avgY = size.height - plotHeight * (avgValue.toFloat() / maxVal.toFloat()).coerceIn(0f, 1f)
                        drawLine(
                            color = avgLineColor,
                            start = Offset(0f, avgY),
                            end = Offset(size.width, avgY),
                            strokeWidth = 1.5f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f),
                        )
                    }

                    values.forEachIndexed { idx, v ->
                        val ratio = ((v.toFloat() / maxVal.toFloat()) * progress).coerceIn(0f, 1f)
                        val barH = if (v <= 0L) minBarH else (plotHeight * ratio).coerceAtLeast(minBarH * 2f).coerceAtMost(plotHeight)
                        val left = idx * slotW + (slotW - barW) / 2f
                        val top = size.height - barH
                        val isSelected = idx == safeIndex
                        if (isSelected && v > 0L) {
                            val cx = left + barW / 2f
                            if (top > topPadPx) {
                                drawLine(guideColor, Offset(cx, topPadPx), Offset(cx, top), strokeWidth = 1.5f)
                            }
                            val dotCenterY = (top - dotR * 1.8f).coerceAtLeast(vertical.minDotCenterYPx)
                            drawCircle(activeColor, radius = dotR, center = Offset(cx, dotCenterY))
                        }
                        val color = when {
                            v <= 0L -> zeroColor
                            isSelected -> activeColor
                            else -> idleColor
                        }
                        drawRoundRect(
                            color = color,
                            topLeft = Offset(left, top),
                            size = Size(barW, barH),
                            cornerRadius = radius,
                        )
                    }
                }
                Text(
                    text = maxVal.compactNumber(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.textColors.tertiary,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .onSizeChanged { peakLabelHeightPx = it.height },
                )
            }

            ChartAxisLabels(points = points)
        }
    }
}

@Composable
private fun ChartAxisLabels(points: List<DailyUsagePoint>) {
    if (points.size <= 7) {
        Row(modifier = Modifier.fillMaxWidth()) {
            points.forEach { pt ->
                Text(
                    text = shortDayLabel(pt.day),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.textColors.tertiary,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        return
    }
    val labelIndices = remember(points.size) {
        listOf(0, points.size / 3, (points.size * 2) / 3, points.lastIndex).distinct()
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        labelIndices.forEach { idx ->
            Text(
                text = shortDayLabel(points[idx].day),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.textColors.tertiary,
                maxLines = 1,
            )
        }
    }
}

// 纵向留空几何：为顶部峰值标签（如 55.4k）与最高柱顶指示圆点保留严格不重叠的呼吸区。
internal data class ChartVerticalLayout(
    val plotTopPx: Float,
    val plotHeightPx: Float,
    val minDotCenterYPx: Float,
)

internal fun computeChartVerticalLayout(
    canvasHeightPx: Float,
    peakLabelHeightPx: Float,
    labelGapPx: Float,
    dotRadiusPx: Float,
): ChartVerticalLayout {
    if (canvasHeightPx <= 0f) {
        return ChartVerticalLayout(plotTopPx = 0f, plotHeightPx = 1f, minDotCenterYPx = dotRadiusPx.coerceAtLeast(0f))
    }
    val safeLabelH = peakLabelHeightPx.coerceAtLeast(0f)
    val safeGap = labelGapPx.coerceAtLeast(0f)
    val safeDotR = dotRadiusPx.coerceAtLeast(0f)
    // 选中指示圆点中心 = barTop - 1.8r，圆点上沿 = barTop - 2.8r；预留 label + gap + 2.8r 彻底消除重叠
    val requiredHeadroom = safeLabelH + safeGap + safeDotR * 2.8f
    val maxHeadroom = (canvasHeightPx * 0.45f).coerceAtLeast(0f)
    val plotTopPx = requiredHeadroom.coerceAtMost(maxHeadroom)
    val plotHeightPx = (canvasHeightPx - plotTopPx).coerceAtLeast(1f)
    val minDotCenterYPx = (safeLabelH + safeGap + safeDotR)
        .coerceAtMost((plotTopPx - safeDotR).coerceAtLeast(safeDotR))
    return ChartVerticalLayout(
        plotTopPx = plotTopPx,
        plotHeightPx = plotHeightPx,
        minDotCenterYPx = minDotCenterYPx,
    )
}

// 单柱宽度计算：保底最小可见宽、强制上限防单日或宽屏下柱条过度膨胀。
internal fun computeChartBarWidth(
    canvasWidthPx: Float,
    count: Int,
    minBarWidthPx: Float,
    maxBarWidthPx: Float,
): Float {
    if (canvasWidthPx <= 0f || count <= 0) return minBarWidthPx
    val slotW = canvasWidthPx / count.toFloat()
    val gap = (slotW * if (count <= 7) 0.34f else 0.28f).coerceAtLeast(2f)
    return (slotW - gap).coerceIn(minBarWidthPx, maxBarWidthPx.coerceAtLeast(minBarWidthPx))
}

@Composable
internal fun MiniSwitchPill(
    firstLabel: String,
    secondLabel: String,
    secondSelected: Boolean,
    onFirstClick: () -> Unit,
    onSecondClick: () -> Unit,
) {
    val pillShape = MaterialTheme.mioShapes.pill
    Row(
        modifier = Modifier
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null), pillShape)
            .clip(pillShape)
            .padding(chipTrackPad),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MiniSwitchOption(firstLabel, selected = !secondSelected, onClick = onFirstClick)
        MiniSwitchOption(secondLabel, selected = secondSelected, onClick = onSecondClick)
    }
}

@Composable
private fun MiniSwitchOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val pillShape = MaterialTheme.mioShapes.pill
    val activeMod = if (selected) {
        Modifier.surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlRaised, null), pillShape)
    } else {
        Modifier
    }
    Box(
        modifier = Modifier
            .then(activeMod)
            .clip(pillShape)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = chipPadH, vertical = chipPadV),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) MaterialTheme.textColors.primary else MaterialTheme.textColors.secondary,
            maxLines = 1,
            softWrap = false,
        )
    }
}

private fun shortDayLabel(day: String): String =
    if (day.length >= 10) day.substring(5, 10) else day

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun HomeDailyChartCardPreview() {
    MioTheme {
        HomeDailyChartCard(
            points = listOf(
                DailyUsagePoint("2026-11-22", 210_000, 80_000, 0, 10, 10, 12),
                DailyUsagePoint("2026-11-23", 450_000, 170_000, 0, 18, 18, 24),
                DailyUsagePoint("2026-11-24", 0, 0, 0, 0, 0, 0),
                DailyUsagePoint("2026-11-25", 720_000, 260_000, 0, 26, 27, 36),
                DailyUsagePoint("2026-11-26", 510_000, 190_000, 0, 16, 16, 20),
                DailyUsagePoint("2026-11-27", 890_000, 320_000, 0, 30, 31, 41),
                DailyUsagePoint("2026-11-28", 640_000, 240_000, 0, 22, 22, 29),
            ),
            metric = HomeTrendMetric.Tokens,
            window = HomeTrendWindow.Days7,
            onMetricSelect = {},
            onWindowSelect = {},
            modifier = Modifier.padding(16.dp),
        )
    }
}
