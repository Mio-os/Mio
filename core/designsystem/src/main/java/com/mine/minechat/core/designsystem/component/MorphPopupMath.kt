package com.mine.minechat.core.designsystem.component

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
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

// 单帧形态弹窗几何：外框圆角矩形 + FlClash 同款 min(宽比,高比) 等比内容变换 + 触发态/展示态交叉淡化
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
    val triggerAlpha: Float,
    val contentAlpha: Float,
) {
    val width: Float get() = (right - left).coerceAtLeast(1f)
    val height: Float get() = (bottom - top).coerceAtLeast(1f)
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
}

private const val MinMorphScale = 0.05f
private const val MaxMorphScale = 1.12f
private const val SurfaceRevealEnd = 0.16f
private const val TriggerFadeSpeed = 2.6f
private const val ContentRevealStart = 0.14f
private const val ContentRevealSpan = 0.56f

// 计算弹窗最终目标矩形（同窗根坐标系）：贴近锚点、扣除底部软键盘高度、防越界裁切
fun computeMorphPopupTargetRect(
    anchor: Rect,
    contentSize: IntSize,
    viewport: IntSize,
    marginPx: Float,
    gapPx: Float,
    alignment: MorphPopupAlignment = MorphPopupAlignment.Auto,
    bottomInsetPx: Float = 0f,
    preferAbove: Boolean = false,
): Rect {
    val w = contentSize.width.toFloat().coerceAtLeast(1f)
    val h = contentSize.height.toFloat().coerceAtLeast(1f)
    val vw = viewport.width.toFloat().coerceAtLeast(w + marginPx * 2f)
    val vh = viewport.height.toFloat().coerceAtLeast(h + marginPx * 2f)
    val usableBottom = (vh - bottomInsetPx.coerceAtLeast(0f) - marginPx).coerceAtLeast(marginPx + h)

    val rawLeft = when (alignment) {
        MorphPopupAlignment.CenterHorizontal -> anchor.center.x - w / 2f
        MorphPopupAlignment.Auto -> {
            if (anchor.center.x > vw / 2f) anchor.right - w else anchor.left
        }
    }
    val left = rawLeft.coerceIn(marginPx, (vw - marginPx - w).coerceAtLeast(marginPx))

    val belowTop = anchor.bottom + gapPx
    val aboveTop = anchor.top - gapPx - h
    val fitsBelow = belowTop + h <= usableBottom
    val fitsAbove = aboveTop >= marginPx
    val rawTop = if (preferAbove) {
        when {
            fitsAbove -> aboveTop
            fitsBelow -> belowTop
            else -> if (anchor.top >= usableBottom - anchor.bottom) aboveTop else belowTop
        }
    } else {
        when {
            fitsBelow -> belowTop
            fitsAbove -> aboveTop
            else -> if (usableBottom - anchor.bottom >= anchor.top) belowTop else aboveTop
        }
    }
    val top = rawTop.coerceIn(marginPx, (usableBottom - h).coerceAtLeast(marginPx))
    return Rect(left, top, left + w, top + h)
}

// 计算单帧 morph 几何：单一时钟同步外框与圆角（零错拍），内容按 min(宽比,高比) 完整等比缩放在圆角壳内
fun computeMorphPopupFrame(
    anchor: Rect,
    target: Rect,
    contentSize: IntSize,
    progress: Float,
    anchorCornerPx: Float,
    targetCornerPx: Float,
): MorphPopupFrame {
    val p = progress.coerceIn(0f, 1.06f)
    val left = lerp(anchor.left, target.left, p)
    val top = lerp(anchor.top, target.top, p)
    val right = lerp(anchor.right, target.right, p)
    val bottom = lerp(anchor.bottom, target.bottom, p)

    val rectW = (right - left).coerceAtLeast(1f)
    val rectH = (bottom - top).coerceAtLeast(1f)
    val maxRadius = minOf(rectW, rectH) / 2f
    val cornerRadius = lerp(anchorCornerPx, targetCornerPx, p.coerceIn(0f, 1f)).coerceIn(0f, maxRadius)

    val contentW = contentSize.width.toFloat().coerceAtLeast(1f)
    val contentH = contentSize.height.toFloat().coerceAtLeast(1f)
    val scale = minOf(rectW / contentW, rectH / contentH).coerceIn(MinMorphScale, MaxMorphScale)
    val rectCenterX = (left + right) / 2f
    val rectCenterY = (top + bottom) / 2f
    val translateX = rectCenterX - (contentW / 2f) * scale
    val translateY = rectCenterY - (contentH / 2f) * scale

    val surfaceAlpha = (progress / SurfaceRevealEnd).coerceIn(0f, 1f)
    val triggerAlpha = (1f - progress * TriggerFadeSpeed).coerceIn(0f, 1f)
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
        triggerAlpha = triggerAlpha,
        contentAlpha = contentAlpha,
    )
}

private val MorphShadowOffsetNear = 2.dp
private val MorphShadowOffsetFar = 6.dp
private val MorphShadowReach = 16.dp
private const val ShadowAlphaNear = 0.08f
private const val ShadowAlphaFar = 0.05f

// FlClash 同款 EvenOdd 镂空外阴影：把圆角框内部挖空再画投影，半透明毛玻璃/淡入期绝对零残影
internal fun DrawScope.drawMorphPopupOuterShadow(
    frame: MorphPopupFrame,
    morphPath: Path,
    cutoutPath: Path,
    shadowPath: Path,
) {
    if (frame.surfaceAlpha <= 0.01f) return
    val cr = frame.cornerRadius
    val reach = MorphShadowReach.toPx()
    val near = MorphShadowOffsetNear.toPx()
    val far = MorphShadowOffsetFar.toPx()

    morphPath.rewind()
    morphPath.addRoundRect(RoundRect(frame.left, frame.top, frame.right, frame.bottom, cr, cr))

    cutoutPath.rewind()
    cutoutPath.fillType = PathFillType.EvenOdd
    cutoutPath.addRect(Rect(frame.left - reach, frame.top - reach, frame.right + reach, frame.bottom + reach))
    cutoutPath.addPath(morphPath)

    clipPath(cutoutPath) {
        shadowPath.rewind()
        shadowPath.addRoundRect(RoundRect(frame.left, frame.top + far, frame.right, frame.bottom + far, cr, cr))
        drawPath(shadowPath, Color.Black.copy(alpha = ShadowAlphaFar * frame.surfaceAlpha))
        shadowPath.rewind()
        shadowPath.addRoundRect(RoundRect(frame.left, frame.top + near, frame.right, frame.bottom + near, cr, cr))
        drawPath(shadowPath, Color.Black.copy(alpha = ShadowAlphaNear * frame.surfaceAlpha))
    }
}

// 在固定终态尺寸的菜单内容上做圆角裁剪 + 等比缩放中心对齐（零重排、与变形底壳同帧锁死）
internal fun ContentDrawScope.drawMorphScaledContent(
    frame: MorphPopupFrame,
    target: Rect,
    morphPath: Path,
) {
    val l = frame.left - target.left
    val t = frame.top - target.top
    val r = frame.right - target.left
    val b = frame.bottom - target.top
    val cr = frame.cornerRadius

    morphPath.rewind()
    morphPath.addRoundRect(RoundRect(l, t, r, b, cr, cr))
    clipPath(morphPath) {
        withTransform({
            translate(left = frame.translateX - target.left, top = frame.translateY - target.top)
            scale(scaleX = frame.scale, scaleY = frame.scale, pivot = Offset.Zero)
        }) {
            this@drawMorphScaledContent.drawContent()
        }
    }
}
