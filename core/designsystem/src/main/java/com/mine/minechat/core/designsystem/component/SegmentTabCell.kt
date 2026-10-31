package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import com.mine.minechat.core.designsystem.theme.Dimens
import kotlin.math.abs

// 方向平滑系数（0..1）：越大越跟手、越小越稳；每帧按此逼近瞬时方向
private const val DirectionSmoothing = 0.35f
// 方向饱和尺度（页/帧）：瞬时方向先按它归一化到 -1..1，再平滑
private const val DirectionFullScale = 0.06f
// 方向收敛阈值：低于它不再写状态——否则残差会一帧帧请求下一帧（静置时白烧动画）
private const val DirectionEpsilon = 0.002f

/**
 * 行进方向（`[-1, 1]`，指数平滑）：拉伸形态的**方向来源**。
 *
 * 为什么是连续权重而不是 ±1：手指拖到一半反向时，两条边（领先/后随）的缓动会瞬间互换 =
 * 指示器横向跳半格。经过 `0` 附近（两条边同步、宽度退回一格）再往另一边拉开，换向无跳。
 *
 * 只在位置变化时才有非零值；收敛到 [DirectionEpsilon] 以下不再写状态，静置不自我唤醒。
 */
@Composable
internal fun rememberTabDirection(position: Float): Float {
    var last by remember { mutableFloatStateOf(position) }
    val direction = remember { mutableFloatStateOf(1f) }
    SideEffect {
        val delta = position - last
        last = position
        val instant = (delta / DirectionFullScale).coerceIn(-1f, 1f)
        val next = direction.floatValue + (instant - direction.floatValue) * DirectionSmoothing
        val settled = if (abs(next) < DirectionEpsilon) 0f else next
        if (abs(settled - direction.floatValue) > DirectionEpsilon) direction.floatValue = settled
    }
    return direction.floatValue
}

/**
 * 单段：等宽格 + 文字色**按位置连续插值**（[SegmentTabMath.emphasis]）。
 *
 * 只有一条色彩路径——拖动、点击、气泡拖动都是同一段连续插值，不再有
 * 「拖动走 lerp、点击走 animateColorAsState」的分岔。
 */
@Composable
internal fun TabCell(
    title: String,
    emphasis: Float,
    slotWidth: Dp,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val contentColor = lerp(
        MaterialTheme.colorScheme.onSurfaceVariant,
        MaterialTheme.colorScheme.onSurface,
        emphasis,
    )
    Box(
        // ⚠ 必须 requiredWidth：Row 按剩余宽度逐个测量子项，整条标签（全部段）比药丸宽 ⇒
        // 普通 width 会被 incoming maxWidth 夹成 0，最后一段直接测量成 0 宽（预设页第 4 段
        // 看不见的根因）；requiredWidth 不受 incoming 约束，整条允许溢出、由外层 clipToBounds 裁切。
        modifier = Modifier
            .requiredWidth(slotWidth)
            .height(Dimens.segmentTabHeight)
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = Dimens.segmentTabTextPaddingH),
        )
    }
}
