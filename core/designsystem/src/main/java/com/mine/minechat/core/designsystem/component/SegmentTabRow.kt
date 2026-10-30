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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import kotlin.math.abs
import kotlin.math.roundToInt

// 选中指示器动效参数（Material Motion 规范：同级内容切换 300ms / FastOutSlowIn）
private const val IndicatorSlideMillis = 300

// 窗口平移时长（选到窗口外一格时整条标签滑过去；与指示器拉伸互斥，不叠加观感）
private const val WindowSlideMillis = 260

// 后沿：延迟出发（相位差）+ 低刚度（追得慢）⇒ 拉长窗口主要靠这两项。

/**
 * 分段页签条（页签页唯一标准）：**动态撑开的悬浮药丸**——父给的宽度上限内 `fillMaxWidth` 撑满
 * （左右屏幕边距由宿主给，不写死、动态撑开）。
 * 悬浮语言：浮于内容之上（世界书悬浮「添加条目」同款语义），容器 surfaceContainerHigh + 投影 3dp；
 * 段高 36 / 容器 44dp（iOS HIG 触控甜区）+ 关闭 M3 最小触达强制（48dp 布局虚胖）。
 * 尺寸统一取 `Dimens.segmentTab*`。
 *
 * **滑动窗口**：同屏最多 [maxVisible] 段（默认 3），窗口按
 * [segmentWindowStart] 规则跟着选中项滑：选中项停在**中格**、靠边时窗口夹住、选中项外移到首/末格。
 * 段数不足一窗（现全仓最多 3 段）时窗口恒为 0 ⇒ 与「全部铺开」的旧形态**逐像素一致**。
 * 段宽 = 等分（`(内宽 − 间距×(n−1)) / n`）⇒ 窗口平移就是整条标签的等距位移（无测量、无回灌）。
 *
 * **选中态 = 拉伸跟随的胶囊指示器**：
 * 不是刚性整体平移，而是把指示器当**左右两条边**各自一条 spring——领先边先出发且刚度高、
 * 后沿延迟 [TrailDelayMillis] 出发且刚度低，中段被拉开、落位收紧（stretch & settle）。
 * 指示器只跟**窗口内格位**（选中项在中格时窗口平移它不动，只让标签滑过去）；首帧 snap 就位。
 * 文字色同步过渡（`animateColorAsState`，[IndicatorSlideMillis]ms FastOutSlowIn）。
 * 分段不用 M3 Button——默认 24dp 内容内衬让 4 页签窄屏塌省略号。
 */
@Composable
fun SegmentTabRow(
    tabs: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    maxVisible: Int = 3,
    /**
     * **连续位置**（可选）：非 null 时指示器与文字色**按它实时插值**，不再由 [selected] 触发弹簧动画。
     *
     * ## 两套驱动、一个组件
     *
     * | 谁在动 | 传什么 | 指示器行为 |
     * |---|---|---|
     * | 手指拖页面 | 本参数 = `currentPage + offsetFraction`（如 0.37） | **实时跟随**，拖到 37% 就在 37% 处 |
     * | 点底部气泡 | 本参数 = **null** | 走原有弹簧拉伸（领先边/后沿相位差） |
     *
     * 这样「拖动跟手」与「点击滚动」各走各的路径，弹簧那套观感一个字都不用改。
     *
     * ## 为什么不做成「一直跟 Float」
     *
     * 点击切换时若也喂连续值，指示器就只是线性平移过去——**失去拉伸再收住的身体感**。
     * 那套弹簧是本组件在此之前唯一的动效资产（[LeadStiffness] 等四项），不能因为加拖拽就丢掉。
     *
     * ⚠ **窗口模式下的限制**：`maxVisible < tabs.size` 时窗口会平移，而本参数的插值只覆盖
     * 「窗口内格位」。当前全仓最多 3 段（= [maxVisible] 默认值）⇒ 窗口恒为起点 0，
     * 该限制不触发。若将来出现 4 段以上的页签页又开横滑，需同时驱动窗口平移，见 [stripShift] 注释。
     */
    progress: Float? = null,
) {
    val count = tabs.size
    if (count == 0) return
    val visible = segmentVisibleCount(count, maxVisible)
    val sel = selected.coerceIn(0, count - 1)
    val start = segmentWindowStart(sel, count, visible)
    val local = (sel - start).coerceIn(0, visible - 1)
    val density = LocalDensity.current

    // 关闭 M3 最小触达强制（48dp）：32dp 分段不再被撑到 48dp 布局高（药丸容器视觉 40dp）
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

            // 指示器（含两条通道：拖动插值 / 点击弹簧）整块在 SegmentTabIndicator.kt
            // progress 传窗口内坐标（已减窗口起点）
            SegmentTabIndicator(
                localSlot = local,
                slotPx = slotPx,
                stridePx = stridePx,
                progressLocal = progress?.minus(start),
            )

            // 标签层（滚动窗口）：整条按**无界宽度**测量、由本层裁切并自行摆放。
            // ⚠ 必须自持 Layout 测无界：① Row 只会把「剩余宽度」传给后面的子项，被父约束夹住时
            //   后面几段会被逐段压窄甚至错位（第 4 段看不见）；② 超宽子项交给 Box 摆会**居中**，
            // 于是整条永远左侧多半个格距、三段挤在一起。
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
                                active = index == sel,
                                slotWidth = slotDp,
                                enabled = index in start until start + visible,
                                onClick = { onSelect(index) },
                                // 文字色插值权重：progress 非 null 时按「离这一格有多近」连续算，
                                // 否则交给 active 的离散过渡（点击路径）。
                                // 权重 1 = 完全高亮（选中色）、0 = 完全暗（未选中色）。
                                // 公式住 SegmentTabMath —— 与单测**同源**，避免测试里重抄一遍公式
                                // （那种测试改坏生产代码照样绿 = 假测试）。
                                emphasis = progress?.let { SegmentTabMath.emphasis(it, index) },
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

/**
 * 单段：等宽格 + 文字色随选中态过渡；窗口外的段不可点（防裁切区的隐藏命中）。
 *
 * [emphasis] 非 null 时**按连续权重算文字色**（拖动路径）：1 = 选中色、0 = 未选中色，
 * 中间按进度线性插值。这样拖到 50% 时两段都是半亮，不会出现「指示器到了、颜色还卡在旧的一侧」。
 */
@Composable
private fun TabCell(
    title: String,
    active: Boolean,
    slotWidth: androidx.compose.ui.unit.Dp,
    enabled: Boolean,
    onClick: () -> Unit,
    emphasis: Float? = null,
) {
    val selectedColor = MaterialTheme.colorScheme.onSurface
    val unselectedColor = MaterialTheme.colorScheme.onSurfaceVariant

    val contentColor = if (emphasis != null) {
        // 拖动路径：直接插值，不加动画（每帧都变，再加动画就成了滞后跟随）
        androidx.compose.ui.graphics.lerp(unselectedColor, selectedColor, emphasis)
    } else {
        // 点击路径：原有离散过渡（300ms FastOutSlowIn），观感逐字不变
        val animated by animateColorAsState(
            targetValue = if (active) selectedColor else unselectedColor,
            animationSpec = tween(IndicatorSlideMillis, easing = FastOutSlowInEasing),
            label = "segmentTabContentColor",
        )
        animated
    }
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
