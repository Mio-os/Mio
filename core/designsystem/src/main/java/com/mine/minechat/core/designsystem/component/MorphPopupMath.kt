package com.mine.minechat.core.designsystem.component

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp

// 流式形态弹窗的锚点对齐偏好
enum class MorphPopupAlignment {
    /** 自动按锚点在视口中的水平位置决定贴左或贴右，纵向优先下方、空间不足翻上方。 */
    Auto,

    /** 居中对齐锚点（如底部胶囊/居中菜单）。 */
    CenterHorizontal,
}

// 单帧形态弹窗几何：外框圆角矩形（弹窗根坐标）+ 等比内容变换 + 双通道淡入进度
data class MorphPopupFrame(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val cornerRadius: Float,
    val scale: Float,
    val translateX: Float,
    val translateY: Float,
    val surfaceAlpha: Float,
    val contentAlpha: Float,
)

private const val MinMorphScale = 0.05f
private const val MaxMorphScale = 1.15f
private const val SurfaceRevealEnd = 0.18f
private const val ContentRevealStart = 0.12f
private const val ContentRevealSpan = 0.55f

// 计算弹窗最终目标矩形（弹窗根坐标系）：贴近锚点、防越界裁切
fun computeMorphPopupTargetRect(
    anchor: Rect,
    contentSize: IntSize,
    viewport: IntSize,
    marginPx: Float,
    gapPx: Float,
    alignment: MorphPopupAlignment = MorphPopupAlignment.Auto,
): Rect {
    val w = contentSize.width.toFloat().coerceAtLeast(1f)
    val h = contentSize.height.toFloat().coerceAtLeast(1f)
    val vw = viewport.width.toFloat().coerceAtLeast(w + marginPx * 2f)
    val vh = viewport.height.toFloat().coerceAtLeast(h + marginPx * 2f)

    val rawLeft = when (alignment) {
        MorphPopupAlignment.CenterHorizontal -> anchor.center.x - w / 2f
        MorphPopupAlignment.Auto -> {
            // 锚点位于右半屏时贴右沿展开（如顶栏「更多」「+」），左半屏时贴左沿展开
            if (anchor.center.x > vw / 2f) anchor.right - w else anchor.left
        }
    }
    val left = rawLeft.coerceIn(marginPx, (vw - marginPx - w).coerceAtLeast(marginPx))

    val belowTop = anchor.bottom + gapPx
    val aboveTop = anchor.top - gapPx - h
    val rawTop = when {
        belowTop + h <= vh - marginPx -> belowTop
        aboveTop >= marginPx -> aboveTop
        else -> if (vh - anchor.bottom >= anchor.top) belowTop else aboveTop
    }
    val top = rawTop.coerceIn(marginPx, (vh - marginPx - h).coerceAtLeast(marginPx))
    return Rect(left, top, left + w, top + h)
}

// 计算弹窗单帧 morph 几何：外框自 anchor 平滑过渡到 target，内容按外框宽占比等比缩放并居中对齐
fun computeMorphPopupFrame(
    anchor: Rect,
    target: Rect,
    contentSize: IntSize,
    progress: Float,
    cornerProgress: Float,
    anchorCornerPx: Float,
    targetCornerPx: Float,
): MorphPopupFrame {
    val p = progress.coerceIn(0f, 1.08f)
    val left = lerp(anchor.left, target.left, p)
    val top = lerp(anchor.top, target.top, p)
    val right = lerp(anchor.right, target.right, p)
    val bottom = lerp(anchor.bottom, target.bottom, p)

    val rectW = (right - left).coerceAtLeast(1f)
    val rectH = (bottom - top).coerceAtLeast(1f)
    val maxRadius = minOf(rectW, rectH) / 2f
    val cornerRadius = lerp(anchorCornerPx, targetCornerPx, cornerProgress.coerceIn(0f, 1f))
        .coerceIn(0f, maxRadius)

    val contentW = contentSize.width.toFloat().coerceAtLeast(1f)
    val contentH = contentSize.height.toFloat().coerceAtLeast(1f)
    val scale = (rectW / contentW).coerceIn(MinMorphScale, MaxMorphScale)
    val rectCenterX = (left + right) / 2f
    val rectCenterY = (top + bottom) / 2f
    val translateX = rectCenterX - (contentW / 2f) * scale
    val translateY = rectCenterY - (contentH / 2f) * scale

    val surfaceAlpha = (progress / SurfaceRevealEnd).coerceIn(0f, 1f)
    val contentAlpha = ((progress - ContentRevealStart) / ContentRevealSpan).coerceIn(0f, 1f)
    return MorphPopupFrame(
        left = left,
        top = top,
        right = right,
        bottom = bottom,
        cornerRadius = cornerRadius,
        scale = scale,
        translateX = translateX,
        translateY = translateY,
        surfaceAlpha = surfaceAlpha,
        contentAlpha = contentAlpha,
    )
}

private val MorphPopupBorderWidth = 0.75.dp
private val MorphPopupShadowOffsetNear = 2.dp
private val MorphPopupShadowOffsetFar = 6.dp
private const val ShadowAlphaNear = 0.08f
private const val ShadowAlphaFar = 0.05f
private const val BorderAlpha = 0.45f

// 绘制形态弹窗外框（双层柔和投影 + 圆角裁剪 + 等比缩放内容 + 发丝描边）
internal fun ContentDrawScope.drawMorphPopupContainer(
    frame: MorphPopupFrame,
    target: Rect,
    containerColor: Color,
    borderColor: Color,
    morphPath: Path,
    shadowPath: Path,
) {
    val l = frame.left - target.left
    val t = frame.top - target.top
    val r = frame.right - target.left
    val b = frame.bottom - target.top
    val cr = frame.cornerRadius
    val near = MorphPopupShadowOffsetNear.toPx()
    val far = MorphPopupShadowOffsetFar.toPx()

    shadowPath.rewind()
    shadowPath.addRoundRect(RoundRect(l, t + far, r, b + far, cr, cr))
    drawPath(shadowPath, Color.Black.copy(alpha = ShadowAlphaFar * frame.surfaceAlpha))
    shadowPath.rewind()
    shadowPath.addRoundRect(RoundRect(l, t + near, r, b + near, cr, cr))
    drawPath(shadowPath, Color.Black.copy(alpha = ShadowAlphaNear * frame.surfaceAlpha))

    morphPath.rewind()
    morphPath.addRoundRect(RoundRect(l, t, r, b, cr, cr))
    clipPath(morphPath) {
        drawRect(containerColor.copy(alpha = frame.surfaceAlpha))
        withTransform({
            translate(left = frame.translateX - target.left, top = frame.translateY - target.top)
            scale(scaleX = frame.scale, scaleY = frame.scale, pivot = Offset.Zero)
        }) {
            this@drawMorphPopupContainer.drawContent()
        }
    }
    drawPath(
        path = morphPath,
        color = borderColor.copy(alpha = BorderAlpha * frame.surfaceAlpha),
        style = Stroke(width = MorphPopupBorderWidth.toPx()),
    )
}
