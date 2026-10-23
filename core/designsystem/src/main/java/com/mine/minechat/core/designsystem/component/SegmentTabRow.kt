package com.mine.minechat.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalMinimumInteractiveComponentEnforcement
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import kotlin.math.roundToInt

// 选中指示器动效参数（Material Motion 规范：同级内容切换 300ms / FastOutSlowIn）
private const val IndicatorSlideMillis = 300

/**
 * 分段页签条（页签页唯一标准）：**动态撑开的悬浮药丸**——父给的宽度上限内
 * `fillMaxWidth` 撑满（左右屏幕边距由宿主给，2026-10-07 用户令「别写死、动态撑开」），
 * 分段 `weight(1f)` 等分宽度。
 * 悬浮语言：浮于内容之上（世界书悬浮「添加条目」同款语义），容器 surfaceContainerHigh +
 * 投影 3dp；段高 36 / 容器 44dp（iOS HIG 触控甜区）+ 关闭 M3 最小触达强制（48dp 布局虚胖）。
 * 尺寸统一取 `Dimens.segmentTab*`。
 *
 * **选中态 = 移动胶囊指示器**（2026-10-23，对齐 Material Motion「选中指示器是共享元素」的厂商通例）：
 * 一个 `surfaceBright` 圆角胶囊**连续滑动**到当前段（[IndicatorSlideMillis]ms FastOutSlowIn），
 * 文字色同步过渡（`animateColorAsState` 同长）——取代旧版「每段自己换底色」的硬切。
 * 指示器位置由各段 `onGloballyPositioned` 的父坐标 bounds 驱动（等分宽度下宽高恒定，只需滑动 x），
 * 首帧测量完成前不画（防闪 0 位）。
 * 分段不用 M3 Button——默认 24dp 内容内衬让 4 页签窄屏塌省略号（2026-09-17 修复）。
 */
@Composable
fun SegmentTabRow(
    tabs: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    // 各段父坐标 bounds（index → Rect）：测量后驱动指示器
    var segmentBounds by remember { mutableStateOf<Map<Int, Rect>>(emptyMap()) }
    val target = segmentBounds[selected]
    // 指示器 x 偏移（Animatable：连续滑动；首帧直接吸附目标位，不播动画）
    val indicatorX = remember { Animatable(0f) }
    val density = LocalDensity.current
    var indicatorPlaced by remember { mutableStateOf(false) }
    LaunchedEffect(target) {
        val t = target ?: return@LaunchedEffect
        if (indicatorPlaced) {
            indicatorX.animateTo(t.left, tween(IndicatorSlideMillis, easing = FastOutSlowInEasing))
        } else {
            indicatorX.snapTo(t.left)   // 首帧就位（禁幕布式揭示，ui-rules §3.9）
            indicatorPlaced = true
        }
    }

    // 关闭 M3 最小触达强制（48dp）：32dp 分段不再被撑到 48dp 布局高（药丸容器视觉 40dp）
    CompositionLocalProvider(LocalMinimumInteractiveComponentEnforcement provides false) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .shadow(
                    elevation = Dimens.segmentTabElevation,
                    shape = RoundedCornerShape(Dimens.segmentTabCorner),
                )
                .clip(RoundedCornerShape(Dimens.segmentTabCorner))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(Dimens.segmentTabInnerPadding),
        ) {
            // 指示器层：浮起胶囊，连续滑到当前段（宽高取目标段 bounds，等分下恒定）
            // 坐标基准：段 bounds 取自 Row（= Box 内容区原点），指示器同为 Box 子节点 ⇒ 同一坐标系，直接偏移
            target?.let { t ->
                Box(
                    modifier = Modifier
                        .offset { IntOffset(x = indicatorX.value.roundToInt(), y = 0) }
                        .width(with(density) { t.width.toDp() })
                        .height(Dimens.segmentTabHeight)
                        .clip(RoundedCornerShape(Dimens.segmentTabButtonCorner))
                        .background(MaterialTheme.colorScheme.surfaceBright),
                )
            }
            // 文字层：透明段（无底色），颜色随选中态过渡
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Dimens.segmentTabGap),
            ) {
                tabs.forEachIndexed { index, title ->
                    val active = selected == index
                    val contentColor by animateColorAsState(
                        targetValue = if (active) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        animationSpec = tween(IndicatorSlideMillis, easing = FastOutSlowInEasing),
                        label = "segmentTabContentColor",
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(Dimens.segmentTabHeight)
                            .onGloballyPositioned { coords ->
                                val r = coords.boundsInParent()
                                if (segmentBounds[index] != r) segmentBounds += (index to r)
                            }
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { onSelect(index) },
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
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SegmentTabRowPreview() {
    MineChatTheme {
        Column(modifier = Modifier.padding(Dimens.spacingL)) {
            var selected by remember { mutableIntStateOf(0) }
            SegmentTabRow(
                tabs = listOf("内容", "关键字", "激活"),
                selected = selected,
                onSelect = { selected = it },
            )
        }
    }
}
