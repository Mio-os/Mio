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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// 选中指示器动效参数（Material Motion 规范：同级内容切换 300ms / FastOutSlowIn）
private const val IndicatorSlideMillis = 300

// ===== 拉伸跟随参数（2026-10-23 用户令：左右边各自动、中段被拉长）=====
// 领先边：快出发（stiffness 高）、阻尼略降 ⇒ 落位有一点过冲再收住（有身体感，不是生硬刹停）。
private const val LeadStiffness = 1400f
private const val LeadDamping = 0.78f
// 后沿：延迟出发（相位差）+ 低刚度（追得慢）⇒ 拉长窗口主要靠这两项。
private const val TrailDelayMillis = 45
private const val TrailStiffness = 620f
private const val TrailDamping = 0.92f

/**
 * 分段页签条（页签页唯一标准）：**动态撑开的悬浮药丸**——父给的宽度上限内
 * `fillMaxWidth` 撑满（左右屏幕边距由宿主给，2026-10-07 用户令「别写死、动态撑开」），
 * 分段 `weight(1f)` 等分宽度。
 * 悬浮语言：浮于内容之上（世界书悬浮「添加条目」同款语义），容器 surfaceContainerHigh +
 * 投影 3dp；段高 36 / 容器 44dp（iOS HIG 触控甜区）+ 关闭 M3 最小触达强制（48dp 布局虚胖）。
 * 尺寸统一取 `Dimens.segmentTab*`。
 *
 * **选中态 = 拉伸跟随的胶囊指示器**（2026-10-23 用户令「左右两边各自动、中间被拉长」）：
 * 不是刚性整体平移，而是把指示器当**左右两条边**各自一条 spring——
 * 领先边（朝目标方向的前沿）先出发且刚度高、后沿延迟 [TrailDelayMillis] 出发且刚度低，
 * 中段宽度被拉开（比段宽更宽）、落位时前沿轻微过冲、后沿追到后收紧回标准宽度
 * （stretch & settle；Material Expressive / iOS / ColorOS 指示器同族手感）。
 * 宽度 = 右沿 − 左沿实时相减，不是被动画的常量；方向翻转时前后角色按当前两边位置重新判定。
 * 文字色同步过渡（`animateColorAsState`，[IndicatorSlideMillis]ms FastOutSlowIn）。
 * 各段 bounds 由 `onGloballyPositioned` 的父坐标取得；首帧 snap 就位（禁幕布式揭示，ui-rules §3.9）。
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
    val density = LocalDensity.current
    // ===== 拉伸跟随指示器（2026-10-23 用户令「左右两边各自动、中间被拉长」）=====
    // 不是「一个刚性胶囊整体平移」，而是**左右两条边各一条 spring**：
    //  - 领先边（朝目标方向的前沿）先出发、stiffness 高（快）；
    //  - 后沿延迟 [TrailDelayMillis] 出发、stiffness 低（慢）⇒ 前者跑出去、后者还在后面，
    //    胶囊在中段被**拉长**（宽 > 段宽）；落位时前沿吃 spring 阻尼轻微过冲再收住、
    //    后沿随后追到 ⇒ 胶囊收紧回标准宽度（stretch & settle，Material Expressive / iOS 指示器同族）。
    // 首帧 snap 就位（禁幕布式揭示，ui-rules §3.9）；方向翻转时前后角色自动互换（按 target 与
    // 当前左右边的大小关系判定，不记「上次在哪」——动画被中途打断重定向也正确）。
    val leftEdge = remember { Animatable(0f) }
    val rightEdge = remember { Animatable(0f) }
    var indicatorPlaced by remember { mutableStateOf(false) }
    LaunchedEffect(target) {
        val t = target ?: return@LaunchedEffect
        if (!indicatorPlaced) {
            leftEdge.snapTo(t.left)
            rightEdge.snapTo(t.right)
            indicatorPlaced = true
            return@LaunchedEffect
        }
        // 方向判定：目标段在指示器右侧 ⇒ 右沿领先；反向右沿落后。用「当前两条边」而非上次选中序号。
        val movingRight = t.left > leftEdge.value
        val lead = if (movingRight) rightEdge else leftEdge
        val trail = if (movingRight) leftEdge else rightEdge
        launch {
            lead.animateTo(
                targetValue = if (movingRight) t.right else t.left,
                animationSpec = spring(
                    stiffness = LeadStiffness,
                    dampingRatio = LeadDamping,
                ),
            )
        }
        // 后沿延迟出发（相位差 = 拉长窗口），且 stiffness 更低（追得慢）
        launch {
            delay(TrailDelayMillis.toLong())
            trail.animateTo(
                targetValue = if (movingRight) t.left else t.right,
                animationSpec = spring(
                    stiffness = TrailStiffness,
                    dampingRatio = TrailDamping,
                ),
            )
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
            // 指示器层：左右边分别 spring 驱动 ⇒ 中段被拉长、落位收紧（宽度 = 右边 − 左边，实时）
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
