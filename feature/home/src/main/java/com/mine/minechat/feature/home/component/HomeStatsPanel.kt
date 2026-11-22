package com.mine.minechat.feature.home.component

import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.format.compactNumber
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.home.HomeUiState
import com.mine.minechat.feature.home.R

private val panelGap = 14.dp
private val heroCorner = 24.dp
private val splitCorner = 22.dp
private val heroPaddingV = 26.dp
private val heroPaddingH = 20.dp
private val heroInnerGap = 6.dp
private val heroUnitGap = 6.dp
private val heroUnitBaseline = 6.dp
private val splitPaddingV = 18.dp
private val splitPaddingH = 16.dp
private val splitInnerGap = 4.dp
private val splitDividerHeight = 36.dp
private val borderStrokeWidth = 1.dp

// 主页居中用量看板：居中 Token 主卡 + 双栏分割消息卡
@Composable
internal fun HomeStatsPanel(
    state: HomeUiState,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(panelGap),
    ) {
        HomeTokenHero(state)
        HomeMessageSplitCard(state)
    }
}

@Composable
private fun HomeTokenHero(
    state: HomeUiState,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(heroCorner)
    // 预混合为不透明端点并开启 Skia 硬件抖动（DITHER_FLAG），消除大跨度低色差渐变的 8-bit 色带条纹
    val startArgb = MaterialTheme.colorScheme.primaryContainer
        .copy(alpha = 0.52f)
        .compositeOver(MaterialTheme.colorScheme.surfaceContainerLow)
        .toArgb()
    val endArgb = MaterialTheme.colorScheme.surfaceContainerHigh.toArgb()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .ditheredDiagonalGradient(startArgb, endArgb)
            .border(borderStrokeWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f), shape)
            .padding(horizontal = heroPaddingH, vertical = heroPaddingV),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(heroInnerGap),
        ) {
            Text(
                text = stringResource(R.string.home_stats_today_usage),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.textColors.secondary,
            )
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = statNumberText(state.todayTokens, state.isLoading),
                    style = MaterialTheme.typography.displayMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(heroUnitGap))
                Text(
                    text = stringResource(R.string.home_stats_token_unit),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.textColors.secondary,
                    modifier = Modifier.padding(bottom = heroUnitBaseline),
                )
            }
            Text(
                text = "${stringResource(R.string.home_stats_total_prefix)} " +
                    "${statNumberText(state.totalTokens, state.isLoading)} ${stringResource(R.string.home_stats_token_unit)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.secondary,
            )
        }
    }
}

private fun Modifier.ditheredDiagonalGradient(
    startArgb: Int,
    endArgb: Int,
): Modifier = drawWithCache {
    val paint = if (size.width > 0f && size.height > 0f) {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
            shader = LinearGradient(
                0f,
                0f,
                size.width,
                size.height,
                startArgb,
                endArgb,
                Shader.TileMode.CLAMP,
            )
        }
    } else null
    onDrawBehind {
        if (paint != null) {
            drawContext.canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, paint)
        }
    }
}

@Composable
private fun HomeMessageSplitCard(
    state: HomeUiState,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(splitCorner)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .surface(solidStyle(SchemeColorSlot.SurfaceContainerHigh), shape)
            .border(borderStrokeWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f), shape)
            .padding(horizontal = splitPaddingH, vertical = splitPaddingV),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MessageMetricColumn(
            label = stringResource(R.string.home_stats_today_messages),
            value = statNumberText(state.todayMessages, state.isLoading),
            valueColor = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        VerticalDivider(
            modifier = Modifier.height(splitDividerHeight),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
        )
        MessageMetricColumn(
            label = stringResource(R.string.home_stats_total_messages),
            value = statNumberText(state.totalMessages, state.isLoading),
            valueColor = MaterialTheme.textColors.primary,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun MessageMetricColumn(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(splitInnerGap),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.textColors.secondary,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = valueColor,
        )
    }
}

@Composable
private fun statNumberText(value: Long, isLoading: Boolean): String =
    if (isLoading) stringResource(R.string.home_stats_placeholder) else value.compactNumber()

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun HomeStatsPanelPreview() {
    MineChatTheme {
        HomeStatsPanel(
            state = HomeUiState(
                isLoading = false,
                todayTokens = 1_284_300,
                totalTokens = 8_432_100,
                todayMessages = 23,
                totalMessages = 1_284,
            ),
            modifier = Modifier.padding(16.dp),
        )
    }
}
