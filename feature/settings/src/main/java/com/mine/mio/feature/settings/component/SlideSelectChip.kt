package com.mine.mio.feature.settings.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.textColors
import kotlin.math.abs
import kotlin.math.roundToInt
import com.mine.mio.core.designsystem.component.rememberVibrator
import com.mine.mio.core.designsystem.theme.mioSpacing

// 每档固定宽度：各档等宽，滑动时文字不跳变（三只胶囊共用）
private val SlideItemWidth = 88.dp
// 过档中心瞬间的震动时长（毫秒）
private const val SwipeHapticMs = 30L
// 拖动灵敏度：拖拽位移放大系数（>1 更灵敏，相同手指距离更容易翻过下一档）
private const val DragSensitivity = 1.3f
// 文字缩放衰减：居中 1.0，滑到相邻档位中心时缩到 (1 - 此系数)
private const val ScaleFalloff = 0.55f

// 二/多选「滑动胶囊」公共基座：档位列表与文案由各薄壳传入
// 行为：支持轻点循环切换（兼容 TalkBack / 键盘 / 开关控制）与横向拖动跟手吸附；高度保底 44dp 且宽度随字号放缩扩展。
@Composable
internal fun <T> SlideSelectChip(
    order: List<T>,
    current: T,
    onSelect: (T) -> Unit,
    label: @Composable (T) -> String,
) {
    if (order.isEmpty()) return
    val vibrate = rememberVibrator()
    val latestOnSelect by rememberUpdatedState(onSelect)
    val density = LocalDensity.current
    val itemWidth = SlideItemWidth * density.fontScale.coerceIn(1f, 2f)
    val itemWidthPx = with(density) { itemWidth.toPx() }

    val currentIndex = order.indexOf(current).coerceAtLeast(0)
    val currentLabel = label(order[currentIndex])
    // 内容平移量：0 = 第 0 档居中，-itemWidth = 第 1 档居中，以此类推
    var offset by remember(currentIndex, itemWidthPx) { mutableFloatStateOf(-currentIndex * itemWidthPx) }

    val chipShape = RoundedCornerShape(percent = 50)
    val cycleNext: () -> Unit = {
        if (order.size > 1) {
            val nextIndex = (currentIndex + 1) % order.size
            vibrate(SwipeHapticMs)
            offset = -nextIndex * itemWidthPx
            latestOnSelect(order[nextIndex])
        }
    }
    // 填充归 CPU 插槽 SurfaceSlot.ControlInset 收口（自动适配纯新拟态凹槽 / 液态玻璃 / 经典）
    Surface(
        shape = chipShape,
        color = Color.Transparent,
        modifier = Modifier
            .heightIn(min = Dimens.touchTargetMin)
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null), chipShape),
    ) {
        Box(
            modifier = Modifier
                .width(itemWidth)
                .heightIn(min = Dimens.touchTargetMin)
                .clip(chipShape)
                .semantics { stateDescription = currentLabel }
                .clickable(role = Role.Button, onClick = cycleNext)
                .pointerInput(order, currentIndex, current, itemWidthPx) {
                    var startOffset = 0f
                    var lastCentered = currentIndex
                    detectHorizontalDragGestures(
                        onDragStart = {
                            startOffset = offset
                            lastCentered = (-offset / itemWidthPx).roundToInt()
                                .coerceIn(0, order.lastIndex)
                        },
                        onDragEnd = {
                            val targetIndex = (-offset / itemWidthPx).roundToInt()
                                .coerceIn(0, order.lastIndex)
                            val target = order[targetIndex]
                            if (target != current) {
                                latestOnSelect(target)
                            }
                            offset = -targetIndex * itemWidthPx
                        },
                        onDragCancel = { offset = startOffset },
                    ) { _, dragAmount ->
                        // 位移 ×灵敏度更跟手；到头卡住（不回绕）
                        offset = (offset + dragAmount * DragSensitivity)
                            .coerceIn(-order.lastIndex * itemWidthPx, 0f)
                        // 越过另一档中心 → 即时震动（去重：只在居中档变化时震一次）
                        val centeredIndex = (-offset / itemWidthPx).roundToInt()
                            .coerceIn(0, order.lastIndex)
                        if (centeredIndex != lastCentered) {
                            vibrate(SwipeHapticMs)
                            lastCentered = centeredIndex
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    // 多档文字按全宽测量 + 显式 Start 对齐（默认 Center 会整体左移半档）
                    .wrapContentWidth(unbounded = true, align = Alignment.Start)
                    .offset { IntOffset(offset.roundToInt(), 0) },
            ) {
                order.forEachIndexed { i, item ->
                    Box(
                        modifier = Modifier
                            .width(itemWidth)
                            .graphicsLayer {
                                // 该档中心相对窗口中心的偏移：居中 0，相邻档为一个 item 宽；越远文字越小
                                val dist = abs(offset + i * itemWidthPx) / itemWidthPx
                                val scale = 1f - dist.coerceIn(0f, 1f) * ScaleFalloff
                                scaleX = scale
                                scaleY = scale
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label(item),
                            style = MaterialTheme.typography.bodyMedium,
                            // 与外部正文文字同色（onSurface），不写死白色
                            color = MaterialTheme.textColors.primary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = MaterialTheme.mioSpacing.xs, vertical = MaterialTheme.mioSpacing.sm),
                        )
                    }
                }
            }
        }
    }
}
