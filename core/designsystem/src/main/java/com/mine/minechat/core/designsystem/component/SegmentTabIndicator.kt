package com.mine.minechat.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import com.mine.minechat.core.designsystem.theme.Dimens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// ===== 点击路径的拉伸跟随参数 =====
// 领先边：快出发（stiffness 高）、阻尼略降 ⇒ 落位有一点过冲再收住（有身体感，不是生硬刹停）。
private const val LeadStiffness = 1400f
private const val LeadDamping = 0.78f
// 后沿：延迟出发（相位差）+ 低刚度（追得慢）⇒ 拉长窗口主要靠这两项。
private const val TrailDelayMillis = 45
private const val TrailStiffness = 620f
private const val TrailDamping = 0.92f

/**
 * 分段页签的**指示器**（自 [SegmentTabRow] 拆出，守单文件 300 行硬门）。
 *
 * ## 两套驱动、互不打架
 *
 * | 通道 | 何时生效 | 实现 |
 * |---|---|---|
 * | **A 连续**（手指拖页面） | [progress] 非 null | 每帧直接取插值位置，**不走弹簧** |
 * | **B 离散**（点药丸） | [progress] 为 null | 左右两边各一条 spring，领先边/后沿相位差 |
 *
 * **为什么 A 不走弹簧**：拖动时每帧都有新值，弹簧会被反复重置成滞后跟随，
 * 观感变成「指示器粘在手指后面拽」——跟手就是要零延迟地对齐。
 *
 * **为什么 B 不能被 A 打断**：`progress` 非 null 期间 B 的 effect 直接返回，
 * 否则两套同时写 `leftEdge/rightEdge` 会让指示器抽搐。
 *
 * ## 首次就位
 *
 * 两条通道各自处理「还没摆好」的首帧：A 在 progress 首次非 null 时 snap，
 * B 在首次求值时 snap（禁幕布式揭示，ui-rules §3.9）。
 */
@Composable
internal fun SegmentTabIndicator(
    /** 窗口内格位（0 起，已减去窗口起点）。 */
    localSlot: Int,
    /** 单格宽（px）。 */
    slotPx: Float,
    /** 格距（px）＝ 格宽 + 间距。 */
    stridePx: Float,
    /** 连续进度（窗口内坐标，已减窗口起点）；null = 走离散弹簧。 */
    progressLocal: Float?,
) {
    val density = LocalDensity.current
    val leftTarget = localSlot * stridePx
    val rightTarget = leftTarget + slotPx

    val leftEdge = remember { Animatable(0f) }
    val rightEdge = remember { Animatable(0f) }
    var placed by remember { mutableStateOf(false) }

    // 通道 A：连续进度插值（公式住 SegmentTabMath，与单测同源）
    val progressLeft = progressLocal?.let { SegmentTabMath.indicatorLeft(it, stridePx) }
    val progressRight = progressLeft?.let { it + slotPx }

    // 通道 B：离散弹簧（progress 非 null 时完全让位）
    LaunchedEffect(leftTarget, rightTarget, stridePx, progressLocal == null) {
        if (progressLocal != null) return@LaunchedEffect
        if (!placed) {
            leftEdge.snapTo(leftTarget)
            rightEdge.snapTo(rightTarget)
            placed = true
            return@LaunchedEffect
        }
        // 方向判定用「当前两条边」而非上次序号：拖动后松手时位置可能已越过目标格。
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

    // 首帧就位（通道 A 起步时）：若一开始就在拖动，先把弹簧基线对齐，
    // 否则松手回到 B 时弹簧会从 0 弹到当前位置（一帧可见的跳）。
    LaunchedEffect(progressLocal != null) {
        if (progressLocal == null || placed) return@LaunchedEffect
        leftEdge.snapTo(progressLeft ?: leftTarget)
        rightEdge.snapTo(progressRight ?: rightTarget)
        placed = true
    }

    val drawLeft = progressLeft ?: leftEdge.value
    val drawRight = progressRight ?: rightEdge.value
    if (!placed && progressLocal == null) return

    Box(
        modifier = Modifier
            .offset { IntOffset(x = drawLeft.roundToInt(), y = 0) }
            .width(with(density) { (drawRight - drawLeft).coerceAtLeast(0f).toDp() })
            .height(Dimens.segmentTabHeight)
            .clip(RoundedCornerShape(Dimens.segmentTabButtonCorner))
            .background(MaterialTheme.colorScheme.surfaceBright),
    )
}
