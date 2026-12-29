package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.styleColors
import kotlin.math.abs
import kotlin.math.roundToInt

// 方向平滑系数（0..1）：越大越跟手、越小越稳；每帧按此逼近瞬时方向
private const val DirectionSmoothing = 0.35f
// 方向饱和尺度（页/帧）：瞬时方向先按它归一化到 -1..1，再平滑
private const val DirectionFullScale = 0.06f
// 方向收敛阈值：低于它不再写状态——否则残差会一帧帧请求下一帧（静置时白烧动画）
private const val DirectionEpsilon = 0.002f

// 行进方向（[-1, 1]，指数平滑）：拉伸形态的方向来源；连续权重换向无跳，收敛后不再写状态
@Composable
fun rememberTabDirection(position: Float): Float {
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

// 单段：等宽格 + 文字色按位置连续插值；语义选中态绑定权威 selected 而非动画中的 pos。
@Composable
internal fun TabCell(
    title: String,
    selected: Boolean,
    emphasis: Float,
    slotWidth: Dp,
    enabled: Boolean,
    onClick: (() -> Unit)?,
) {
    val contentColor = lerp(
        MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
        MaterialTheme.styleColors.colorScheme.onSurface,
        emphasis,
    )
    Box(
        // ⚠ 必须 requiredWidth：整条标签比药丸宽时普通 width 会被 incoming maxWidth 夹成 0（末段测成 0 宽）；
        // requiredWidth 不受 incoming 约束，允许溢出、由外层 clipToBounds 裁切
        modifier = Modifier
            .requiredWidth(slotWidth)
            .height(Dimens.segmentTabHeight)
            .then(
                if (onClick != null) {
                    Modifier.selectable(
                        selected = selected,
                        enabled = enabled,
                        role = Role.Tab,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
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

@Composable
fun SegmentLabelStrip(
    tabs: List<String>,
    selected: Int,
    pos: Float,
    stripOffset: Float,
    slotDp: Dp,
    hitStart: Int,
    visible: Int,
    onSelect: ((Int) -> Unit)?,
) {
    Layout(
        modifier = Modifier.fillMaxWidth().clipToBounds(),
        content = {
            Row(
                modifier = Modifier
                    .then(if (onSelect != null) Modifier.selectableGroup() else Modifier)
                    .offset { IntOffset(x = -stripOffset.roundToInt(), y = 0) }
                    .height(Dimens.segmentTabHeight),
                horizontalArrangement = Arrangement.spacedBy(Dimens.segmentTabGap),
            ) {
                tabs.forEachIndexed { index, title ->
                    TabCell(
                        title = title,
                        selected = index == selected,
                        emphasis = SegmentTabMath.emphasis(pos, index),
                        slotWidth = slotDp,
                        enabled = index in hitStart until hitStart + visible,
                        onClick = onSelect?.let { fn -> { fn(index) } },
                    )
                }
            }
        },
    ) { measurables, constraints ->
        val row = measurables.first().measure(constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity))
        layout(constraints.maxWidth, row.height) { row.place(x = 0, y = 0) }
    }
}
