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
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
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
import com.kyant.backdrop.Backdrop
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.NavBarMode
import kotlin.math.roundToInt

private val SegmentTrackShape = RoundedCornerShape(Dimens.segmentTabCorner)
private val SegmentButtonShape = RoundedCornerShape(Dimens.segmentTabButtonCorner)

// 无外部位置时（纯点击切换的宿主）：位置自己跑到位——略带回弹，过冲由拉伸形态自然体现
private const val SelfFollowDamping = 0.82f
private const val SelfFollowStiffness = 900f
internal const val DefaultVisibleTabs = 3

// 分段页签条（页签页唯一标准）：浮于内容之上的悬浮药丸。指示器不持有位置（左右沿 = indicatorSpan 拉伸区间）；
// position = 外部唯一位置（null 时自己弹簧跟随）；onPositionDrag/End = 气泡拖动写入口（拖滑块语义）
@Composable
fun SegmentTabRow(
    tabs: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    maxVisible: Int = DefaultVisibleTabs,
    position: State<Float>? = null,
    // 气泡横拖：手指位移换算成「页」（正 = 向右 = 前进）；null = 不接手势
    onPositionDrag: ((deltaPages: Float) -> Unit)? = null,
    // 气泡松手：吸附目标页（就近，甩动则按方向多走一格）
    onPositionDragEnd: ((targetPage: Int) -> Unit)? = null,
    glassBackdrop: Backdrop? = null,
) {
    val count = tabs.size
    if (count == 0) return
    val visible = segmentVisibleCount(count, maxVisible)
    val density = LocalDensity.current
    val lastIndex = (count - 1).toFloat()

    // 唯一位置：外部给了就用外部；没给就自己把 selected 送过去——同一条渲染路径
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
    val glassNav = LocalNavBarMode.current == NavBarMode.Glass
    val trackSurfaceMod = if (glassNav) {
        Modifier.liquidGlassNavBar(backdrop = glassBackdrop)
    } else {
        Modifier
            .shadow(elevation = Dimens.segmentTabElevation, shape = SegmentTrackShape)
            .clip(SegmentTrackShape)
            .surface(solidStyle(SchemeColorSlot.SurfaceContainerHigh), SegmentTrackShape)
    }

    // 关闭 M3 最小触达强制（48dp）：36dp 分段不再被撑到 48dp 布局高
    CompositionLocalProvider(LocalMinimumInteractiveComponentEnforcement provides false) {
        BoxWithConstraints(
            modifier = modifier
                .fillMaxWidth()
                .then(trackSurfaceMod)
                .padding(Dimens.segmentTabInnerPadding),
        ) {
            // 越界夹取：弹簧到站会轻微过冲。只有滑块和标签跟随每一帧。
            val pos = (external?.value ?: selfFollow.value).coerceIn(0f, lastIndex)
            val direction = rememberTabDirection(pos)
            val gapPx = with(density) { Dimens.segmentTabGap.toPx() }
            val innerPx = with(density) { maxWidth.toPx() }
            val slotPx = ((innerPx - gapPx * (visible - 1)) / visible).coerceAtLeast(0f)
            val stridePx = slotPx + gapPx
            val slotDp = with(density) { slotPx.toDp() }

            // 气泡横拖：手指走一格 = 一页（除以格距），松手按「就近 + 甩动」吸附
            val dragState = rememberDraggableState { deltaPx ->
                if (stridePx > 0f) onPositionDrag?.invoke(deltaPx / stridePx)
            }

            // 手势节点要在知道格距之后才能建（依赖实测宽度），故挂在内容根上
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
                // 窗口起点 = 同一位置的连续推导：字条与指示器同一时钟
                val windowStart = segmentWindowStartContinuous(pos, count, visible)
                val stripOffset = windowStart * stridePx
                val localPos = pos - windowStart

                // 指示器：elastic 拉伸区间，只有这一处决定它在哪、多宽
                val span = SegmentTabMath.indicatorSpan(localPos, stridePx, slotPx, direction)
                val indicatorMod = if (glassNav) {
                    Modifier.liquidGlassLensPill(backdrop = glassBackdrop)
                } else {
                    Modifier
                        .clip(SegmentButtonShape)
                        .surface(solidStyle(SchemeColorSlot.SurfaceBright), SegmentButtonShape)
                }
                Box(
                    modifier = Modifier
                        .offset { IntOffset(x = span.left.roundToInt(), y = 0) }
                        .width(with(density) { span.width.coerceAtLeast(0f).toDp() })
                        .height(Dimens.segmentTabHeight)
                        .then(indicatorMod),
                )

                // 可点范围 = 当前窗口内的段（窗口连续滚动时用四舍五入决定命中归属）
                val hitStart = windowStart.roundToInt().coerceIn(0, count - visible)

                // 标签层（滚动窗口）：整条按无界宽度测量、由本层裁切并自行摆放
                // （Row 受父约束会逐段压窄，超宽子项交给 Box 会居中错位，故必须自持 Layout）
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

// 滑动窗口样张：10 段 / 默认 3 档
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
                color = MaterialTheme.textColors.secondary,
                modifier = Modifier.padding(top = Dimens.spacingM),
            )
        }
    }
}
