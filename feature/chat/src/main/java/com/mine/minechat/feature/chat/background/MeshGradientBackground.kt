package com.mine.minechat.feature.chat.background

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.InfiniteTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.extendColors
import kotlin.math.cos
import kotlin.math.sin

// 动态网格渐变背景：基础色 + 3 个沿近圆轨道漂移的径向光斑，色彩统一取自 MaterialTheme.extendColors（随明暗自动切换）。
// 动画进度延后到 Canvas 绘制阶段读取，避免组合阶段每帧重组。
@Composable
fun MeshGradientBackground(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "mesh_gradient")

    val ext = MaterialTheme.extendColors
    val colors = remember(ext) {
        GradientColors(base = ext.meshBase, blob1 = ext.meshBlob1, blob2 = ext.meshBlob2, blob3 = ext.meshBlob3)
    }

    val blob1Progress = animateBlobProgress(transition, 0, periodMs = 14_000)
    val blob2Progress = animateBlobProgress(transition, 1, periodMs = 17_000)
    val blob3Progress = animateBlobProgress(transition, 2, periodMs = 20_000)

    Canvas(modifier = modifier.fillMaxSize()) {
        val canvasSize = size
        val maxDim = maxOf(canvasSize.width, canvasSize.height)
        val blob1Offset = computeBlobOffset(blob1Progress.value, 0)
        val blob2Offset = computeBlobOffset(blob2Progress.value, 1)
        val blob3Offset = computeBlobOffset(blob3Progress.value, 2)

        // 基础色
        drawRect(color = colors.base)

        drawRect(
            brush = Brush.radialGradient(
                colors = colors.blob1Stops,
                center = Offset(canvasSize.width * blob1Offset.x, canvasSize.height * blob1Offset.y),
                radius = maxDim * 0.7f,
            ),
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = colors.blob2Stops,
                center = Offset(canvasSize.width * blob2Offset.x, canvasSize.height * blob2Offset.y),
                radius = maxDim * 0.6f,
            ),
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = colors.blob3Stops,
                center = Offset(canvasSize.width * blob3Offset.x, canvasSize.height * blob3Offset.y),
                radius = maxDim * 0.5f,
            ),
        )
    }
}

private class GradientColors(
    val base: Color,
    blob1: Color,
    blob2: Color,
    blob3: Color,
) {
    val blob1Stops = listOf(blob1, blob1.copy(alpha = 0.0f))
    val blob2Stops = listOf(blob2, blob2.copy(alpha = 0.0f))
    val blob3Stops = listOf(blob3, blob3.copy(alpha = 0.0f))
}

@Composable
private fun animateBlobProgress(
    transition: InfiniteTransition,
    index: Int,
    periodMs: Int,
): State<Float> = transition.animateFloat(
    initialValue = 0f,
    targetValue = 1f,
    animationSpec = infiniteRepeatable(
        animation = tween(durationMillis = periodMs, easing = LinearEasing),
        repeatMode = RepeatMode.Reverse,
    ),
    label = "blob_${index}_progress",
)

private fun computeBlobOffset(progress: Float, index: Int): Offset {
    val phaseOffset = index * 2.094f // 120 度（弧度）
    val eased = FastOutSlowInEasing.transform(progress)
    val angle = eased * 2f * Math.PI.toFloat() + phaseOffset
    val radius = 0.25f + 0.15f * sin(eased * Math.PI.toFloat())
    return Offset(
        x = 0.5f + radius * cos(angle),
        y = 0.5f + radius * sin(angle * 0.7f),
    )
}

@Preview(showBackground = true, widthDp = 400, heightDp = 800)
@Composable
private fun MeshGradientBackgroundPreview() {
    MineChatTheme {
        MeshGradientBackground()
    }
}