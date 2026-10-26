package com.mine.minechat.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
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
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// 选中指示器动效参数（Material Motion 规范：同级内容切换 300ms / FastOutSlowIn）
private const val IndicatorSlideMillis = 300

// 窗口平移时长（选到窗口外一格时整条标签滑过去；与指示器拉伸互斥，不叠加观感）
private const val WindowSlideMillis = 260

// ===== 拉伸跟随参数（2026-10-23 用户令：左右边各自动、中段被拉长）=====
// 领先边：快出发（stiffness 高）、阻尼略降 ⇒ 落位有一点过冲再收住（有身体感，不是生硬刹停）。
private const val LeadStiffness = 1400f
private const val LeadDamping = 0.78f
// 后沿：延迟出发（相位差）+ 低刚度（追得慢）⇒ 拉长窗口主要靠这两项。
private const val TrailDelayMillis = 45
private const val TrailStiffness = 620f
private const val TrailDamping = 0.92f

/**
 * 分段页签条（页签页唯一标准）：**动态撑开的悬浮药丸**——父给的宽度上限内 `fillMaxWidth` 撑满
 * （左右屏幕边距由宿主给，2026-10-07 用户令「别写死、动态撑开」）。
 * 悬浮语言：浮于内容之上（世界书悬浮「添加条目」同款语义），容器 surfaceContainerHigh + 投影 3dp；
 * 段高 36 / 容器 44dp（iOS HIG 触控甜区）+ 关闭 M3 最小触达强制（48dp 布局虚胖）。
 * 尺寸统一取 `Dimens.segmentTab*`。
 *
 * **滑动窗口（2026-10-26 用户拍板）**：同屏最多 [maxVisible] 段（默认 3），窗口按
 * [segmentWindowStart] 规则跟着选中项滑：选中项停在**中格**、靠边时窗口夹住、选中项外移到首/末格。
 * 段数不足一窗（现全仓最多 3 段）时窗口恒为 0 ⇒ 与「全部铺开」的旧形态**逐像素一致**。
 * 段宽 = 等分（`(内宽 − 间距×(n−1)) / n`）⇒ 窗口平移就是整条标签的等距位移（无测量、无回灌）。
 *
 * **选中态 = 拉伸跟随的胶囊指示器**（2026-10-23 用户令「左右两边各自动、中间被拉长」）：
 * 不是刚性整体平移，而是把指示器当**左右两条边**各自一条 spring——领先边先出发且刚度高、
 * 后沿延迟 [TrailDelayMillis] 出发且刚度低，中段被拉开、落位收紧（stretch & settle）。
 * 指示器只跟**窗口内格位**（选中项在中格时窗口平移它不动，只让标签滑过去）；首帧 snap 就位。
 * 文字色同步过渡（`animateColorAsState`，[IndicatorSlideMillis]ms FastOutSlowIn）。
 * 分段不用 M3 Button——默认 24dp 内容内衬让 4 页签窄屏塌省略号（2026-09-17 修复）。
 */
@Composable
fun SegmentTabRow(
    tabs: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    maxVisible: Int = 3,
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

            // 指示器 = 窗口内 [local] 格；左右边各一条 spring（窗口平移时 local 不变 ⇒ 它原地不动）
            val leftTarget = local * stridePx
            val rightTarget = leftTarget + slotPx
            val leftEdge = remember { Animatable(0f) }
            val rightEdge = remember { Animatable(0f) }
            var indicatorPlaced by remember { mutableStateOf(false) }
            LaunchedEffect(leftTarget, rightTarget, stridePx) {
                if (!indicatorPlaced) {
                    leftEdge.snapTo(leftTarget)
                    rightEdge.snapTo(rightTarget)
                    indicatorPlaced = true
                    return@LaunchedEffect
                }
                // 方向判定：目标格在指示器右侧 ⇒ 右沿领先；反向右沿落后。用「当前两条边」而非上次序号。
                val movingRight = leftTarget > leftEdge.value
                val lead = if (movingRight) rightEdge else leftEdge
                val trail = if (movingRight) leftEdge else rightEdge
                launch {
                    lead.animateTo(
                        targetValue = if (movingRight) rightTarget else leftTarget,
                        animationSpec = spring(stiffness = LeadStiffness, dampingRatio = LeadDamping),
                    )
                }
                launch {
                    delay(TrailDelayMillis.toLong())
                    trail.animateTo(
                        targetValue = if (movingRight) leftTarget else rightTarget,
                        animationSpec = spring(stiffness = TrailStiffness, dampingRatio = TrailDamping),
                    )
                }
            }

            // 指示器层（底）：格位不变 ⇒ 窗口平移时它不吃动画，观感 = 标签条从它下面滑过
            if (indicatorPlaced) {
                Box(
                    modifier = Modifier
                        .offset { IntOffset(x = leftEdge.value.roundToInt(), y = 0) }
                        .width(with(density) { (rightEdge.value - leftEdge.value).coerceAtLeast(0f).toDp() })
                        .height(Dimens.segmentTabHeight)
                        .clip(RoundedCornerShape(Dimens.segmentTabButtonCorner))
                        .background(MaterialTheme.colorScheme.surfaceBright),
                )
            }

            // 标签层（滚动窗口）：整条按**无界宽度**测量、由本层裁切并自行摆放。
            // ⚠ 必须自持 Layout 测无界：① Row 只会把「剩余宽度」传给后面的子项，被父约束夹住时
            //   后面几段会被逐段压窄甚至错位（第 4 段看不见）；② 超宽子项交给 Box 摆会**居中**，
            //   于是整条永远左侧多半个格距、三段挤在一起（2026-10-26 真机两案）。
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

/** 单段：等宽格 + 文字色随选中态过渡；窗口外的段不可点（防裁切区的幽灵命中）。 */
@Composable
private fun TabCell(
    title: String,
    active: Boolean,
    slotWidth: androidx.compose.ui.unit.Dp,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val contentColor by animateColorAsState(
        targetValue = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(IndicatorSlideMillis, easing = FastOutSlowInEasing),
        label = "segmentTabContentColor",
    )
    Box(
        // ⚠ 必须 requiredWidth：Row 按剩余宽度逐个测量子项，整条标签（全部段）比药丸宽 ⇒
        // 普通 width() 会被 incoming maxWidth 夹成 0，最后一段直接测量成 0 宽（2026-10-26 预设页第 4 段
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
