package com.mine.minechat.feature.chat.composer

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

// 居中装饰胶囊（原模型选择药丸淡化）私有绘制参数（宽高共享尺寸见 ComposerDimens）：
// 毛玻璃下中心透明（糊层透出）、四周留 1dp 格线浮出，内嵌白线把手。
// 绘制拆两层（2026-09-20 共享元素手术；2026-09-21 拆飞行改整页缩放，节点自绘结构保留）：
// 挖格线留在气泡后处理（drawDecorPillHole），胶囊面视觉落到胶囊节点自身（drawDecorPillFace）
// ——随聊天页缩放变换（graphicsLayer）一同缩放，锚点上报见 ComposerBottomRow
// 胶囊四周「挖 1dp 格线」留空（露出气泡背后背景，让胶囊独立浮出）
private val decorPillHoleGap = 1.dp
private val decorPillLineWidth = 32.dp
private val decorPillLineHeight = 4.dp  // 高 4dp（对齐 M3 拖拽把手）
private val decorPillLineBottomInset = 8.dp  // 白线底边距胶囊底
// 胶囊外缘四色渐变描边宽（生成周期动态动画，对齐 texiao2 的 1.5px 描边取整 1dp）
private val pillBorderStroke = 1.dp
// 描边渐变带色标（demo 谷歌色：蓝 → 红 → 黄 → 绿，偏移对齐 texiao2 的 0 / 36.63% / 64.69% / 98.91%）
private val pillBorderColorStops = arrayOf(
    0f to Color(0xFF4285F4),
    0.3663f to Color(0xFFEA4335),
    0.6469f to Color(0xFFFBBC05),
    0.9891f to Color(0xFF34A853),
)

/**
 * 缝的几何（px，气泡层坐标）：胶囊外扩一个缝宽得到的体育场形，圆角 = 半高。
 * **缝（[drawDecorPillHole] 的 Clear）与上下文环（[drawPillContextRing]）共用同一份几何**——
 * 环必须正好落在缝的正中，两处各算一次必然漂移。
 */
internal class DecorPillRingGeometry(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    /** 缝宽（= 环宽，1dp）。 */
    val gap: Float,
)

/** 按气泡层自身尺寸解出缝的几何：水平居中、底边距气泡底 = 底部 Spacer（[ComposerDimens.barMargin]）。 */
internal fun DrawScope.decorPillRingGeometry(): DecorPillRingGeometry {
    val gap = decorPillHoleGap.toPx()
    val capsuleW = ComposerDimens.pillWidth.toPx()
    val capsuleH = ComposerDimens.buttonSize.toPx()
    val capsuleLeft = (size.width - capsuleW) / 2f
    val capsuleTop = size.height - ComposerDimens.barMargin.toPx() - capsuleH
    return DecorPillRingGeometry(
        left = capsuleLeft - gap,
        top = capsuleTop - gap,
        width = capsuleW + gap * 2f,
        height = capsuleH + gap * 2f,
        gap = gap,
    )
}

/**
 * 气泡层：沿胶囊四周挖 1dp 环形格线（露出气泡背后背景，胶囊独立浮出）。
 * 胶囊中心不画实色，直接透出下层 hazeBlur 糊层 = 毛玻璃胶囊。
 * 调用层需已开启离屏合成（CompositingStrategy.Offscreen），Clear 才不会捅穿窗口根。
 * 胶囊面视觉（白线把手 + 四色描边）已移至胶囊节点自绘 [drawDecorPillFace]。
 *
 * 2026-10-25：这条缝同时是上下文环的「隐形轨道」——[drawPillContextRing] 之后画在同一几何上，
 * 只填已用比例，所以本函数**必须先执行**（Clear 会擦掉同层先画的一切）。
 */
internal fun DrawScope.drawDecorPillHole() {
    val ring = decorPillRingGeometry()
    drawRoundRect(
        color = Color.Black, // Clear 只认区域，颜色值无意义
        topLeft = Offset(ring.left, ring.top),
        size = Size(ring.width, ring.height),
        cornerRadius = CornerRadius(ring.height / 2f, ring.height / 2f),
        style = Stroke(width = ring.gap), // 只挖 1dp 环，不挖实心（保留胶囊中心的糊层）
        blendMode = BlendMode.Clear,
    )
}

/**
 * 胶囊节点层（节点边界 = 胶囊本体）：内底白线把手 + 生成周期动态四色描边
 * （等待期呼吸闪烁 [pulseAlpha]、接收期旋转 [spinDeg]；空闲/关闭不画）。
 * 画在节点自身而非气泡后处理（2026-09-21 home 拆飞行改整页缩放：面视觉随聊天页变换一同缩放）。
 */
internal fun DrawScope.drawDecorPillFace(
    messageAnimation: Boolean,
    generating: Boolean,
    awaitingFirstToken: Boolean,
    pulseAlpha: Float,
    spinDeg: Float,
) {
    // 胶囊内底部的纯白横线（拖拽把手样式）
    val lineW = decorPillLineWidth.toPx()
    val lineH = decorPillLineHeight.toPx()
    val lineLeft = (size.width - lineW) / 2f
    val lineTop = size.height - decorPillLineBottomInset.toPx() - lineH
    drawRoundRect(
        color = Color.White,
        topLeft = Offset(lineLeft, lineTop),
        size = Size(lineW, lineH),
        cornerRadius = CornerRadius(lineH / 2f, lineH / 2f),
    )
    // 生成周期动态动画：胶囊外缘 1dp 四色描边（等待期呼吸闪烁、接收期旋转；空闲/关闭不画）
    if (messageAnimation && generating) {
        drawPillBorderStroke(
            capsuleLeft = 0f,
            capsuleTop = 0f,
            capsuleW = size.width,
            capsuleH = size.height,
            strokeW = pillBorderStroke.toPx(),
            degrees = if (awaitingFirstToken) 0f else spinDeg,
            alpha = if (awaitingFirstToken) pulseAlpha else 1f,
        )
    }
}

/** 胶囊外缘 1dp 四色渐变描边：一条四色「线性渐变带」随 [degrees] 沿边框轨迹流动（复刻 texiao2 旋转渐变层），透明度 [alpha]。 */
private fun DrawScope.drawPillBorderStroke(
    capsuleLeft: Float,
    capsuleTop: Float,
    capsuleW: Float,
    capsuleH: Float,
    strokeW: Float,
    degrees: Float,
    alpha: Float,
) {
    val cx = capsuleLeft + capsuleW / 2f
    val cy = capsuleTop + capsuleH / 2f
    // 渐变带取对角线半径，任意角度都能覆盖整条边框；方向随 degrees 旋转 → 颜色带沿胶囊轮廓流动
    val radius = sqrt(capsuleW * capsuleW + capsuleH * capsuleH) / 2f
    val rad = degrees * (PI.toFloat() / 180f)
    val dx = cos(rad)
    val dy = sin(rad)
    val brush = Brush.linearGradient(
        colorStops = pillBorderColorStops,
        start = Offset(cx - dx * radius, cy - dy * radius),
        end = Offset(cx + dx * radius, cy + dy * radius),
    )
    drawRoundRect(
        brush = brush,
        topLeft = Offset(capsuleLeft + strokeW / 2f, capsuleTop + strokeW / 2f),
        size = Size(capsuleW - strokeW, capsuleH - strokeW),
        cornerRadius = CornerRadius((capsuleH - strokeW) / 2f, (capsuleH - strokeW) / 2f),
        alpha = alpha,
        style = Stroke(width = strokeW),
    )
}
