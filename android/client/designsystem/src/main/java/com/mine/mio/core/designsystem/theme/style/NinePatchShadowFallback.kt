package com.mine.mio.core.designsystem.theme.style

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

private const val MaxCompactSoftwareDimPx = 512f
private const val MinCompactSoftwareScale = 0.25f

/**
 * 判定目标投影盒是否过小而无法容纳 9-patch 完整四角与 3σ 模糊留白；
 * 与 `bakeNinePatchShadow` 共用 `computeBakedPatchGeometry` 量化/缩放/取整几何，
 * 保证任何非紧凑盒绝不会进入 `drawNinePatchShadow` 的中线裁剪拼接分支。
 */
internal fun isCompactForNinePatch(
    boxW: Float,
    boxH: Float,
    radiusPx: Float,
    tlPx: Float,
    trPx: Float,
    brPx: Float,
    blPx: Float,
): Boolean {
    val geom = computeBakedPatchGeometry(radiusPx, tlPx, trPx, brPx, blPx)
    return boxW < geom.minNonCompactWidthPx || boxH < geom.minNonCompactHeightPx
}

/**
 * Android HWUI 自 API 28 (`Build.VERSION_CODES.P`) 起才在硬件 Canvas 上支持 `BlurMaskFilter`；
 * API 26–27 硬件 Canvas 必须回落到小型软件 Bitmap 渲染再回贴，避免阴影退化为无模糊硬块。
 */
internal fun supportsDirectBlurMaskFilter(
    isHardwareAccelerated: Boolean,
    sdkInt: Int = Build.VERSION.SDK_INT,
): Boolean = !isHardwareAccelerated || sdkInt >= Build.VERSION_CODES.P

internal data class CompactSoftwareShadowBitmap(
    val bitmap: Bitmap,
    val dstLeft: Float,
    val dstTop: Float,
    val dstRight: Float,
    val dstBottom: Float,
)

/**
 * 紧凑尺寸 9-patch 阴影的矢量直绘助手（按 `NinePatchShadowNode` 惰性创建并复用 Paint/Path/RectF；
 * API 26–27 硬件 Canvas 自动走有界软件 Bitmap 模糊回贴路径）。
 */
internal class NinePatchShadowFallback {
    private val rectF = RectF()
    private val dstRectF = RectF()
    private val radii = FloatArray(8)
    private val path = AndroidPath()
    private val outerPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        style = AndroidPaint.Style.FILL
    }
    private val solidPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        style = AndroidPaint.Style.FILL
    }
    private val holePaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        style = AndroidPaint.Style.FILL
        color = AndroidColor.WHITE // optical-color: alpha-only DST_OUT cutout mask
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    }
    private val bitmapPaint = AndroidPaint(
        AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG,
    )
    private var cachedBlurRadiusPx = Float.NaN
    private var cachedBlurFilter: BlurMaskFilter? = null

    fun drawCompactOuter(
        scope: DrawScope,
        boxLeft: Float,
        boxTop: Float,
        boxW: Float,
        boxH: Float,
        radiusPx: Float,
        tlPx: Float,
        trPx: Float,
        brPx: Float,
        blPx: Float,
        color: Color,
        useSoftwareBitmap: Boolean = radiusPx > MinBlurRadiusPx &&
            !supportsDirectBlurMaskFilter(scope.drawContext.canvas.nativeCanvas.isHardwareAccelerated),
    ) {
        val nativeCanvas = scope.drawContext.canvas.nativeCanvas
        if (useSoftwareBitmap) {
            val rendered = renderCompactOuterBitmap(
                boxLeft = boxLeft,
                boxTop = boxTop,
                boxW = boxW,
                boxH = boxH,
                radiusPx = radiusPx,
                tlPx = tlPx,
                trPx = trPx,
                brPx = brPx,
                blPx = blPx,
                color = color,
            ) ?: return
            dstRectF.set(rendered.dstLeft, rendered.dstTop, rendered.dstRight, rendered.dstBottom)
            nativeCanvas.drawBitmap(rendered.bitmap, null, dstRectF, bitmapPaint)
            return
        }
        buildRoundRectPath(boxLeft, boxTop, boxW, boxH, tlPx, trPx, brPx, blPx)
        outerPaint.color = color.toArgb()
        outerPaint.maskFilter = blurFilterFor(radiusPx)
        nativeCanvas.drawPath(path, outerPaint)
    }

    fun drawCompactInner(
        scope: DrawScope,
        boxLeft: Float,
        boxTop: Float,
        boxW: Float,
        boxH: Float,
        radiusPx: Float,
        tlPx: Float,
        trPx: Float,
        brPx: Float,
        blPx: Float,
        color: Color,
        useSoftwareBitmap: Boolean = radiusPx > MinBlurRadiusPx &&
            !supportsDirectBlurMaskFilter(scope.drawContext.canvas.nativeCanvas.isHardwareAccelerated),
    ) {
        val nativeCanvas = scope.drawContext.canvas.nativeCanvas
        val w = scope.size.width
        val h = scope.size.height
        if (useSoftwareBitmap) {
            val rendered = renderCompactInnerBitmap(
                surfaceW = w,
                surfaceH = h,
                boxLeft = boxLeft,
                boxTop = boxTop,
                boxW = boxW,
                boxH = boxH,
                radiusPx = radiusPx,
                tlPx = tlPx,
                trPx = trPx,
                brPx = brPx,
                blPx = blPx,
                color = color,
            ) ?: return
            dstRectF.set(rendered.dstLeft, rendered.dstTop, rendered.dstRight, rendered.dstBottom)
            nativeCanvas.drawBitmap(rendered.bitmap, null, dstRectF, bitmapPaint)
            return
        }
        val saveCount = nativeCanvas.saveLayer(0f, 0f, w, h, null)
        try {
            solidPaint.color = color.toArgb()
            nativeCanvas.drawRect(0f, 0f, w, h, solidPaint)
            buildRoundRectPath(boxLeft, boxTop, boxW, boxH, tlPx, trPx, brPx, blPx)
            holePaint.maskFilter = blurFilterFor(radiusPx)
            nativeCanvas.drawPath(path, holePaint)
        } finally {
            nativeCanvas.restoreToCount(saveCount)
        }
    }

    internal fun renderCompactOuterBitmap(
        boxLeft: Float,
        boxTop: Float,
        boxW: Float,
        boxH: Float,
        radiusPx: Float,
        tlPx: Float,
        trPx: Float,
        brPx: Float,
        blPx: Float,
        color: Color,
    ): CompactSoftwareShadowBitmap? {
        if (boxW <= 0f || boxH <= 0f) return null
        val pad = ceil(radiusPx * BlurPadMultiplier + BlurPadExtraPx)
        val left = floor(boxLeft - pad)
        val top = floor(boxTop - pad)
        val right = ceil(boxLeft + boxW + pad)
        val bottom = ceil(boxTop + boxH + pad)
        val spanW = right - left
        val spanH = bottom - top
        if (spanW <= 0f || spanH <= 0f) return null

        val scale = compactSoftwareScale(spanW, spanH)
        val bmpW = ceil(spanW * scale).toInt().coerceAtLeast(1)
        val bmpH = ceil(spanH * scale).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val swCanvas = AndroidCanvas(bitmap)
        buildRoundRectPath(
            boxLeft = (boxLeft - left) * scale,
            boxTop = (boxTop - top) * scale,
            boxW = boxW * scale,
            boxH = boxH * scale,
            tlPx = tlPx * scale,
            trPx = trPx * scale,
            brPx = brPx * scale,
            blPx = blPx * scale,
        )
        outerPaint.color = color.toArgb()
        outerPaint.maskFilter = blurFilterFor(radiusPx * scale)
        swCanvas.drawPath(path, outerPaint)
        return CompactSoftwareShadowBitmap(
            bitmap = bitmap,
            dstLeft = left,
            dstTop = top,
            dstRight = left + bmpW / scale,
            dstBottom = top + bmpH / scale,
        )
    }

    internal fun renderCompactInnerBitmap(
        surfaceW: Float,
        surfaceH: Float,
        boxLeft: Float,
        boxTop: Float,
        boxW: Float,
        boxH: Float,
        radiusPx: Float,
        tlPx: Float,
        trPx: Float,
        brPx: Float,
        blPx: Float,
        color: Color,
    ): CompactSoftwareShadowBitmap? {
        if (surfaceW <= 0f || surfaceH <= 0f) return null
        val scale = compactSoftwareScale(surfaceW, surfaceH)
        val bmpW = ceil(surfaceW * scale).toInt().coerceAtLeast(1)
        val bmpH = ceil(surfaceH * scale).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val swCanvas = AndroidCanvas(bitmap)
        solidPaint.color = color.toArgb()
        swCanvas.drawRect(0f, 0f, bmpW.toFloat(), bmpH.toFloat(), solidPaint)
        buildRoundRectPath(
            boxLeft = boxLeft * scale,
            boxTop = boxTop * scale,
            boxW = boxW * scale,
            boxH = boxH * scale,
            tlPx = tlPx * scale,
            trPx = trPx * scale,
            brPx = brPx * scale,
            blPx = blPx * scale,
        )
        holePaint.maskFilter = blurFilterFor(radiusPx * scale)
        swCanvas.drawPath(path, holePaint)
        return CompactSoftwareShadowBitmap(
            bitmap = bitmap,
            dstLeft = 0f,
            dstTop = 0f,
            dstRight = bmpW / scale,
            dstBottom = bmpH / scale,
        )
    }

    private fun compactSoftwareScale(spanW: Float, spanH: Float): Float {
        val maxDim = max(spanW, spanH)
        return if (maxDim > MaxCompactSoftwareDimPx) {
            (MaxCompactSoftwareDimPx / maxDim).coerceAtLeast(MinCompactSoftwareScale)
        } else {
            1f
        }
    }

    private fun buildRoundRectPath(
        boxLeft: Float,
        boxTop: Float,
        boxW: Float,
        boxH: Float,
        tlPx: Float,
        trPx: Float,
        brPx: Float,
        blPx: Float,
    ) {
        rectF.set(boxLeft, boxTop, boxLeft + boxW, boxTop + boxH)
        radii[0] = tlPx
        radii[1] = tlPx
        radii[2] = trPx
        radii[3] = trPx
        radii[4] = brPx
        radii[5] = brPx
        radii[6] = blPx
        radii[7] = blPx
        path.rewind()
        path.addRoundRect(rectF, radii, AndroidPath.Direction.CW)
    }

    private fun blurFilterFor(radiusPx: Float): BlurMaskFilter? {
        if (radiusPx <= MinBlurRadiusPx) return null
        if (cachedBlurRadiusPx != radiusPx) {
            cachedBlurRadiusPx = radiusPx
            cachedBlurFilter = BlurMaskFilter(radiusPx, BlurMaskFilter.Blur.NORMAL)
        }
        return cachedBlurFilter
    }
}
