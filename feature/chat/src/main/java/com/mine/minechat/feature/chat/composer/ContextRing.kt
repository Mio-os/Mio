package com.mine.minechat.feature.chat.composer

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.contextRingColors

// 环宽：1dp —— 从发送按钮原有的 32dp 圆内缘「削」出来，不放大按钮（2026-10-22 用户拍板）
private val ContextRingStroke = 1.dp
// 数值变化扫弧动画（切换会话 / 新回复落库后扫到新值）
private const val ContextRingAnimMs = 700

/**
 * 发送按钮上的上下文环（2026-10-22）：
 * 整圈轨道 = 上下文窗口（分母），最亮段 = **最后一轮输入**占比，中间色段 = **最后一轮输出**占比，
 * 亮段 + 中间段 = 下一轮预估上下文。从 12 点方向顺时针，圆头端点，与数据详情页圆环同款画法。
 *
 * [inputTokens]/[outputTokens] 取**最后一轮**真实 usage（不是任务累计）；两者合计 ≥ 窗口时只夹角度、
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

/** 覆盖在发送按钮内容层的环（调用方给 matchParentSize；Surface 已把内容裁成圆形）。 */
@Composable
internal fun ContextRingOverlay(data: ContextRingData, modifier: Modifier = Modifier) {
    val colors = contextRingColors()
    val target = contextRingSweep(data.inputTokens, data.outputTokens, data.windowTokens)
    val inputDeg = remember { Animatable(0f) }
    val outputDeg = remember { Animatable(0f) }
    // 两个扫角各自动画：数值变了扫过去；首次组合从 0 长出
    LaunchedEffect(target.inputDeg) {
        inputDeg.animateTo(target.inputDeg, tween(ContextRingAnimMs, easing = FastOutSlowInEasing))
    }
    LaunchedEffect(target.outputDeg) {
        outputDeg.animateTo(target.outputDeg, tween(ContextRingAnimMs, easing = FastOutSlowInEasing))
    }

    Canvas(modifier) {
        val stroke = ContextRingStroke.toPx()
        // 描边中线内缩半个线宽 ⇒ 外缘正好落在 32dp 圆边界内（不新增尺寸）
        val arcSize = size.minDimension - stroke
        if (arcSize <= 0f) return@Canvas
        val topLeft = Offset((size.width - arcSize) / 2f, (size.height - arcSize) / 2f)
        val arcBounds = Size(arcSize, arcSize)
        // 轨道（最弱色）：整圈 = 100% 窗口
        drawArc(
            color = colors.track,
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = topLeft,
            size = arcBounds,
            style = Stroke(width = stroke),
        )
        // 先画输入（亮），再画输出（中间）——用户指定的叠放顺序
        val inDeg = inputDeg.value
        val outDeg = outputDeg.value
        if (inDeg > 0f) {
            drawArc(
                color = colors.input,
                startAngle = -90f,
                sweepAngle = inDeg,
                useCenter = false,
                topLeft = topLeft,
                size = arcBounds,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
        }
        if (outDeg > 0f) {
            drawArc(
                color = colors.output,
                startAngle = -90f + inDeg,
                sweepAngle = outDeg,
                useCenter = false,
                topLeft = topLeft,
                size = arcBounds,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
        }
    }
}
