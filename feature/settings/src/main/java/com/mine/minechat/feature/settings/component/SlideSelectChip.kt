package com.mine.minechat.feature.settings.component

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import com.mine.minechat.core.designsystem.component.rememberVibrator

// 每档固定宽度：各档等宽，滑动时文字不跳变（三只胶囊共用）
private val SlideItemWidth = 88.dp
// 过档中心瞬间的震动时长（毫秒）
private const val SwipeHapticMs = 30L
// 拖动灵敏度：拖拽位移放大系数（>1 更灵敏，相同手指距离更容易翻过下一档）
private const val DragSensitivity = 1.3f
// 文字缩放衰减：居中 1.0，滑到相邻档位中心时缩到 (1 - 此系数)
private const val ScaleFalloff = 0.55f

/**
 * 二/多选「滑动胶囊」公共基座：颜色模式 / 助手头像显示 / 侧边栏模式三只芯片的
 * 拖拽行为单一出处（档位列表与文案由各薄壳传入）。
 *
 * 底色与设置页背景同色（surfaceContainer）、文字与外部正文同色（onSurface）。
 * 档位按 [order] 从左到右排布、[current] 居中；手指向右拖 → 左档，向左拖 → 右档：
 * 翻书页式，右滑翻向左。拖动时同步跟手滑动（邻居滑入预览），文字随离中心的距离缩放
 * （居中最大、越靠边越小）；越过一档中心即时震动一次（非选中后震），松手吸附到最近档
 * 并在变化时回调，到头卡住（不回绕）。
 *
 * @param order 全部档位，从左到右（≥2 项且不重复）
 * @param current 当前选中档位（须包含于 [order]，否则兜底按第 0 档定位）
 * @param onSelect 松手吸附后档位有变化时回调
 * @param label 档位文案（composable，各薄壳里 stringResource 取本模块文案）
 */
@Composable
internal fun <T> SlideSelectChip(
    order: List<T>,
    current: T,
    onSelect: (T) -> Unit,
    label: @Composable (T) -> String,
) {
    val vibrate = rememberVibrator()
    val itemWidthPx = with(LocalDensity.current) { SlideItemWidth.toPx() }

    val currentIndex = order.indexOf(current).coerceAtLeast(0)
    // 内容平移量：0 = 第 0 档居中，-itemWidth = 第 1 档居中，以此类推
    var offset by remember(currentIndex) { mutableFloatStateOf(-currentIndex * itemWidthPx) }

    Surface(
        shape = RoundedCornerShape(percent = 50),
        // 与设置页背景同色：SettingsPage 的 Scaffold containerColor = surfaceContainer
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.pointerInput(current) {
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
                        onSelect(target)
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
    ) {
        Box(
            modifier = Modifier
                .width(SlideItemWidth)
                .clip(RoundedCornerShape(percent = 50)),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    // 多档文字需按全宽测量（否则被 88dp 窗口压扁），
                    // 且必须显式 Start 对齐——wrapContentWidth 默认为 Center，
                    // 会把整条 Row 居中造成整体左移半档。
                    .wrapContentWidth(unbounded = true, align = Alignment.Start)
                    .offset { IntOffset(offset.roundToInt(), 0) },
            ) {
                order.forEachIndexed { i, item ->
                    Box(
                        modifier = Modifier
                            .width(SlideItemWidth)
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
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            modifier = Modifier.padding(vertical = 6.dp),
                        )
                    }
                }
            }
        }
    }
}
