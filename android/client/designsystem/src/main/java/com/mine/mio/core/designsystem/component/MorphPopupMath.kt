package com.mine.mio.core.designsystem.component

import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.mine.mio.core.designsystem.theme.style.DefaultSmoothMotionTokens
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
import com.mine.mio.core.designsystem.theme.style.springSpec

// 统一容器变形物理规格：同一套临界阻尼弹簧（无超调、亚像素收尾），按容器尺度分小浮层与全屏两档。
// 局部门板（MorphPopup）与全屏路由（HomeZoomPane）共享同一套弹簧物理、时长推导与帧几何算法。
enum class ContainerMorphPreset(
    val openStiffness: Float,
    val closeStiffness: Float,
    val visibilityThreshold: Float,
) {
    /** 局部锚定浮层（后台中心 / 会话配置 / 附件菜单）：轻快利落。 */
    Popup(openStiffness = 520f, closeStiffness = 650f, visibilityThreshold = 0.001f),

    /** 全屏页面容器（Chat ↔ Home）：大面积舒展不冲，进约 0.42s / 回约 0.38s。 */
    FullScreen(openStiffness = 340f, closeStiffness = 420f, visibilityThreshold = 0.003f),
    ;

    fun openSpec(
        motion: StyleMotionTokens = DefaultSmoothMotionTokens,
        reducedMotion: Boolean = false,
    ): FiniteAnimationSpec<Float> =
        motion.springSpec(Spring.DampingRatioNoBouncy, openStiffness, visibilityThreshold, reducedMotion)

    fun closeSpec(
        motion: StyleMotionTokens = DefaultSmoothMotionTokens,
        reducedMotion: Boolean = false,
    ): FiniteAnimationSpec<Float> =
        motion.springSpec(Spring.DampingRatioNoBouncy, closeStiffness, visibilityThreshold, reducedMotion)

    fun openDurationMillis(): Int = springDurationMillis(openSpec())

    fun closeDurationMillis(): Int = springDurationMillis(closeSpec())
}

private fun springDurationMillis(spec: FiniteAnimationSpec<Float>): Int {
    val nanos = spec.vectorize(Float.VectorConverter).getDurationNanos(
        initialValue = AnimationVector1D(0f),
        targetValue = AnimationVector1D(1f),
        initialVelocity = AnimationVector1D(0f),
    )
    return ((nanos + 999_999L) / 1_000_000L).toInt().coerceAtLeast(1)
}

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
private const val MaxMorphScale = 1f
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

fun computeMorphContentAlpha(progress: Float): Float =
    ((progress - ContentRevealStart) / ContentRevealSpan).coerceIn(0f, 1f)

// 计算单帧 morph 几何：单一时钟同步外框与圆角（零错拍），内容按 min(宽比,高比) 完整等比缩放在圆角壳内
fun computeMorphPopupFrame(
    anchor: Rect,
    target: Rect,
    contentSize: IntSize,
    progress: Float,
    anchorCornerPx: Float,
    targetCornerPx: Float,
): MorphPopupFrame {
    val p = progress.coerceIn(0f, 1f)
    val left = lerp(anchor.left, target.left, p)
    val top = lerp(anchor.top, target.top, p)
    val right = lerp(anchor.right, target.right, p)
    val bottom = lerp(anchor.bottom, target.bottom, p)

    val rectW = (right - left).coerceAtLeast(1f)
    val rectH = (bottom - top).coerceAtLeast(1f)
    val maxRadius = minOf(rectW, rectH) / 2f
    val cornerRadius = lerp(anchorCornerPx, targetCornerPx, p).coerceIn(0f, maxRadius)

    val contentW = contentSize.width.toFloat().coerceAtLeast(1f)
    val contentH = contentSize.height.toFloat().coerceAtLeast(1f)
    val scale = minOf(rectW / contentW, rectH / contentH).coerceIn(MinMorphScale, MaxMorphScale)
    val rectCenterX = (left + right) / 2f
    val rectCenterY = (top + bottom) / 2f
    val translateX = rectCenterX - (contentW / 2f) * scale
    val translateY = rectCenterY - (contentH / 2f) * scale

    val surfaceAlpha = (progress / SurfaceRevealEnd).coerceIn(0f, 1f)
    val triggerAlpha = (1f - progress * TriggerFadeSpeed).coerceIn(0f, 1f)
    val contentAlpha = computeMorphContentAlpha(progress)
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

private fun DrawScope.setMorphShapePath(
    path: Path,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    cornerRadius: Float,
    shape: Shape? = null,
    sharpGeometry: Boolean = false,
) {
    path.rewind()
    val width = (right - left).coerceAtLeast(0f)
    val height = (bottom - top).coerceAtLeast(0f)
    if (sharpGeometry || shape === RectangleShape || (shape == null && cornerRadius <= 0f)) {
        path.addRect(Rect(left, top, right, bottom))
        return
    }
    if (shape != null) {
        val outline = shape.createOutline(Size(width, height), layoutDirection, this)
        path.addOutline(outline)
        if (left != 0f || top != 0f) {
            path.translate(Offset(left, top))
        }
        return
    }
    path.addRoundRect(RoundRect(left, top, right, bottom, cornerRadius, cornerRadius))
}

// FlClash 同款 EvenOdd 镂空外阴影：把轮廓内部挖空再画投影，半透明毛玻璃/淡入期绝对零残影
fun DrawScope.drawMorphPopupOuterShadow(
    frame: MorphPopupFrame,
    morphPath: Path,
    cutoutPath: Path,
    shadowPath: Path,
    shadowColor: Color,
    shape: Shape? = null,
    sharpGeometry: Boolean = false,
) {
    if (frame.surfaceAlpha <= 0.01f) return
    val cr = if (sharpGeometry) 0f else frame.cornerRadius
    val reach = MorphShadowReach.toPx()
    val near = MorphShadowOffsetNear.toPx()
    val far = MorphShadowOffsetFar.toPx()

    setMorphShapePath(morphPath, frame.left, frame.top, frame.right, frame.bottom, cr, shape, sharpGeometry)

    cutoutPath.rewind()
    cutoutPath.fillType = PathFillType.EvenOdd
    cutoutPath.addRect(Rect(frame.left - reach, frame.top - reach, frame.right + reach, frame.bottom + reach))
    cutoutPath.addPath(morphPath)

    clipPath(cutoutPath) {
        setMorphShapePath(shadowPath, frame.left, frame.top + far, frame.right, frame.bottom + far, cr, shape, sharpGeometry)
        drawPath(shadowPath, shadowColor.copy(alpha = ShadowAlphaFar * frame.surfaceAlpha))
        setMorphShapePath(shadowPath, frame.left, frame.top + near, frame.right, frame.bottom + near, cr, shape, sharpGeometry)
        drawPath(shadowPath, shadowColor.copy(alpha = ShadowAlphaNear * frame.surfaceAlpha))
    }
}

// 整页容器变形单帧绘制（与 MorphPopup 同构：可选 EvenOdd 镂空外阴影 + 形状/锐角裁剪 + 实底淡入 + 等比缩放内容）
fun ContentDrawScope.drawMorphContainerFrame(
    frame: MorphPopupFrame,
    backgroundColor: Color,
    shadowColor: Color,
    morphPath: Path,
    shadowMorphPath: Path,
    shadowCutoutPath: Path,
    shadowDrawPath: Path,
    shape: Shape? = null,
    sharpGeometry: Boolean = false,
    drawShadow: Boolean = true,
) {
    if (drawShadow) {
        drawMorphPopupOuterShadow(
            frame = frame,
            morphPath = shadowMorphPath,
            cutoutPath = shadowCutoutPath,
            shadowPath = shadowDrawPath,
            shadowColor = shadowColor,
            shape = shape,
            sharpGeometry = sharpGeometry,
        )
    }
    val cr = if (sharpGeometry) 0f else frame.cornerRadius
    setMorphShapePath(morphPath, frame.left, frame.top, frame.right, frame.bottom, cr, shape, sharpGeometry)
    clipPath(morphPath) {
        drawRect(backgroundColor.copy(alpha = frame.surfaceAlpha))
        withTransform({
            translate(left = frame.translateX, top = frame.translateY)
            scale(scaleX = frame.scale, scaleY = frame.scale, pivot = Offset.Zero)
        }) {
            this@drawMorphContainerFrame.drawContent()
        }
    }
}

// 在固定终态尺寸的菜单内容上做轮廓/锐角裁剪 + 等比缩放中心对齐（零重排、与变形底壳同帧锁死）
internal fun ContentDrawScope.drawMorphScaledContent(
    frame: MorphPopupFrame,
    target: Rect,
    morphPath: Path,
    shape: Shape? = null,
    sharpGeometry: Boolean = false,
) {
    val l = frame.left - target.left
    val t = frame.top - target.top
    val r = frame.right - target.left
    val b = frame.bottom - target.top
    val cr = if (sharpGeometry) 0f else frame.cornerRadius

    setMorphShapePath(morphPath, l, t, r, b, cr, shape, sharpGeometry)
    clipPath(morphPath) {
        withTransform({
            translate(left = frame.translateX - target.left, top = frame.translateY - target.top)
            scale(scaleX = frame.scale, scaleY = frame.scale, pivot = Offset.Zero)
        }) {
            this@drawMorphScaledContent.drawContent()
        }
    }
}
