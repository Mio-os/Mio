package com.mine.mio.core.designsystem.component

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.mioDurationMillis
import com.mine.mio.core.designsystem.theme.styleColors

// 微光占位私有参数（集中声明，见 design/claude/ui-rules.md §3.7）
// 一轮扫过（左→右）的毫秒数
private const val ShimmerSweepMillis = 1400
// 高光带宽度占盒宽比例
private const val ShimmerBandFraction = 0.6f
// 高光峰值透明度：浅色主题下灰底上提亮、深色主题下暗底上扫光，两态通用
private const val ShimmerHighlightAlpha = 0.28f

// 微光占位块（骨架屏样式，Instant / 减动效 / 退后台时停止循环扫光）：灰底 + 主题高光带从左往右循环扫过；
// 尺寸由调用方 modifier 决定，本组件只管绘制不做测量
@Composable
fun ShimmerBox(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.medium,
) {
    val sweepDurationMs = mioDurationMillis(ShimmerSweepMillis)
    val animate = !LocalReducedMotion.current && LocalNavForeground.current && sweepDurationMs > 0
    val progressState = if (animate) {
        val transition = rememberInfiniteTransition(label = "shimmer")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(sweepDurationMs, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "shimmerProgress",
        )
    } else {
        null
    }
    val base = MaterialTheme.styleColors.colorScheme.surfaceContainerHighest
    val highlight = MaterialTheme.styleColors.colorScheme.surfaceBright
    val brushColors = remember(highlight) {
        listOf(Color.Transparent, highlight.copy(alpha = ShimmerHighlightAlpha), Color.Transparent)
    }
    Box(
        modifier = modifier
            .clip(shape)
            .drawBehind { drawRect(base) }
            .then(
                if (progressState != null) {
                    Modifier.drawWithCache {
                        val band = size.width * ShimmerBandFraction
                        val unitBrush = Brush.linearGradient(
                            colors = brushColors,
                            start = Offset(0f, size.height),
                            end = Offset(band, 0f),
                        )
                        onDrawBehind {
                            val start = progressState.value * (size.width + band) - band
                            translate(left = start) {
                                drawRect(
                                    brush = unitBrush,
                                    size = androidx.compose.ui.geometry.Size(band, size.height),
                                )
                            }
                        }
                    }
                } else {
                    Modifier
                },
            ),
    )
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun ShimmerBoxPreview() {
    MioTheme {
        ShimmerBox(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp),
        )
    }
}
