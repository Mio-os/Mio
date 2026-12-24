package com.mine.mio.feature.chat.history

import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.theme.mioShapes
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.session.HistoryLine
import com.mine.mio.core.domain.session.HistoryPage
import com.mine.mio.core.domain.session.SessionMetrics
import com.mine.mio.core.model.session.SessionEvent
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.roundToInt
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot

private val PanelGap = 12.dp
private val HeroCorner = 22.dp
private val CardCorner = 20.dp
private val HeroPad = 18.dp
private val CardPadH = 16.dp
private val CardPadV = 14.dp
private val StripPadH = 12.dp
private val StripDividerHeight = 28.dp
private val CardBorderWidth = 1.dp
private val BreakdownBarHeight = 8.dp
private val LegendDotSize = 8.dp
private val UnitGap = 6.dp
private val UnitBaseline = 5.dp

@Composable
internal fun StatisticsList(
    page: HistoryPage,
    topInset: Dp = 0.dp,
    bottomInset: Dp = 0.dp,
) {
    if (page.rows.isEmpty()) {
        EmptyStateHint("暂无", Modifier.fillMaxSize())
        return
    }
    val summary = remember(page) { buildSessionSummary(page) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = Dimens.pageSideInset,
            end = Dimens.pageSideInset,
            top = topInset + Dimens.spacingS,
            bottom = bottomInset + Dimens.pageSideInset,
        ),
        verticalArrangement = Arrangement.spacedBy(PanelGap),
    ) {
        item(key = "token-hero") { SessionTokenHeroCard(summary) }
        item(key = "perf-strip") { SessionPerfStripCard(summary) }
        item(key = "detail-card") { SessionDetailCard(summary) }
    }
}

private data class SessionStatsSummary(
    val inputTokens: Long?,
    val outputTokens: Long?,
    val cacheRead: Long?,
    val cacheWrite: Long?,
    val cacheRatio: Double?,
    val lastContext: Long?,
    val firstMs: Long?,
    val speed: Double?,
    val modelMs: Long?,
    val decodeMs: Long?,
    val toolMs: Long?,
    val toolIntervalMs: Long?,
    val waitMs: Long?,
    val retryMs: Long?,
    val compressionMs: Long?,
    val totalActiveMs: Long?,
    val runs: Int,
    val steps: Int,
    val requests: Int,
    val toolCalls: Int,
    val failures: Int,
    val retries: Int,
) {
    val totalTokens: Long?
        get() = if (inputTokens != null || outputTokens != null) (inputTokens ?: 0L) + (outputTokens ?: 0L) else null
}

private fun buildSessionSummary(page: HistoryPage): SessionStatsSummary {
    val s = page.stats
    val totalActiveMs = listOfNotNull(s.requestMs, s.toolMs).takeIf { it.isNotEmpty() }?.sum() ?: s.runMs
    return SessionStatsSummary(
        inputTokens = s.input,
        outputTokens = s.output,
        cacheRead = s.cacheRead,
        cacheWrite = s.cacheWrite,
        cacheRatio = s.cacheRatio,
        lastContext = s.lastContext,
        firstMs = s.firstMs?.toLong(),
        speed = s.speed,
        modelMs = s.requestMs,
        decodeMs = s.decodeMs,
        toolMs = s.toolMs,
        toolIntervalMs = s.intervalMs,
        waitMs = s.waitMs,
        retryMs = s.retryMs,
        compressionMs = s.compressionMs,
        totalActiveMs = totalActiveMs,
        runs = page.runs.count { it.started },
        steps = s.steps,
        requests = s.attempts,
        toolCalls = s.calls,
        failures = s.failures,
        retries = s.retries,
    )
}

@Composable
private fun SessionTokenHeroCard(summary: SessionStatsSummary) {
    val shape = MaterialTheme.mioShapes.shapeFor(HeroCorner)
    val startArgb = MaterialTheme.colorScheme.primaryContainer
        .copy(alpha = 0.50f)
        .compositeOver(MaterialTheme.colorScheme.surfaceContainerLow)
        .toArgb()
    val endArgb = MaterialTheme.colorScheme.surfaceContainerHigh.toArgb()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .diagonalCardGradient(startArgb, endArgb)
            .border(CardBorderWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f), shape)
            .padding(HeroPad),
        verticalArrangement = Arrangement.spacedBy(PanelGap),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
            Text("本会话用量", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.textColors.secondary)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = formatCompactTokens(summary.totalTokens),
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.textColors.link,
                )
                Spacer(Modifier.width(UnitGap))
                Text(
                    text = "tokens",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.textColors.secondary,
                    modifier = Modifier.padding(bottom = UnitBaseline),
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            HeroSubColumn("输入", formatCompactTokens(summary.inputTokens), Modifier.weight(1f))
            HeroSubColumn("输出", formatCompactTokens(summary.outputTokens), Modifier.weight(1f))
            val cacheText = when {
                summary.cacheRead != null && summary.cacheRead > 0L && summary.cacheRatio != null ->
                    "${formatCompactTokens(summary.cacheRead)} (${(summary.cacheRatio * 100.0).roundToInt()}%)"
                summary.cacheRead != null && summary.cacheRead > 0L -> formatCompactTokens(summary.cacheRead)
                else -> "—"
            }
            HeroSubColumn("缓存", cacheText, Modifier.weight(1f))
        }
    }
}

@Composable
private fun HeroSubColumn(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xxs)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.textColors.secondary, maxLines = 1)
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.textColors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SessionPerfStripCard(summary: SessionStatsSummary) {
    val speedText = summary.speed?.let { String.format(java.util.Locale.US, "%.1f t/s", it) } ?: "—"
    MetricStripCard(
        first = "平均首字" to formatDuration(summary.firstMs),
        second = "输出速度" to speedText,
        third = "累计耗时" to formatDuration(summary.totalActiveMs),
    )
}

@Composable
internal fun MetricStripCard(
    first: Pair<String, String>,
    second: Pair<String, String>,
    third: Pair<String, String>,
    modifier: Modifier = Modifier,
    thirdDanger: Boolean = false,
) {
    val shape = MaterialTheme.mioShapes.shapeFor(CardCorner)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null), shape)
            .border(CardBorderWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f), shape)
            .padding(horizontal = StripPadH, vertical = CardPadV),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StripMetricCell(first.first, first.second, Modifier.weight(1f))
        VerticalDivider(
            modifier = Modifier.height(StripDividerHeight),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        )
        StripMetricCell(second.first, second.second, Modifier.weight(1f))
        VerticalDivider(
            modifier = Modifier.height(StripDividerHeight),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        )
        StripMetricCell(third.first, third.second, Modifier.weight(1f), danger = thirdDanger)
    }
}

@Composable
private fun StripMetricCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xxs),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.textColors.secondary,
            maxLines = 1,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = if (danger) MaterialTheme.textColors.danger else MaterialTheme.textColors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SessionDetailCard(summary: SessionStatsSummary) {
    val modelMs = summary.modelMs ?: 0L
    val toolMs = summary.toolIntervalMs ?: summary.toolMs ?: 0L
    val waitMs = (summary.waitMs ?: 0L) + (summary.retryMs ?: 0L) + (summary.compressionMs ?: 0L)
    val rows = buildList {
        summary.modelMs?.let {
            val decode = summary.decodeMs?.let { d -> "（解码 ${formatDuration(d)}）" }.orEmpty()
            add("模型耗时" to "${formatDuration(it)}$decode")
        }
        summary.toolMs?.let {
            val net = summary.toolIntervalMs?.takeIf { n -> n != it }?.let { n -> "（净耗时 ${formatDuration(n)}）" }.orEmpty()
            add("工具耗时" to "${formatDuration(it)}$net")
        }
        if ((summary.waitMs ?: 0L) > 0L) add("审批等待" to formatDuration(summary.waitMs))
        if ((summary.retryMs ?: 0L) > 0L) add("重试退避" to formatDuration(summary.retryMs))
        if ((summary.compressionMs ?: 0L) > 0L) add("压缩耗时" to formatDuration(summary.compressionMs))
        if ((summary.cacheWrite ?: 0L) > 0L) add("缓存写入" to formatInt(summary.cacheWrite))
        summary.lastContext?.let { add("最近上下文" to "${formatInt(it)} tok") }
        val counts = buildList {
            if (summary.runs > 0) add("${summary.runs} 次运行")
            if (summary.requests > 0) add("${summary.requests} 次请求")
            if (summary.toolCalls > 0) add("${summary.toolCalls} 次工具")
        }.joinToString(" · ")
        if (counts.isNotEmpty()) add("执行次数" to counts)
        if (summary.failures > 0 || summary.retries > 0) {
            val issues = buildList {
                if (summary.failures > 0) add("失败 ${summary.failures}")
                if (summary.retries > 0) add("重试 ${summary.retries}")
            }.joinToString(" · ")
            add("异常" to issues)
        }
    }
    if (modelMs + toolMs + waitMs == 0L && rows.isEmpty()) return

    val shape = MaterialTheme.mioShapes.shapeFor(CardCorner)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null), shape)
            .border(CardBorderWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f), shape)
            .padding(horizontal = CardPadH, vertical = CardPadV),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        if (modelMs + toolMs + waitMs > 0L) {
            TimeBreakdownBar(modelMs = modelMs, toolMs = toolMs, waitMs = waitMs)
            if (rows.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            }
        }
        if (rows.isNotEmpty()) {
            FlatKvList(rows)
        }
    }
}

@Composable
internal fun FlatKvList(
    rows: List<Pair<String, String>>,
    dangerLabels: Set<String> = emptySet(),
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        rows.forEachIndexed { index, (label, value) ->
            FlatKvRow(label = label, value = value, danger = label in dangerLabels)
            if (index < rows.lastIndex) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
            }
        }
    }
}

@Composable
internal fun FlatKvRow(label: String, value: String, danger: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.textColors.secondary,
            maxLines = 1,
            softWrap = false,
        )
        Text(
            text = value,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.End,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = if (value.any { it.isDigit() }) FontFamily.Monospace else null,
            color = if (danger) MaterialTheme.textColors.danger else MaterialTheme.textColors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TimeBreakdownBar(modelMs: Long, toolMs: Long, waitMs: Long) {
    val total = (modelMs + toolMs + waitMs).coerceAtLeast(1L).toFloat()
    val modelColor = MaterialTheme.colorScheme.primary
    val toolColor = MaterialTheme.colorScheme.tertiary
    val waitColor = MaterialTheme.colorScheme.outline
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS), modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(BreakdownBarHeight)
                .clip(CircleShape),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xxs),
        ) {
            if (modelMs > 0L) Box(Modifier.weight(modelMs / total).fillMaxHeight().background(modelColor))
            if (toolMs > 0L) Box(Modifier.weight(toolMs / total).fillMaxHeight().background(toolColor))
            if (waitMs > 0L) Box(Modifier.weight(waitMs / total).fillMaxHeight().background(waitColor))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
            if (modelMs > 0L) BreakdownLegend("模型", formatDuration(modelMs), modelColor)
            if (toolMs > 0L) BreakdownLegend("工具", formatDuration(toolMs), toolColor)
            if (waitMs > 0L) BreakdownLegend("等待", formatDuration(waitMs), waitColor)
        }
    }
}

@Composable
private fun BreakdownLegend(label: String, value: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
        Box(Modifier.size(LegendDotSize).clip(CircleShape).background(color))
        Text(
            text = "$label $value",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.textColors.secondary,
            maxLines = 1,
        )
    }
}

private fun Modifier.diagonalCardGradient(startArgb: Int, endArgb: Int): Modifier = drawWithCache {
    val paint = if (size.width > 0f && size.height > 0f) {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
            shader = LinearGradient(0f, 0f, size.width, size.height, startArgb, endArgb, Shader.TileMode.CLAMP)
        }
    } else null
    onDrawBehind {
        if (paint != null) drawContext.canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, paint)
    }
}

@Preview(showBackground = true)
@Composable
private fun SessionStatisticsPreview() {
    val events = listOf(
        SessionEvent(1, 1_730_000_000_000L, "s", "step/start", buildJsonObject { put("runId", "r1"); put("step", 1); put("offsetMs", 0) }),
        SessionEvent(2, 1_730_000_000_800L, "s", "request/first", buildJsonObject { put("runId", "r1"); put("step", 1); put("offsetMs", 800) }),
        SessionEvent(
            3, 1_730_000_003_200L, "s", "request/end",
            buildJsonObject {
                put("runId", "r1"); put("step", 1); put("status", "completed")
                put("durationMs", 3200); put("decodeMs", 2400); put("input", 4800); put("output", 240); put("cacheRead", 3000)
            },
        ),
        SessionEvent(
            4, 1_730_000_003_800L, "s", "tool/dispatch/end",
            buildJsonObject { put("runId", "r1"); put("step", 1); put("startOffsetMs", 3200); put("durationMs", 600) },
        ),
    )
    val metrics = SessionMetrics(events)
    val page = HistoryPage(
        rows = events.mapIndexed { i, e -> HistoryLine("e$i", e) },
        stats = metrics,
        runs = emptyList(),
    )
    MioTheme { StatisticsList(page) }
}
