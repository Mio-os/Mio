package com.mine.mio.feature.home.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.format.compactNumber
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioBorders
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.dataTrackSurface
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.UsageMetrics
import com.mine.mio.feature.home.HomeRange
import com.mine.mio.feature.home.R
import java.util.Locale
import kotlin.math.roundToInt

private val panelGap = 12.dp
private val rangeTrackPad = 3.dp
private val rangeItemPadV = 6.dp
private val heroCorner = 22.dp
private val splitCorner = 20.dp
private val heroPadH = 18.dp
private val heroPadV = 18.dp
private val heroGap = 12.dp
private val heroUnitGap = 6.dp
private val heroUnitBaseline = 5.dp
private val splitPadH = 12.dp
private val splitPadV = 14.dp
private val splitDividerHeight = 28.dp
private val StatBarTrackHeight = 6.dp
private val StatLegendDotGap = 5.dp
private val StatLegendDotSize = 6.dp

// 主页总览区：时间范围分段切换 + 紧凑 Token 主卡（含输入/输出/缓存拆分）+ 三格核心指标栏
@Composable
internal fun HomeStatsPanel(
    metrics: UsageMetrics,
    range: HomeRange,
    onRangeSelect: (HomeRange) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(panelGap),
    ) {
        HomeRangeSelector(selected = range, onSelect = onRangeSelect)
        HomeTokenHero(metrics = metrics, range = range)
        HomeCoreMetricsStrip(metrics = metrics)
    }
}

@Composable
private fun HomeRangeSelector(
    selected: HomeRange,
    onSelect: (HomeRange) -> Unit,
) {
    val engine = LocalSurfaceEngine.current
    val pillShape = MaterialTheme.mioShapes.pill
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .surface(engine.surface(SurfaceSlot.ControlInset, null), pillShape)
            .padding(rangeTrackPad),
        horizontalArrangement = Arrangement.spacedBy(rangeTrackPad),
    ) {
        HomeRange.entries.forEach { item ->
            val active = item == selected
            val label = when (item) {
                HomeRange.Today -> stringResource(R.string.home_range_today)
                HomeRange.Days7 -> stringResource(R.string.home_range_7d)
                HomeRange.Days30 -> stringResource(R.string.home_range_30d)
                HomeRange.All -> stringResource(R.string.home_range_all)
            }
            val activeMod = if (active) {
                Modifier.surface(engine.surface(SurfaceSlot.ControlRaised, null), pillShape)
            } else {
                Modifier
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .then(activeMod)
                    .clip(pillShape)
                    .clickable(role = Role.Tab, onClick = { onSelect(item) })
                    .padding(vertical = rangeItemPadV),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (active) MaterialTheme.textColors.primary else MaterialTheme.textColors.secondary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun HomeTokenHero(
    metrics: UsageMetrics,
    range: HomeRange,
    modifier: Modifier = Modifier,
) {
    val shape = LocalMioStyleKit.current.shapes.shapeFor(heroCorner)
    val title = when (range) {
        HomeRange.Today -> stringResource(R.string.home_stats_today_usage)
        HomeRange.Days7 -> stringResource(R.string.home_stats_7d_usage)
        HomeRange.Days30 -> stringResource(R.string.home_stats_30d_usage)
        HomeRange.All -> stringResource(R.string.home_stats_all_usage)
    }

    val inputColor = MaterialTheme.styleColors.colorScheme.primary
    val outputColor = MaterialTheme.styleColors.colorScheme.secondary
    val cacheColor = MaterialTheme.styleColors.colorScheme.tertiary
    val cachePct = (metrics.cacheHitRate * 100f).roundToInt()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null), shape)
            .padding(horizontal = heroPadH, vertical = heroPadV),
        verticalArrangement = Arrangement.spacedBy(heroGap),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.textColors.secondary,
                )
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = metrics.totalTokens.compactNumber(),
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.textColors.link,
                    )
                    Spacer(Modifier.width(heroUnitGap))
                    Text(
                        text = stringResource(R.string.home_stats_token_unit),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.textColors.secondary,
                        modifier = Modifier.padding(bottom = heroUnitBaseline),
                    )
                }
            }
            if (metrics.cachedTokens > 0L) {
                Text(
                    text = stringResource(R.string.home_stats_cache_hit, cachePct),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.textColors.primary,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Badge), MaterialTheme.mioShapes.pill)
                        .padding(horizontal = MaterialTheme.mioSpacing.compact, vertical = MaterialTheme.mioSpacing.xs),
                )
            }
        }
        TokenCompositionBar(
            input = metrics.promptTokens,
            output = metrics.completionTokens,
            cached = metrics.cachedTokens,
            inputColor = inputColor,
            outputColor = outputColor,
            cacheColor = cacheColor,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TokenSubColumn(
                label = stringResource(R.string.home_stats_input),
                value = metrics.promptTokens.compactNumber(),
                dotColor = inputColor,
                modifier = Modifier.weight(1f),
            )
            TokenSubColumn(
                label = stringResource(R.string.home_stats_output),
                value = metrics.completionTokens.compactNumber(),
                dotColor = outputColor,
                modifier = Modifier.weight(1f),
            )
            val cacheText = if (metrics.cachedTokens > 0L) {
                "${metrics.cachedTokens.compactNumber()} (${cachePct}%)"
            } else {
                "0"
            }
            TokenSubColumn(
                label = stringResource(R.string.home_stats_cache),
                value = cacheText,
                dotColor = cacheColor,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun TokenCompositionBar(
    input: Long,
    output: Long,
    cached: Long,
    inputColor: Color,
    outputColor: Color,
    cacheColor: Color,
) {
    val total = (input + output + cached).coerceAtLeast(0L)
    val pillShape = MaterialTheme.mioShapes.pill
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(StatBarTrackHeight)
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset), pillShape)
            .clip(pillShape),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xxs),
    ) {
        if (total > 0L) {
            if (input > 0L) {
                Box(Modifier.weight(input.toFloat()).fillMaxHeight().drawBehind { drawRect(inputColor) })
            }
            if (output > 0L) {
                Box(Modifier.weight(output.toFloat()).fillMaxHeight().drawBehind { drawRect(outputColor) })
            }
            if (cached > 0L) {
                Box(Modifier.weight(cached.toFloat()).fillMaxHeight().drawBehind { drawRect(cacheColor) })
            }
        }
    }
}

@Composable
private fun TokenSubColumn(
    label: String,
    value: String,
    dotColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xxs),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(StatLegendDotGap),
        ) {
            Box(
                modifier = Modifier
                    .size(StatLegendDotSize)
                    .drawBehind { drawCircle(dotColor) },
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.textColors.secondary,
                maxLines = 1,
            )
        }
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
private fun HomeCoreMetricsStrip(
    metrics: UsageMetrics,
    modifier: Modifier = Modifier,
) {
    val engine = LocalSurfaceEngine.current
    val shape = LocalMioStyleKit.current.shapes.shapeFor(splitCorner)
    val dividerColor = engine.dividerColor()
    val speedOrTtftLabel: String
    val speedOrTtftValue: String
    if (metrics.tokensPerSec >= 0.1) {
        speedOrTtftLabel = stringResource(R.string.home_stats_speed)
        speedOrTtftValue = String.format(Locale.US, "%.1f t/s", metrics.tokensPerSec)
    } else if (metrics.avgTtftMs > 0L) {
        speedOrTtftLabel = stringResource(R.string.home_stats_ttft)
        speedOrTtftValue = String.format(Locale.US, "%.2fs", metrics.avgTtftMs / 1000.0)
    } else {
        speedOrTtftLabel = stringResource(R.string.home_stats_speed)
        speedOrTtftValue = stringResource(R.string.home_stats_placeholder)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .surface(engine.surface(SurfaceSlot.Card, null), shape)
            .padding(horizontal = splitPadH, vertical = splitPadV),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompactMetricCell(
            label = stringResource(R.string.home_stats_messages),
            value = metrics.totalMessages.compactNumber(),
            modifier = Modifier.weight(1f),
        )
        val dividerSurface = dataTrackSurface(dividerColor)
        val dividerWidth = MaterialTheme.mioBorders.hairline
        Box(
            modifier = Modifier
                .width(dividerWidth)
                .height(splitDividerHeight)
                .surface(dividerSurface, RectangleShape),
        )
        CompactMetricCell(
            label = stringResource(R.string.home_stats_requests),
            value = metrics.requestCount.compactNumber(),
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier
                .width(dividerWidth)
                .height(splitDividerHeight)
                .surface(dividerSurface, RectangleShape),
        )
        CompactMetricCell(
            label = speedOrTtftLabel,
            value = speedOrTtftValue,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun CompactMetricCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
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
            color = MaterialTheme.textColors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun HomeStatsPanelPreview() {
    MioTheme {
        HomeStatsPanel(
            metrics = UsageMetrics(
                promptTokens = 920_000,
                completionTokens = 364_300,
                cachedTokens = 410_000,
                userMessages = 23,
                assistantMessages = 23,
                requestCount = 31,
                modelTimeMs = 8_200,
            ),
            range = HomeRange.Today,
            onRangeSelect = {},
            modifier = Modifier.padding(16.dp),
        )
    }
}
