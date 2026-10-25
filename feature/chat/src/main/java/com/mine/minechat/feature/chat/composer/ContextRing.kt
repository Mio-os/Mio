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

/**
 * 输入栏装饰胶囊外沿的上下文环数据（2026-10-25 自发送按钮 32dp 圆内缘迁出）：
 * **胶囊周长 = 上下文窗口（分母）**，最长段 = **最后一轮输入**占比，其次 = **最后一轮输出**占比，
 * 两段合计 = 下一轮预估上下文。
 *
 * 画法口径（用户拍板）：**没有轨道**——胶囊四周那条 1dp 透明缝本身就是轨道，环只把「已用」的那段缝
 * 填上颜色，空着的部分保持透明（背景照旧透出）；起点 12 点方向（胶囊顶边中点），**顺时针**；
 * 端点平头（Butt）＝「刚好填到这里」，不做圆头外溢。
 *
 * [inputTokens]/[outputTokens] 取**最后一轮**真实 usage（不是任务累计）；两者合计 ≥ 窗口时只夹比例、
 * 颜色照旧不变（用户拍板不警示）。窗口 ≤ 0（未选模型 / 模型已删）不画。
 */
data class ContextRingData(
    val inputTokens: Int,
    val outputTokens: Int,
    val windowTokens: Int,
)

/** 环的两段扫角（度）；合计超过 360 时截在 360（先保输入，再给输出剩多少算多少）。 */
internal data class ContextRingSweep(val inputDeg: Float, val outputDeg: Float)
internal fun contextRingSweep(inputTokens: Int, outputTokens: Int, windowTokens: Int): ContextRingSweep {
    if (windowTokens <= 0) return ContextRingSweep(0f, 0f)
    val inputRatio = (inputTokens.coerceAtLeast(0).toFloat() / windowTokens).coerceIn(0f, 1f)
    val outputRoom = (1f - inputRatio).coerceAtLeast(0f)
    val outputRatio = (outputTokens.coerceAtLeast(0).toFloat() / windowTokens).coerceIn(0f, outputRoom)
    return ContextRingSweep(inputDeg = inputRatio * 360f, outputDeg = outputRatio * 360f)
}

/**
 * 上下文环的动画态：两个扫角 Animatable。取值（[inputFraction]/[outputFraction]）**只在 draw 阶段读**
 * （`drawWithContent` 里读 Animatable.value）⇒ 扫弧每帧只重绘、不重组。
 */
internal class ContextRingState internal constructor(
    private val inputDeg: Animatable<Float, AnimationVector1D>,
    private val outputDeg: Animatable<Float, AnimationVector1D>,
) {
    /** 输入占胶囊周长的比例（0..1）。 */
    internal val inputFraction: Float get() = inputDeg.value / 360f
    /** 输出占胶囊周长的比例（0..1）。 */
    internal val outputFraction: Float get() = outputDeg.value / 360f
}

/**
 * 记忆上下文环动画态：数值变了就从当前值扫到新值（首次组合从 0 长出）。
 * data 为 null（未选模型 / 窗口未知 / 生成中让位）时目标归 0，环自然收掉。
 */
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

/**
 * 把环画在胶囊外沿那条 **1dp 缝的正中**（几何由 [DecorPillRingGeometry] 给，缝与环共用）：
 * 先输入（最强）、后输出（次强）；空着的部分不画（缝保持透明）。
 * 必须在气泡层 `drawDecorPillHole()` **之后**调用——否则会被那道 Clear 一起擦掉。
 * [state] 为 null（生成中让位 / 窗口未知）直接返回；环值在 draw 阶段读 ⇒ 只重绘不重组。
 */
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

/**
 * 胶囊（体育场形，圆角 = 半高）外沿周长的一段 [from, to]（比例 0..1，超界夹取），按**顺时针、从顶边中点起**
 * 拆成「线段 / 圆弧」两类绘制指令：
 * ① 顶边右半 → ② 右半圆 → ③ 底边（右往左）→ ④ 左半圆 → ⑤ 顶边左半。
 *
 * 入参单位与被绘制层一致（调用方传 px，测试传纯数字）；坐标为**环矩形局部坐标**（左上角 0,0），
 * 由调用方加偏移。inline + 回调 ⇒ 绘制路径零分配；也是契约测试的唯一入口。
 */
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