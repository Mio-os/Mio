package com.mine.mio.feature.chat.background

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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RadialGradientShader
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.extendColors
import kotlin.math.cos
import kotlin.math.sin

private const val AmbientMeshFrameRateHz = 24f
private const val StaticBlob1Progress = 0.25f
private const val StaticBlob2Progress = 0.52f
private const val StaticBlob3Progress = 0.78f

// 动态网格渐变背景：基础色 + 3 个沿近圆轨道漂移的径向光斑，色彩统一取自 MaterialTheme.extendColors。
// - 遵守 LocalReducedMotion 与 LocalNavForeground：减动效或页面退居后台栈时冻结静态帧，零后台 VSync 唤醒；
// - 活跃期声明 24Hz 低帧率偏好（不阻挡滚动期 LazyColumn 的峰值高刷投票），并复用单位 RadialGradientShader + 矩阵变换，零每帧 JNI Shader 分配。
@Composable
fun MeshGradientBackground(modifier: Modifier = Modifier) {
    val reducedMotion = LocalReducedMotion.current
    val isForeground = LocalNavForeground.current
    val animate = !reducedMotion && isForeground

    val ext = MaterialTheme.extendColors
    val colors = remember(ext) {
        GradientColors(base = ext.meshBase, blob1 = ext.meshBlob1, blob2 = ext.meshBlob2, blob3 = ext.meshBlob3)
    }

    val blob1Progress: State<Float>
    val blob2Progress: State<Float>
    val blob3Progress: State<Float>
    if (animate) {
        val transition = rememberInfiniteTransition(label = "mesh_gradient")
        blob1Progress = animateBlobProgress(transition, 0, periodMs = 14_000)
        blob2Progress = animateBlobProgress(transition, 1, periodMs = 17_000)
        blob3Progress = animateBlobProgress(transition, 2, periodMs = 20_000)
    } else {
        blob1Progress = remember { mutableFloatStateOf(StaticBlob1Progress) }
        blob2Progress = remember { mutableFloatStateOf(StaticBlob2Progress) }
        blob3Progress = remember { mutableFloatStateOf(StaticBlob3Progress) }
    }

    val frameRateMod = if (animate) Modifier.preferredFrameRate(AmbientMeshFrameRateHz) else Modifier
    Canvas(modifier = modifier.fillMaxSize().then(frameRateMod)) {
        val canvasSize = size
        val maxDim = maxOf(canvasSize.width, canvasSize.height)
        if (maxDim <= 0f) return@Canvas
        val blob1Offset = computeBlobOffset(blob1Progress.value, 0)
        val blob2Offset = computeBlobOffset(blob2Progress.value, 1)
        val blob3Offset = computeBlobOffset(blob3Progress.value, 2)

        drawRect(color = colors.base)
        drawUnitBlob(
            brush = colors.blob1Brush,
            centerX = canvasSize.width * blob1Offset.x,
            centerY = canvasSize.height * blob1Offset.y,
            radius = maxDim * 0.7f,
        )
        drawUnitBlob(
            brush = colors.blob2Brush,
            centerX = canvasSize.width * blob2Offset.x,
            centerY = canvasSize.height * blob2Offset.y,
            radius = maxDim * 0.6f,
        )
        drawUnitBlob(
            brush = colors.blob3Brush,
            centerX = canvasSize.width * blob3Offset.x,
            centerY = canvasSize.height * blob3Offset.y,
            radius = maxDim * 0.5f,
        )
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawUnitBlob(
    brush: ShaderBrush,
    centerX: Float,
    centerY: Float,
    radius: Float,
) {
    if (radius <= 0f) return
    withTransform({
        translate(left = centerX, top = centerY)
        scale(scaleX = radius, scaleY = radius, pivot = Offset.Zero)
    }) {
        drawCircle(brush = brush, radius = 1f, center = Offset.Zero)
    }
}

private fun unitRadialBrush(color: Color): ShaderBrush {
    val stops = listOf(color, color.copy(alpha = 0.0f))
    return object : ShaderBrush() {
        override fun createShader(size: Size): Shader =
            RadialGradientShader(center = Offset.Zero, radius = 1f, colors = stops)
    }
}

private class GradientColors(
    val base: Color,
    blob1: Color,
    blob2: Color,
    blob3: Color,
) {
    val blob1Brush: ShaderBrush = unitRadialBrush(blob1)
    val blob2Brush: ShaderBrush = unitRadialBrush(blob2)
    val blob3Brush: ShaderBrush = unitRadialBrush(blob3)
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
    MioTheme {
        MeshGradientBackground()
    }
}
