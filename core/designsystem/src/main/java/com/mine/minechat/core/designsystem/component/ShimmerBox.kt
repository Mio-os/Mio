package com.mine.minechat.core.designsystem.component

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.MineChatTheme

// 微光占位私有参数（集中声明，见 design/claude/ui-rules.md §3.7）
// 一轮扫过（左→右）的毫秒数
private const val ShimmerSweepMillis = 1400
// 高光带宽度占盒宽比例
private const val ShimmerBandFraction = 0.6f
// 白色高光峰值透明度：浅色主题下灰底上提亮、深色主题下暗底上扫光，两态通用
private const val ShimmerHighlightAlpha = 0.28f

/**
 * 微光占位块（行业骨架屏样式，自绘 infiniteTransition，不引第三方库）：
 * surfaceContainerHighest 灰底 + 一道略斜的白色高光带从左往右循环扫过。
 * 尺寸由调用方 modifier 决定（如 fillMaxWidth().height(...)），本组件只管绘制不做测量。
 * Markdown 图片块加载中占位用；附件图/头像等后续按需接入（两次法则）。
 */
@Composable
fun ShimmerBox(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.medium,
) {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(ShimmerSweepMillis, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shimmerProgress",
    )
    val base = MaterialTheme.colorScheme.surfaceContainerHighest
    Box(
        modifier = modifier
            .clip(shape)
            .background(base)
            .drawBehind {
                // 高光带从左侧完全出界平移到右侧完全出界；渐变方向略斜（左下→右上）
                val band = size.width * ShimmerBandFraction
                val start = progress * (size.width + band) - band
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color.White.copy(alpha = ShimmerHighlightAlpha),
                            Color.Transparent,
                        ),
                        start = Offset(start, size.height),
                        end = Offset(start + band, 0f),
                    ),
                )
            },
    )
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun ShimmerBoxPreview() {
    MineChatTheme {
        ShimmerBox(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp),
        )
    }
}
