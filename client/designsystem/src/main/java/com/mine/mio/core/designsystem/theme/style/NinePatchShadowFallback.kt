package com.mine.mio.core.designsystem.theme.style

import android.graphics.BlurMaskFilter
import android.graphics.Color as AndroidColor
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import kotlin.math.max

/**
 * 判定目标投影盒是否过小而无法容纳 9-patch 完整四角与 3σ 模糊留白；
 * 命中紧凑分支时跳过 9-patch 烘焙与中线拼接，直接矢量模糊绘制以彻底消除中线接缝与无谓位图缓存。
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
    val padFull = radiusPx * BlurPadMultiplier + BlurPadExtraPx
    val leftInnerFull = max(tlPx, blPx) + padFull
    val rightInnerFull = max(trPx, brPx) + padFull
    val topInnerFull = max(tlPx, trPx) + padFull
    val bottomInnerFull = max(blPx, brPx) + padFull
    return boxW < leftInnerFull + rightInnerFull || boxH < topInnerFull + bottomInnerFull
}

/**
 * 紧凑尺寸 9-patch 阴影的零烘焙矢量直绘助手（按 `NinePatchShadowNode` 惰性创建并复用 Paint/Path/RectF）。
 */
internal class NinePatchShadowFallback {
    private val rectF = RectF()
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
        color = AndroidColor.WHITE
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    }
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
    ) {
        buildRoundRectPath(boxLeft, boxTop, boxW, boxH, tlPx, trPx, brPx, blPx)
        outerPaint.color = color.toArgb()
        outerPaint.maskFilter = blurFilterFor(radiusPx)
        scope.drawContext.canvas.nativeCanvas.drawPath(path, outerPaint)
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
    ) {
        val nativeCanvas = scope.drawContext.canvas.nativeCanvas
        val w = scope.size.width
        val h = scope.size.height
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
