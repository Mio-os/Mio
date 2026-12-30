package com.mine.mio.feature.chat.composer

import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Shader
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.DrawResult
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.sqrt

// 居中装饰胶囊私有绘制参数（宽高共享尺寸见 ComposerDimens）：
// 挖格线留在气泡后处理（drawDecorPillHole），胶囊面视觉落到胶囊节点自身（drawDecorPillFace）。
private val decorPillHoleGap = 1.dp
private val decorPillLineWidth = 32.dp
private val decorPillLineHeight = 4.dp  // 高 4dp（对齐 M3 拖拽把手）
private val decorPillLineBottomInset = 8.dp  // 白线底边距胶囊底
// 胶囊外缘四色渐变描边宽（生成周期动态动画，对齐 texiao2 的 1.5px 描边取整 1dp）
private val pillBorderStroke = 1.dp
// 描边渐变带色标位置（对齐 texiao2 的 0 / 36.63% / 64.69% / 98.91%，颜色取自 MaterialTheme.extendColors）
private val pillBorderStopOffsets = floatArrayOf(0f, 0.3663f, 0.6469f, 0.9891f)

// 缝的几何（px，气泡层坐标）：胶囊外扩一个缝宽的体育场形；挖格线与上下文环共用同一份几何，避免漂移。
internal class DecorPillRingGeometry(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    // 缝宽（= 环宽，1dp）。
    val gap: Float,
) {
    val stroke = Stroke(width = gap)
}

// 按气泡层自身尺寸解出缝的几何：水平居中、底边距底沿 = bottomInset。
internal fun CacheDrawScope.decorPillRingGeometry(
    bottomInset: Dp = ComposerDimens.barMargin,
): DecorPillRingGeometry {
    val gap = decorPillHoleGap.toPx()
    val capsuleW = ComposerDimens.pillWidth.toPx()
    val capsuleH = ComposerDimens.buttonSize.toPx()
    val capsuleLeft = (size.width - capsuleW) / 2f
    val capsuleTop = size.height - bottomInset.toPx() - capsuleH
    return DecorPillRingGeometry(
        left = capsuleLeft - gap,
        top = capsuleTop - gap,
        width = capsuleW + gap * 2f,
        height = capsuleH + gap * 2f,
        gap = gap,
    )
}

// 气泡层：沿胶囊四周挖 1dp 环形格线，胶囊中心透出 hazeBlur 糊层 = 毛玻璃胶囊；调用层需已开启离屏合成。
// 必须先于上下文环执行（Clear 会擦掉同层先画的一切）。
internal fun DrawScope.drawDecorPillHole(
    ring: DecorPillRingGeometry,
    sharpGeometry: Boolean = false,
) {
    drawRoundRect(
        color = Color.Black, // optical-color: offscreen BlendMode.Clear alpha punch-out mask (RGB channel unused)
        topLeft = Offset(ring.left, ring.top),
        size = Size(ring.width, ring.height),
        cornerRadius = if (sharpGeometry) CornerRadius.Zero else CornerRadius(ring.height / 2f, ring.height / 2f),
        style = ring.stroke, // 只挖 1dp 环，不挖实心（保留胶囊中心的糊层）
        blendMode = BlendMode.Clear,
    )
}

// 胶囊节点的尺寸与密度决定把手和描边几何。等待首字时只更新透明度，接收中才复用单一 Shader + Matrix 旋转渐变（消除每帧 Kotlin Brush/数组分配）。
internal fun CacheDrawScope.drawDecorPillFace(
    handleColor: Color,
    borderStops: Array<Pair<Float, Color>>,
    borderAnimating: Boolean,
    awaitingFirstToken: Boolean,
    pulseAlpha: () -> Float,
    spinDeg: () -> Float,
    sharpGeometry: Boolean = false,
): DrawResult {
    val handle = Size(decorPillLineWidth.toPx(), decorPillLineHeight.toPx())
    val handleTop = Offset((size.width - handle.width) / 2f, size.height - decorPillLineBottomInset.toPx() - handle.height)
    val handleRadius = if (sharpGeometry) CornerRadius.Zero else CornerRadius(handle.height / 2f)
    val strokeW = pillBorderStroke.toPx()
    val stroke = if (borderAnimating) Stroke(width = strokeW) else null
    val borderTop = Offset(strokeW / 2f, strokeW / 2f)
    val border = Size(size.width - strokeW, size.height - strokeW)
    val borderRadius = if (sharpGeometry) CornerRadius.Zero else CornerRadius(border.height / 2f)
    val center = Offset(size.width / 2f, size.height / 2f)
    val radius = sqrt(size.width * size.width + size.height * size.height) / 2f
    val borderShader = if (borderAnimating && borderStops.isNotEmpty()) {
        val colors = IntArray(borderStops.size) { borderStops[it].second.toArgb() }
        val positions = FloatArray(borderStops.size) { borderStops[it].first }
        LinearGradient(
            center.x - radius,
            center.y,
            center.x + radius,
            center.y,
            colors,
            positions,
            Shader.TileMode.CLAMP,
        )
    } else {
        null
    }
    val shaderMatrix = if (borderShader != null && !awaitingFirstToken) Matrix() else null
    val cachedBrush = borderShader?.let { shader ->
        object : ShaderBrush() {
            override fun createShader(size: Size): Shader = shader
        }
    }
    return onDrawBehind {
        drawRoundRect(handleColor, handleTop, handle, handleRadius)
        if (stroke != null && borderShader != null && cachedBrush != null) {
            if (shaderMatrix != null) {
                shaderMatrix.setRotate(spinDeg(), center.x, center.y)
                borderShader.setLocalMatrix(shaderMatrix)
            }
            drawRoundRect(
                brush = cachedBrush,
                topLeft = borderTop,
                size = border,
                cornerRadius = borderRadius,
                alpha = if (awaitingFirstToken) pulseAlpha() else 1f,
                style = stroke,
            )
        }
    }
}

internal fun pillBorderColorStops(blue: Color, red: Color, yellow: Color, green: Color): Array<Pair<Float, Color>> =
    arrayOf(
        pillBorderStopOffsets[0] to blue,
        pillBorderStopOffsets[1] to red,
        pillBorderStopOffsets[2] to yellow,
        pillBorderStopOffsets[3] to green,
    )
