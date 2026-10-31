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

// 速度平滑系数（0..1）：越大越跟手、越小越稳；每帧按此逼近瞬时速度
private const val MotionSmoothing = 0.55f
// 速度收敛阈值（页/帧）：低于它直接归零——否则残差会一帧帧请求下一帧（静置时白烧动画）
private const val MotionEpsilon = 0.0006f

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

/**
 * 位置速度（页/帧，指数平滑）：指示器形变的**唯一来源**。
 *
 * 只在位置变化时才有非零值；收敛到 [MotionEpsilon] 以下直接归零——归零后不再写状态，
 * 静置时不会一帧帧自我唤醒（写状态会请求下一帧，残差不清就会白烧动画框架）。
 */
@Composable
internal fun rememberTabSpeed(position: Float): Float {
    var last by remember { mutableFloatStateOf(position) }
    val speed = remember { mutableFloatStateOf(0f) }
    SideEffect {
        val instant = abs(position - last)
        last = position
        val next = speed.floatValue + (instant - speed.floatValue) * MotionSmoothing
        val settled = if (next < MotionEpsilon) 0f else next
        if (abs(settled - speed.floatValue) > MotionEpsilon) speed.floatValue = settled
    }
    return speed.floatValue
}
