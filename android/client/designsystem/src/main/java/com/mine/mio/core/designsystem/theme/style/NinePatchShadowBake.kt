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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// 尺寸无关 9-patch 高斯阴影烘焙与缓存引擎：
// 按「内外类型 × 模糊半径 × 四角圆角」烘焙白色 Alpha ARGB_8888 9-patch 纹理（单张上限 512×512 = 1MB，
// 全局 LRU 同时受条目数上限 48 与总字节预算 8MB 约束），
// 绘制期按目标尺寸拆 9 块 GPU blit 并以 ColorFilter.tint 着色（明影/暗影共用同一纹理），
// 流式气泡从 100px 涨到 10000px 全程零重新烘焙、零纹理上传。

internal enum class ShadowPatchKind {
    Outer,
    Inner,
}

internal data class ShadowPatchKey(
    val kind: ShadowPatchKind,
    val radiusHalfPx: Int,
    val tlPx: Int,
    val trPx: Int,
    val brPx: Int,
    val blPx: Int,
)

internal data class BakedNinePatchShadow(
    val image: ImageBitmap,
    val scale: Float,
    val padScaled: Int,
    val leftInnerScaled: Int,
    val rightInnerScaled: Int,
    val topInnerScaled: Int,
    val bottomInnerScaled: Int,
    val bmpW: Int,
    val bmpH: Int,
) {
    val byteCount: Long get() = bmpW.toLong() * bmpH.toLong() * BytesPerArgb8888Pixel
}

private const val BytesPerArgb8888Pixel = 4L
internal const val MaxCachedNinePatchShadows = 48
internal const val MaxCachedNinePatchShadowBytes = 8L * 1024L * 1024L
// Android Skia BlurMaskFilter(r, NORMAL) 的 3σ 支撑半径为 3*(r/√3 + 0.5) ≈ 1.732r + 1.5，取 1.75f + 2px 避免外缘光晕裁切。
internal const val BlurPadMultiplier = 1.75f
internal const val BlurPadExtraPx = 2f
private const val BlurDownscaleThresholdPx = 12f
private const val HalfBakeScale = 0.5f
private const val FullBakeScale = 1f
private const val MinBakeScale = 0.25f
private const val StretchZonePx = 4
private const val MaxBakedPatchDimPx = 512
internal const val MinBlurRadiusPx = 0.25f

internal object NinePatchShadowCache {
    private val lock = Any()
    private val bakeCounter = AtomicInteger(0)
    private var totalCachedBytes: Long = 0L
    private val lru = LinkedHashMap<ShadowPatchKey, BakedNinePatchShadow>(32, 0.75f, true)

    fun getOrBake(
        kind: ShadowPatchKind,
        radiusPx: Float,
        tlPx: Float,
        trPx: Float,
        brPx: Float,
        blPx: Float,
    ): BakedNinePatchShadow {
        val qRadiusHalf = (radiusPx * 2f).roundToInt().coerceAtLeast(0)
        val qTl = tlPx.roundToInt().coerceAtLeast(0)
        val qTr = trPx.roundToInt().coerceAtLeast(0)
        val qBr = brPx.roundToInt().coerceAtLeast(0)
        val qBl = blPx.roundToInt().coerceAtLeast(0)
        val key = ShadowPatchKey(kind, qRadiusHalf, qTl, qTr, qBr, qBl)
        synchronized(lock) {
            lru[key]?.let { return it }
        }
        val baked = bakeNinePatchShadow(
            kind = kind,
            radiusPx = qRadiusHalf * 0.5f,
            tlPx = qTl.toFloat(),
            trPx = qTr.toFloat(),
            brPx = qBr.toFloat(),
            blPx = qBl.toFloat(),
        )
        synchronized(lock) {
            lru[key]?.let { return it }
            lru[key] = baked
            totalCachedBytes += baked.byteCount
            bakeCounter.incrementAndGet()
            val iter = lru.entries.iterator()
            while (
                lru.size > 1 &&
                iter.hasNext() &&
                (lru.size > MaxCachedNinePatchShadows || totalCachedBytes > MaxCachedNinePatchShadowBytes)
            ) {
                val eldest = iter.next()
                totalCachedBytes -= eldest.value.byteCount
                iter.remove()
            }
            return baked
        }
    }

    fun clear() {
        synchronized(lock) {
            lru.clear()
            totalCachedBytes = 0L
        }
    }

    fun clearForTest() {
        clear()
        bakeCounter.set(0)
    }

    fun sizeForTest(): Int = synchronized(lock) { lru.size }

    fun cachedBytesForTest(): Long = synchronized(lock) { totalCachedBytes }

    fun bakeCountForTest(): Int = bakeCounter.get()
}

internal fun clearNinePatchShadowCacheForTest() = NinePatchShadowCache.clearForTest()

internal fun ninePatchShadowCacheSizeForTest(): Int = NinePatchShadowCache.sizeForTest()

internal fun ninePatchShadowCachedBytesForTest(): Long = NinePatchShadowCache.cachedBytesForTest()

internal fun ninePatchShadowBakeCountForTest(): Int = NinePatchShadowCache.bakeCountForTest()

internal fun getOrBakeNinePatchShadowForTest(
    kind: ShadowPatchKind,
    radiusPx: Float,
    tlPx: Float,
    trPx: Float,
    brPx: Float,
    blPx: Float,
): BakedNinePatchShadow = NinePatchShadowCache.getOrBake(kind, radiusPx, tlPx, trPx, brPx, blPx)

internal data class BakedPatchGeometry(
    val scale: Float,
    val scaledRadius: Float,
    val padScaled: Int,
    val sTl: Float,
    val sTr: Float,
    val sBr: Float,
    val sBl: Float,
    val leftInnerScaled: Int,
    val rightInnerScaled: Int,
    val topInnerScaled: Int,
    val bottomInnerScaled: Int,
) {
    val minNonCompactWidthPx: Float
        get() {
            val invScale = 1f / scale
            return leftInnerScaled * invScale + rightInnerScaled * invScale
        }

    val minNonCompactHeightPx: Float
        get() {
            val invScale = 1f / scale
            return topInnerScaled * invScale + bottomInnerScaled * invScale
        }
}

internal fun computeBakedPatchGeometry(
    radiusPx: Float,
    tlPx: Float,
    trPx: Float,
    brPx: Float,
    blPx: Float,
): BakedPatchGeometry {
    val qRadius = (radiusPx * 2f).roundToInt().coerceAtLeast(0) * 0.5f
    val qTl = tlPx.roundToInt().coerceAtLeast(0).toFloat()
    val qTr = trPx.roundToInt().coerceAtLeast(0).toFloat()
    val qBr = brPx.roundToInt().coerceAtLeast(0).toFloat()
    val qBl = blPx.roundToInt().coerceAtLeast(0).toFloat()

    var scale = if (qRadius >= BlurDownscaleThresholdPx) HalfBakeScale else FullBakeScale
    val rawPad = qRadius * BlurPadMultiplier + BlurPadExtraPx
    val estW = 4f * rawPad + max(qTl, qBl) + max(qTr, qBr) + StretchZonePx / scale
    val estH = 4f * rawPad + max(qTl, qTr) + max(qBl, qBr) + StretchZonePx / scale
    val maxEst = max(estW, estH)
    if (maxEst * scale > MaxBakedPatchDimPx) {
        scale = (MaxBakedPatchDimPx / maxEst).coerceAtLeast(MinBakeScale)
    }

    val scaledRadius = qRadius * scale
    val padScaled = ceil(scaledRadius * BlurPadMultiplier + BlurPadExtraPx).toInt().coerceAtLeast(1)
    val sTl = qTl * scale
    val sTr = qTr * scale
    val sBr = qBr * scale
    val sBl = qBl * scale

    val leftInnerScaled = ceil(max(sTl, sBl)).toInt() + padScaled
    val rightInnerScaled = ceil(max(sTr, sBr)).toInt() + padScaled
    val topInnerScaled = ceil(max(sTl, sTr)).toInt() + padScaled
    val bottomInnerScaled = ceil(max(sBl, sBr)).toInt() + padScaled

    return BakedPatchGeometry(
        scale = scale,
        scaledRadius = scaledRadius,
        padScaled = padScaled,
        sTl = sTl,
        sTr = sTr,
        sBr = sBr,
        sBl = sBl,
        leftInnerScaled = leftInnerScaled,
        rightInnerScaled = rightInnerScaled,
        topInnerScaled = topInnerScaled,
        bottomInnerScaled = bottomInnerScaled,
    )
}

internal fun bakeNinePatchShadow(
    kind: ShadowPatchKind,
    radiusPx: Float,
    tlPx: Float,
    trPx: Float,
    brPx: Float,
    blPx: Float,
): BakedNinePatchShadow {
    val geom = computeBakedPatchGeometry(radiusPx, tlPx, trPx, brPx, blPx)
    val padScaled = geom.padScaled
    val leftInnerScaled = geom.leftInnerScaled
    val rightInnerScaled = geom.rightInnerScaled
    val topInnerScaled = geom.topInnerScaled
    val bottomInnerScaled = geom.bottomInnerScaled

    val boxW = (leftInnerScaled + StretchZonePx + rightInnerScaled).toFloat()
    val boxH = (topInnerScaled + StretchZonePx + bottomInnerScaled).toFloat()
    val bmpW = (padScaled * 2 + leftInnerScaled + StretchZonePx + rightInnerScaled).coerceAtLeast(4)
    val bmpH = (padScaled * 2 + topInnerScaled + StretchZonePx + bottomInnerScaled).coerceAtLeast(4)

    val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bitmap)
    val boxLeft = padScaled.toFloat()
    val boxTop = padScaled.toFloat()
    val rectPath = AndroidPath().apply {
        val radii = floatArrayOf(geom.sTl, geom.sTl, geom.sTr, geom.sTr, geom.sBr, geom.sBr, geom.sBl, geom.sBl)
        addRoundRect(
            RectF(boxLeft, boxTop, boxLeft + boxW, boxTop + boxH),
            radii,
            AndroidPath.Direction.CW,
        )
    }
    val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.WHITE // optical-color: alpha-only nine-patch shadow mask (RGB unused)
        style = AndroidPaint.Style.FILL
        if (geom.scaledRadius > MinBlurRadiusPx) {
            maskFilter = BlurMaskFilter(geom.scaledRadius, BlurMaskFilter.Blur.NORMAL)
        }
    }
    canvas.drawPath(rectPath, paint)
    if (kind == ShadowPatchKind.Inner) {
        // 与 Compose InnerShadowRenderer 一致：Src(不透明白) XOR Dst(模糊白) = 1 - alpha，
        // 外部=1、内部中心=0、边缘平滑过渡。
        val xorPaint = AndroidPaint().apply {
            color = AndroidColor.WHITE // optical-color: alpha-only PorterDuff.Mode.XOR inner shadow mask
            xfermode = PorterDuffXfermode(PorterDuff.Mode.XOR)
        }
        canvas.drawRect(0f, 0f, bmpW.toFloat(), bmpH.toFloat(), xorPaint)
    }
    return BakedNinePatchShadow(
        image = bitmap.asImageBitmap(),
        scale = geom.scale,
        padScaled = padScaled,
        leftInnerScaled = leftInnerScaled,
        rightInnerScaled = rightInnerScaled,
        topInnerScaled = topInnerScaled,
        bottomInnerScaled = bottomInnerScaled,
        bmpW = bmpW,
        bmpH = bmpH,
    )
}

internal fun resolveClampedCornerRadii(
    shape: Shape,
    size: Size,
    layoutDirection: LayoutDirection,
    density: Density,
    out: FloatArray,
) {
    if (shape === RectangleShape || size.width <= 0f || size.height <= 0f) {
        out[0] = 0f
        out[1] = 0f
        out[2] = 0f
        out[3] = 0f
        return
    }
    val rounded = shape as RoundedCornerShape
    var topStart = rounded.topStart.toPx(size, density).coerceAtLeast(0f)
    var topEnd = rounded.topEnd.toPx(size, density).coerceAtLeast(0f)
    var bottomEnd = rounded.bottomEnd.toPx(size, density).coerceAtLeast(0f)
    var bottomStart = rounded.bottomStart.toPx(size, density).coerceAtLeast(0f)

    // 与 Skia SkRRect / CornerBasedShape 一致：任一边两圆角之和超过边长时按统一比例缩放。
    val minDimension = min(size.width, size.height)
    if (topStart + bottomStart > minDimension) {
        val scale = minDimension / (topStart + bottomStart)
        topStart *= scale
        bottomStart *= scale
    }
    if (topEnd + bottomEnd > minDimension) {
        val scale = minDimension / (topEnd + bottomEnd)
        topEnd *= scale
        bottomEnd *= scale
    }
    var tl: Float
    var tr: Float
    var br: Float
    var bl: Float
    if (layoutDirection == LayoutDirection.Ltr) {
        tl = topStart
        tr = topEnd
        br = bottomEnd
        bl = bottomStart
    } else {
        tl = topEnd
        tr = topStart
        br = bottomStart
        bl = bottomEnd
    }
    var clampScale = 1f
    if (tl + tr > size.width && tl + tr > 0f) clampScale = min(clampScale, size.width / (tl + tr))
    if (bl + br > size.width && bl + br > 0f) clampScale = min(clampScale, size.width / (bl + br))
    if (tl + bl > size.height && tl + bl > 0f) clampScale = min(clampScale, size.height / (tl + bl))
    if (tr + br > size.height && tr + br > 0f) clampScale = min(clampScale, size.height / (tr + br))
    if (clampScale < 1f) {
        tl *= clampScale
        tr *= clampScale
        br *= clampScale
        bl *= clampScale
    }
    out[0] = tl
    out[1] = tr
    out[2] = br
    out[3] = bl
}

internal fun DrawScope.drawNinePatchShadow(
    baked: BakedNinePatchShadow,
    boxLeft: Float,
    boxTop: Float,
    boxW: Float,
    boxH: Float,
    colorFilter: ColorFilter,
    skipCenter: Boolean,
) {
    val invScale = 1f / baked.scale
    val padFull = baked.padScaled * invScale
    val leftInnerFull = baked.leftInnerScaled * invScale
    val rightInnerFull = baked.rightInnerScaled * invScale
    val topInnerFull = baked.topInnerScaled * invScale
    val bottomInnerFull = baked.bottomInnerScaled * invScale

    val dx0 = (boxLeft - padFull).roundToInt()
    val dx3 = (boxLeft + boxW + padFull).roundToInt()
    val dx1: Int
    val dx2: Int
    val sx0 = 0
    val sx1: Int
    val sx2: Int
    val sx3 = baked.bmpW
    if (boxW >= leftInnerFull + rightInnerFull) {
        dx1 = (boxLeft + leftInnerFull).roundToInt().coerceIn(dx0, dx3)
        dx2 = (boxLeft + boxW - rightInnerFull).roundToInt().coerceIn(dx1, dx3)
        sx1 = baked.padScaled + baked.leftInnerScaled
        sx2 = baked.bmpW - baked.padScaled - baked.rightInnerScaled
    } else {
        val totalInner = (leftInnerFull + rightInnerFull).coerceAtLeast(1f)
        val availL = boxW * (leftInnerFull / totalInner)
        val availR = boxW - availL
        dx1 = (boxLeft + availL).roundToInt().coerceIn(dx0, dx3)
        dx2 = dx1
        sx1 = ((padFull + availL) * baked.scale).roundToInt().coerceIn(1, baked.padScaled + baked.leftInnerScaled)
        sx2 = (baked.bmpW - ((padFull + availR) * baked.scale).roundToInt())
            .coerceIn(baked.bmpW - baked.padScaled - baked.rightInnerScaled, baked.bmpW - 1)
    }

    val dy0 = (boxTop - padFull).roundToInt()
    val dy3 = (boxTop + boxH + padFull).roundToInt()
    val dy1: Int
    val dy2: Int
    val sy0 = 0
    val sy1: Int
    val sy2: Int
    val sy3 = baked.bmpH
    if (boxH >= topInnerFull + bottomInnerFull) {
        dy1 = (boxTop + topInnerFull).roundToInt().coerceIn(dy0, dy3)
        dy2 = (boxTop + boxH - bottomInnerFull).roundToInt().coerceIn(dy1, dy3)
        sy1 = baked.padScaled + baked.topInnerScaled
        sy2 = baked.bmpH - baked.padScaled - baked.bottomInnerScaled
    } else {
        val totalInner = (topInnerFull + bottomInnerFull).coerceAtLeast(1f)
        val availT = boxH * (topInnerFull / totalInner)
        val availB = boxH - availT
        dy1 = (boxTop + availT).roundToInt().coerceIn(dy0, dy3)
        dy2 = dy1
        sy1 = ((padFull + availT) * baked.scale).roundToInt().coerceIn(1, baked.padScaled + baked.topInnerScaled)
        sy2 = (baked.bmpH - ((padFull + availB) * baked.scale).roundToInt())
            .coerceIn(baked.bmpH - baked.padScaled - baked.bottomInnerScaled, baked.bmpH - 1)
    }

    val img = baked.image
    drawPatchCell(img, sx0, sy0, sx1 - sx0, sy1 - sy0, dx0, dy0, dx1 - dx0, dy1 - dy0, colorFilter)
    drawPatchCell(img, sx1, sy0, sx2 - sx1, sy1 - sy0, dx1, dy0, dx2 - dx1, dy1 - dy0, colorFilter)
    drawPatchCell(img, sx2, sy0, sx3 - sx2, sy1 - sy0, dx2, dy0, dx3 - dx2, dy1 - dy0, colorFilter)
    drawPatchCell(img, sx0, sy1, sx1 - sx0, sy2 - sy1, dx0, dy1, dx1 - dx0, dy2 - dy1, colorFilter)
    if (!skipCenter) {
        drawPatchCell(img, sx1, sy1, sx2 - sx1, sy2 - sy1, dx1, dy1, dx2 - dx1, dy2 - dy1, colorFilter)
    }
    drawPatchCell(img, sx2, sy1, sx3 - sx2, sy2 - sy1, dx2, dy1, dx3 - dx2, dy2 - dy1, colorFilter)
    drawPatchCell(img, sx0, sy2, sx1 - sx0, sy3 - sy2, dx0, dy2, dx1 - dx0, dy3 - dy2, colorFilter)
    drawPatchCell(img, sx1, sy2, sx2 - sx1, sy3 - sy2, dx1, dy2, dx2 - dx1, dy3 - dy2, colorFilter)
    drawPatchCell(img, sx2, sy2, sx3 - sx2, sy3 - sy2, dx2, dy2, dx3 - dx2, dy3 - dy2, colorFilter)
}

private fun DrawScope.drawPatchCell(
    image: ImageBitmap,
    sx: Int,
    sy: Int,
    sw: Int,
    sh: Int,
    dx: Int,
    dy: Int,
    dw: Int,
    dh: Int,
    colorFilter: ColorFilter,
) {
    if (sw <= 0 || sh <= 0 || dw <= 0 || dh <= 0) return
    drawImage(
        image = image,
        srcOffset = IntOffset(sx, sy),
        srcSize = IntSize(sw, sh),
        dstOffset = IntOffset(dx, dy),
        dstSize = IntSize(dw, dh),
        colorFilter = colorFilter,
        filterQuality = FilterQuality.Low,
    )
}
