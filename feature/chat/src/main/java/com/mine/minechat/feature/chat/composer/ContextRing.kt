package com.mine.minechat.feature.chat.composer

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.mine.minechat.core.designsystem.theme.ContextRingColors
import kotlin.math.PI

// 数值变化扫弧动画（切换会话 / 新回复落库后扫到新值）
private const val ContextRingAnimMs = 700

// 上下文环数据：胶囊周长 = 上下文窗口，最长段 = 最后一轮输入占比，其次 = 最后一轮输出占比。
// 画法：无轨道，只把「已用」段填色、空段保持透明；12 点方向起点顺时针，端点平头。窗口 ≤ 0 不画。
data class ContextRingData(
    val inputTokens: Int,
    val outputTokens: Int,
    val windowTokens: Int,
)

// 环的两段扫角（度）；合计超 360 截在 360（先保输入，再给输出剩多少算多少）。
internal data class ContextRingSweep(val inputDeg: Float, val outputDeg: Float)
internal fun contextRingSweep(inputTokens: Int, outputTokens: Int, windowTokens: Int): ContextRingSweep {
    if (windowTokens <= 0) return ContextRingSweep(0f, 0f)
    val inputRatio = (inputTokens.coerceAtLeast(0).toFloat() / windowTokens).coerceIn(0f, 1f)
    val outputRoom = (1f - inputRatio).coerceAtLeast(0f)
    val outputRatio = (outputTokens.coerceAtLeast(0).toFloat() / windowTokens).coerceIn(0f, outputRoom)
    return ContextRingSweep(inputDeg = inputRatio * 360f, outputDeg = outputRatio * 360f)
}

// 上下文环动画态：两个扫角 Animatable；取值只在 draw 阶段读 ⇒ 扫弧每帧只重绘不重组。
internal class ContextRingState internal constructor(
    private val inputDeg: Animatable<Float, AnimationVector1D>,
    private val outputDeg: Animatable<Float, AnimationVector1D>,
) {
    // 输入占胶囊周长的比例（0..1）。
    internal val inputFraction: Float get() = inputDeg.value / 360f
    // 输出占胶囊周长的比例（0..1）。
    internal val outputFraction: Float get() = outputDeg.value / 360f
}

// 记忆上下文环动画态：数值变了从当前值扫到新值；data 为 null 时目标归 0，环自然收掉。
@Composable
internal fun rememberContextRingState(data: ContextRingData?): ContextRingState {
    val target = contextRingSweep(
        inputTokens = data?.inputTokens ?: 0,
        outputTokens = data?.outputTokens ?: 0,
        windowTokens = data?.windowTokens ?: 0,
    )
    val inputDeg = remember { Animatable(0f) }
    val outputDeg = remember { Animatable(0f) }
    LaunchedEffect(target.inputDeg) {
        inputDeg.animateTo(target.inputDeg, tween(ContextRingAnimMs, easing = FastOutSlowInEasing))
    }
    LaunchedEffect(target.outputDeg) {
        outputDeg.animateTo(target.outputDeg, tween(ContextRingAnimMs, easing = FastOutSlowInEasing))
    }
    return remember(inputDeg, outputDeg) { ContextRingState(inputDeg, outputDeg) }
}

// 把环画在胶囊外沿 1dp 缝正中（几何由 DecorPillRingGeometry 给）：先输入、后输出，空段不画。
// 必须在 drawDecorPillHole() 之后调用；state 为 null 直接返回。
internal fun DrawScope.drawPillContextRing(
    geometry: DecorPillRingGeometry,
    state: ContextRingState?,
    colors: ContextRingColors,
) {
    if (state == null) return
    val inF = state.inputFraction.coerceIn(0f, 1f)
    val outF = state.outputFraction.coerceIn(0f, 1f - inF)
    if (inF <= 0f && outF <= 0f) return
    val style = Stroke(width = geometry.gap, cap = StrokeCap.Butt)
    fun strip(from: Float, to: Float, color: Color) {
        pillRingStrip(
            width = geometry.width, height = geometry.height, from = from, to = to,
            onLine = { x1, y1, x2, y2 ->
                drawLine(
                    color = color,
                    start = Offset(geometry.left + x1, geometry.top + y1),
                    end = Offset(geometry.left + x2, geometry.top + y2),
                    strokeWidth = geometry.gap,
                    cap = StrokeCap.Butt,
                )
            },
            onArc = { left, top, side, startDeg, sweepDeg ->
                drawArc(
                    color = color,
                    startAngle = startDeg,
                    sweepAngle = sweepDeg,
                    useCenter = false,
                    topLeft = Offset(geometry.left + left, geometry.top + top),
                    size = Size(side, side),
                    style = style,
                )
            },
        )
    }
    if (inF > 0f) strip(0f, inF, colors.input)
    if (outF > 0f) strip(inF, inF + outF, colors.output)
}

// 胶囊外沿周长的一段 [from, to]（比例 0..1），按顺时针从顶边中点起拆成线段/圆弧绘制指令：
// ① 顶边右半 → ② 右半圆 → ③ 底边 → ④ 左半圆 → ⑤ 顶边左半；inline 零分配，也是契约测试入口。
internal inline fun pillRingStrip(
    width: Float,
    height: Float,
    from: Float,
    to: Float,
    onLine: (x1: Float, y1: Float, x2: Float, y2: Float) -> Unit,
    onArc: (left: Float, top: Float, size: Float, startDeg: Float, sweepDeg: Float) -> Unit,
) {
    if (width <= 0f || height <= 0f) return
    val r = height / 2f
    val straight = (width - height).coerceAtLeast(0f)
    val arcLen = PI.toFloat() * r
    val half = straight / 2f
    val total = half * 2f + arcLen * 2f + straight
    if (total <= 0f) return
    val startLen = from.coerceIn(0f, 1f) * total
    val endLen = to.coerceIn(0f, 1f) * total
    if (endLen <= startLen) return
    val cx = width / 2f

    var cursor = 0f
    // ① 顶边右半：(cx,0) → (width-r,0)
    run {
        val len = half
        val s = (startLen - cursor).coerceAtLeast(0f)
        val e = (endLen - cursor).coerceAtMost(len)
        if (len > 0f && e > s) onLine(cx + s, 0f, cx + e, 0f)
        cursor += len
    }
    // ② 右半圆：圆心 (width-r, r)，-90° 起顺时针 180°
    run {
        val len = arcLen
        val s = (startLen - cursor).coerceAtLeast(0f)
        val e = (endLen - cursor).coerceAtMost(len)
        if (len > 0f && e > s) {
            val fs = s / len
            val fe = e / len
            onArc(width - 2f * r, 0f, 2f * r, -90f + 180f * fs, 180f * (fe - fs))
        }
        cursor += len
    }
    // ③ 底边：右往左 (width-r,height) → (r,height)
    run {
        val len = straight
        val s = (startLen - cursor).coerceAtLeast(0f)
        val e = (endLen - cursor).coerceAtMost(len)
        if (len > 0f && e > s) onLine(width - r - s, height, width - r - e, height)
        cursor += len
    }
    // ④ 左半圆：圆心 (r, r)，90° 起顺时针 180°
    run {
        val len = arcLen
        val s = (startLen - cursor).coerceAtLeast(0f)
        val e = (endLen - cursor).coerceAtMost(len)
        if (len > 0f && e > s) {
            val fs = s / len
            val fe = e / len
            onArc(0f, 0f, 2f * r, 90f + 180f * fs, 180f * (fe - fs))
        }
        cursor += len
    }
    // ⑤ 顶边左半：(r,0) → (cx,0)
    run {
        val len = half
        val s = (startLen - cursor).coerceAtLeast(0f)
        val e = (endLen - cursor).coerceAtMost(len)
        if (len > 0f && e > s) onLine(r + s, 0f, r + e, 0f)
        cursor += len
    }
}