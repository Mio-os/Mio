package com.mine.minechat.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import kotlin.math.roundToInt

// 无外部位置时（纯点击切换的宿主）：位置自己跑到位——略带回弹，过冲由拉伸形态自然体现
private const val SelfFollowDamping = 0.82f
private const val SelfFollowStiffness = 900f

/**
 * 分段页签条（页签页唯一标准）：**动态撑开的悬浮药丸**——父给的宽度上限内 `fillMaxWidth` 撑满
 * （左右屏幕边距由宿主给，不写死、动态撑开）。
 * 悬浮语言：浮于内容之上（世界书悬浮「添加条目」同款语义），容器 surfaceContainerHigh + 投影 3dp；
 * 段高 36 / 容器 44dp（iOS HIG 触控甜区）+ 关闭 M3 最小触达强制（48dp 布局虚胖）。
 * 尺寸统一取 `Dimens.segmentTab*`。
 *
 * ## 一个位置、三种写入、一种形态
 *
 * 指示器**不持有自己的位置**：左右沿 = [SegmentTabMath.indicatorSpan] 算出的**拉伸区间**——
 * 以线性位置为中心对称张开，中途最宽 一格 + 41.4% 格距、到站收回一整格
 * （同 Material `ElasticTabIndicatorInterpolator` / Flutter `TabIndicatorAnimation.elastic`）。
 *
 * | 输入 | 位置怎么变 |
 * |---|---|
 * | 手指横拖页面 | 翻页器直接改位置（1:1 跟手） |
 * | 点某个页签 | 给同一位置下达「移动到该页」的任务（弹簧跑到位） |
 * | 横拖气泡本体（[onPositionDrag]） | 手指位移 ÷ 格距 = 位置增量（**手指走一格 = 一页**），松手吸附 |
 *
 * **窗口也由同一个位置连续推导**（[segmentWindowStartContinuous]）：标签条与指示器同一时钟，
 * 跨窗口边界零跳变——旧「整数窗口 + 260ms 补间」会让指示器瞬间闪一格，已删。
 *
 * ## 参数
 *
 * [position] = 外部唯一位置（翻页器宿主提供，读它才会每帧重组）；**传 null 时组件自己**
 * 用 [selected] 弹簧跟随，供「纯点击切换」的宿主直接用。
 *
 * [onPositionDrag] / [onPositionDragEnd] = 位置的第二写入口（宿主给 `null` = 不接手势）。
 * 注意语义是**拖滑块**：手指向右 = 位置增加（不是「拖内容」的反向）。
 */
@Composable
fun SegmentTabRow(
    tabs: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    maxVisible: Int = 3,
    position: State<Float>? = null,
    /** 气泡横拖：手指位移换算成「页」（正 = 向右 = 前进）。null = 不接手势。 */
    onPositionDrag: ((deltaPages: Float) -> Unit)? = null,
    /** 气泡松手：吸附目标页（就近，甩动则按方向多走一格）。 */
    onPositionDragEnd: ((targetPage: Int) -> Unit)? = null,
) {
    val count = tabs.size
    if (count == 0) return
    val visible = segmentVisibleCount(count, maxVisible)
    val density = LocalDensity.current
    val lastIndex = (count - 1).toFloat()

    // 唯一位置：外部给了就用外部（翻页器：拖动/点击/气泡拖动都是它）；
    // 没给就自己把 selected 送过去——同一个变量、同一条渲染路径，不存在「两套动画」。
    val selfFollow = remember { Animatable(selected.coerceIn(0, count - 1).toFloat()) }
    val external = position
    LaunchedEffect(selected, external == null) {
        if (external == null) {
            selfFollow.animateTo(
                targetValue = selected.coerceIn(0, count - 1).toFloat(),
                animationSpec = spring(dampingRatio = SelfFollowDamping, stiffness = SelfFollowStiffness),
            )
        }
    }
    // 越界夹取：弹簧到站会轻微过冲，画到容器外没有意义
    val pos = (external?.value ?: selfFollow.value).coerceIn(0f, lastIndex)
    val direction = rememberTabDirection(pos)

    // 关闭 M3 最小触达强制（48dp）：36dp 分段不再被撑到 48dp 布局高
    CompositionLocalProvider(LocalMinimumInteractiveComponentEnforcement provides false) {
        BoxWithConstraints(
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
            val gapPx = with(density) { Dimens.segmentTabGap.toPx() }
            val innerPx = with(density) { maxWidth.toPx() }
            val slotPx = ((innerPx - gapPx * (visible - 1)) / visible).coerceAtLeast(0f)
            val stridePx = slotPx + gapPx
            val slotDp = with(density) { slotPx.toDp() }

            // 气泡横拖：手指走一格 = 一页（除以格距），松手按「就近 + 甩动」吸附
            val dragState = rememberDraggableState { deltaPx ->
                if (stridePx > 0f) onPositionDrag?.invoke(deltaPx / stridePx)
            }

            // 手势节点要在**知道格距之后**才能建（格距依赖实测宽度），故手势挂在内容根上
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (onPositionDrag != null) {
                            Modifier.draggable(
                                state = dragState,
                                orientation = Orientation.Horizontal,
                                onDragStopped = { velocityPxPerSec ->
                                    onPositionDragEnd?.invoke(
                                        SegmentTabMath.settlePage(pos, velocityPxPerSec, stridePx),
                                    )
                                },
                            )
                        } else {
                            Modifier
                        },
                    ),
            ) {
                // 窗口起点 = 同一位置的连续推导（非整数、无补间）：字条与指示器同一时钟
                val windowStart = segmentWindowStartContinuous(pos, count, visible)
                val stripOffset = windowStart * stridePx
                val localPos = pos - windowStart

                // 指示器：elastic 拉伸区间（领先边/后随边不同缓动），只有这一处决定它在哪、多宽
                val span = SegmentTabMath.indicatorSpan(localPos, stridePx, slotPx, direction)
                Box(
                    modifier = Modifier
                        .offset { IntOffset(x = span.left.roundToInt(), y = 0) }
                        .width(with(density) { span.width.coerceAtLeast(0f).toDp() })
                        .height(Dimens.segmentTabHeight)
                        .clip(RoundedCornerShape(Dimens.segmentTabButtonCorner))
                        .background(MaterialTheme.colorScheme.surfaceBright),
                )

                // 可点范围 = 当前窗口内的段（窗口连续滚动时用四舍五入决定命中归属）
                val hitStart = windowStart.roundToInt().coerceIn(0, count - visible)

                // 标签层（滚动窗口）：整条按**无界宽度**测量、由本层裁切并自行摆放。
                // ⚠ 必须自持 Layout 测无界：① Row 只会把「剩余宽度」传给后面的子项，被父约束夹住时
                //   后面几段会被逐段压窄甚至错位（第 4 段看不见）；② 超宽子项交给 Box 摆会**居中**，
                //   于是整条永远左侧多半个格距、三段挤在一起。
                Layout(
                    modifier = Modifier.fillMaxWidth().clipToBounds(),
                    content = {
                        Row(
                            modifier = Modifier
                                .offset { IntOffset(x = -stripOffset.roundToInt(), y = 0) }
                                .height(Dimens.segmentTabHeight),
                            horizontalArrangement = Arrangement.spacedBy(Dimens.segmentTabGap),
                        ) {
                            tabs.forEachIndexed { index, title ->
                                TabCell(
                                    title = title,
                                    emphasis = SegmentTabMath.emphasis(pos, index),
                                    slotWidth = slotDp,
                                    enabled = index in hitStart until hitStart + visible,
                                    onClick = { onSelect(index) },
                                )
                            }
                        }
                    },
                ) { measurables, constraints ->
                    val row = measurables.first().measure(
                        constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity),
                    )
                    layout(constraints.maxWidth, row.height) { row.place(x = 0, y = 0) }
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

/** 滑动窗口样张：10 段 / 默认 3 档（点中间格左右拨，窗口连续跟着位置走）。 */
@Preview(showBackground = true, widthDp = 360)
@Composable
private fun SegmentTabRowWindowPreview() {
    MineChatTheme {
        Column(modifier = Modifier.padding(Dimens.spacingL)) {
            var selected by remember { mutableIntStateOf(0) }
            SegmentTabRow(
                tabs = (1..10).map { "选项 $it" },
                selected = selected,
                onSelect = { selected = it },
            )
            Text(
                text = "选中：第 ${selected + 1} 段",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Dimens.spacingM),
            )
        }
    }
}
