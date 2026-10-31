package com.mine.minechat.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.runtime.mutableStateOf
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

// 窗口平移时长（选到窗口外一格时整条标签滑过去）
private const val WindowSlideMillis = 260

// 无外部位置时（纯点击切换的宿主）：位置自己跑到位——略带回弹，过冲由速度形变自然吃掉
private const val SelfFollowDamping = 0.82f
private const val SelfFollowStiffness = 900f

/**
 * 分段页签条（页签页唯一标准）：**动态撑开的悬浮药丸**——父给的宽度上限内 `fillMaxWidth` 撑满
 * （左右屏幕边距由宿主给，不写死、动态撑开）。
 * 悬浮语言：浮于内容之上（世界书悬浮「添加条目」同款语义），容器 surfaceContainerHigh + 投影 3dp；
 * 段高 36 / 容器 44dp（iOS HIG 触控甜区）+ 关闭 M3 最小触达强制（48dp 布局虚胖）。
 * 尺寸统一取 `Dimens.segmentTab*`。
 *
 * ## 一个位置，两种写入（2026-10-30 重写，旧「双通道」作废）
 *
 * 指示器**不持有自己的位置**：左右沿 = `位置 × 格距` 由 [SegmentTabMath] 算出，
 * 形变（拉长）由**速度**决定（[rememberTabSpeed]）。于是三种输入得到同一种身体感：
 *
 * | 输入 | 位置怎么变 |
 * |---|---|
 * | 手指横拖页面 | 翻页器直接改位置（1:1 跟手） |
 * | 点某个页签 | 给同一位置下达「移动到该页」的任务（弹簧跑到位） |
 * | 横拖气泡本体 | [dragModifier]（宿主给的 `scrollable`）直接改位置 ⇒ 上面 1:1 跟着走 |
 *
 * 旧写法的病根是「拖动只算不写、点击才写」：两套状态在落定那一刻交接，
 * 交接缝就是用户看到的「到站后又瞬移回去、再滑一遍」。
 *
 * ## 参数
 *
 * [position] = 外部唯一位置（翻页器宿主提供，读它才会每帧重组）；**传 null 时组件自己**
 * 用 [selected] 弹簧跟随，供「纯点击切换」的宿主（记忆页 / 工具详情页脚）直接用。
 *
 * [dragModifier] = 位置的第二个写入口（宿主给 `Modifier.scrollable(pagerState, …)`）；
 * 未提供位置的宿主没有可写的量，故默认为 [Modifier]（不接手势）。
 *
 * ## 滑动窗口
 *
 * 同屏最多 [maxVisible] 段（默认 3），窗口按 [segmentWindowStart] 跟着**当前位置**滑：
 * 选中项停中格、靠边时窗口夹住。段数不足一窗（现全仓最多 3 段）时窗口恒为 0。
 * 段宽 = 等分（`(内宽 − 间距×(n−1)) / n`）⇒ 窗口平移就是整条标签的等距位移。
 */
@Composable
fun SegmentTabRow(
    tabs: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    maxVisible: Int = 3,
    position: State<Float>? = null,
    dragModifier: Modifier = Modifier,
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
    val speed = rememberTabSpeed(pos)

    // 关闭 M3 最小触达强制（48dp）：36dp 分段不再被撑到 48dp 布局高
    CompositionLocalProvider(LocalMinimumInteractiveComponentEnforcement provides false) {
        BoxWithConstraints(
            modifier = modifier
                .fillMaxWidth()
                // 气泡横拖（宿主给 position 时才接）：手势区 = 整条药丸
                .then(dragModifier)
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

            // 窗口起点跟「当前位置」的四舍五入（3 段时恒为 0）
            val start = segmentWindowStart(pos.roundToInt().coerceIn(0, count - 1), count, visible)

            // 整条标签的位移（窗口起点 × 等距格）：首帧 snap（禁幕布式揭示，ui-rules §3.9）
            val stripShift = remember { Animatable(0f) }
            var stripPlaced by remember { mutableStateOf(false) }
            LaunchedEffect(start, stridePx) {
                val targetPx = start * stridePx
                if (!stripPlaced) {
                    stripShift.snapTo(targetPx)
                    stripPlaced = true
                } else {
                    stripShift.animateTo(
                        targetValue = targetPx,
                        animationSpec = tween(WindowSlideMillis, easing = FastOutSlowInEasing),
                    )
                }
            }

            // 指示器：位置基底 + 速度形变（对称外扩）。只有这一处决定它在哪、多宽。
            val stretch = SegmentTabMath.stretchPx(speed, stridePx, slotPx)
            val localPos = pos - start
            val left = SegmentTabMath.indicatorLeft(localPos, stridePx, stretch)
            val right = SegmentTabMath.indicatorRight(localPos, stridePx, slotPx, stretch)
            Box(
                modifier = Modifier
                    .offset { IntOffset(x = left.roundToInt(), y = 0) }
                    .width(with(density) { (right - left).coerceAtLeast(0f).toDp() })
                    .height(Dimens.segmentTabHeight)
                    .clip(RoundedCornerShape(Dimens.segmentTabButtonCorner))
                    .background(MaterialTheme.colorScheme.surfaceBright),
            )

            // 标签层（滚动窗口）：整条按**无界宽度**测量、由本层裁切并自行摆放。
            // ⚠ 必须自持 Layout 测无界：① Row 只会把「剩余宽度」传给后面的子项，被父约束夹住时
            //   后面几段会被逐段压窄甚至错位（第 4 段看不见）；② 超宽子项交给 Box 摆会**居中**，
            //   于是整条永远左侧多半个格距、三段挤在一起。
            Layout(
                modifier = Modifier.fillMaxWidth().clipToBounds(),
                content = {
                    Row(
                        modifier = Modifier
                            .offset { IntOffset(x = -stripShift.value.roundToInt(), y = 0) }
                            .height(Dimens.segmentTabHeight),
                        horizontalArrangement = Arrangement.spacedBy(Dimens.segmentTabGap),
                    ) {
                        tabs.forEachIndexed { index, title ->
                            TabCell(
                                title = title,
                                emphasis = SegmentTabMath.emphasis(pos, index),
                                slotWidth = slotDp,
                                enabled = index in start until start + visible,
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

/** 滑动窗口样张：10 段 / 默认 3 档（点中间格左右拨，可见窗口跟着夹紧）。 */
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
