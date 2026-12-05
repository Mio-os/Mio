package com.mine.mio.core.designsystem.theme.style

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.mine.mio.core.designsystem.theme.GlassTintAlpha
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 静态背景一次性预模糊状态（供聊天列表内毛玻璃气泡消费）：
 * - 纯色底 / 平滑径向 Mesh 渐变：[StaticBackdropMode.PassthroughTint]，气泡只叠主题色 tint（0.01ms GPU，数学/视觉等效）。
 * - 静态壁纸图：[StaticBackdropMode.PreBlurredImage]，壁纸加载或尺寸/主题变化时在后台按 1/4 分辨率一次性烘焙高斯模糊纹理，
 *   滚屏时气泡只在 draw 阶段按窗口坐标单次 blit 对应切片 + tint（~0.05ms GPU，零每帧模糊着色器、零布局重测）。
 * - 实时视频动图（MotionPhoto 正在播放）：[StaticBackdropMode.Dynamic]，自动回退动态 Haze 实时模糊。
 */
enum class StaticBackdropMode {
    PassthroughTint,
    PreBlurredImage,
    Dynamic,
}

@Stable
class StaticBlurredBackdropState {
    var mode: StaticBackdropMode by mutableStateOf(StaticBackdropMode.PassthroughTint)
        internal set

    var blurredBitmap: ImageBitmap? by mutableStateOf(null)
        internal set

    var originInWindow: Offset = Offset.Zero
        internal set

    var sizePx: IntSize = IntSize.Zero
        internal set

    fun updateBounds(origin: Offset, size: IntSize) {
        originInWindow = origin
        sizePx = size
    }

    fun setPassthroughTint() {
        mode = StaticBackdropMode.PassthroughTint
        if (blurredBitmap != null) blurredBitmap = null
    }

    fun setDynamic() {
        mode = StaticBackdropMode.Dynamic
        if (blurredBitmap != null) blurredBitmap = null
    }

    fun setPreBlurredImage(bitmap: ImageBitmap?) {
        mode = StaticBackdropMode.PreBlurredImage
        blurredBitmap = bitmap
    }
}

@Composable
fun rememberStaticBlurredBackdropState(): StaticBlurredBackdropState =
    remember { StaticBlurredBackdropState() }

val LocalStaticBlurredBackdrop = staticCompositionLocalOf<StaticBlurredBackdropState?> { null }

internal const val StaticBlurDownscale = 4
private const val MinBakedDimensionPx = 16
private const val MaxBakedDimensionPx = 1024

/**
 * 在后台线程一次性合成「底色 + 等比裁剪壁纸 + 渐变压暗遮罩」并做 3 遍可分离盒式模糊（≈ 高斯模糊），
 * 产出 1/4 屏分辨率的 [ImageBitmap] 供 GPU 常驻缓存。
 */
fun bakeStaticBlurredWallpaper(
    sourceBitmap: Bitmap,
    viewportWidthPx: Int,
    viewportHeightPx: Int,
    baseColor: Color,
    imageOpacity: Float,
    blurRadiusPx: Float,
): ImageBitmap? {
    if (viewportWidthPx <= 0 || viewportHeightPx <= 0 || sourceBitmap.width <= 0 || sourceBitmap.height <= 0) {
        return null
    }
    val outW = (viewportWidthPx / StaticBlurDownscale).coerceIn(MinBakedDimensionPx, MaxBakedDimensionPx)
    val outH = (viewportHeightPx / StaticBlurDownscale).coerceIn(MinBakedDimensionPx, MaxBakedDimensionPx)
    val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val baseArgb = baseColor.toArgb()
    canvas.drawColor(baseArgb)

    // 与 PageBackdrop 的 ContentScale.Crop 严格对齐：等比放大铺满居中裁切。
    val scale = max(outW.toFloat() / sourceBitmap.width, outH.toFloat() / sourceBitmap.height)
    val dstW = sourceBitmap.width * scale
    val dstH = sourceBitmap.height * scale
    val left = (outW - dstW) / 2f
    val top = (outH - dstH) / 2f
    val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        alpha = (imageOpacity.coerceIn(0f, 1f) * 255f).roundToInt()
    }
    val safeSource = if (sourceBitmap.config == Bitmap.Config.HARDWARE) {
        sourceBitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return null
    } else {
        sourceBitmap
    }
    try {
        canvas.drawBitmap(safeSource, null, RectF(left, top, left + dstW, top + dstH), imgPaint)
    } finally {
        if (safeSource !== sourceBitmap) safeSource.recycle()
    }

    // 与 PageBackdrop 全屏渐变遮罩完全一致（背景色 0.2 → 0.5）。
    val scrimPaint = Paint().apply {
        shader = LinearGradient(
            0f, 0f, 0f, outH.toFloat(),
            baseColor.copy(alpha = 0.2f).toArgb(),
            baseColor.copy(alpha = 0.5f).toArgb(),
            Shader.TileMode.CLAMP,
        )
    }
    canvas.drawRect(0f, 0f, outW.toFloat(), outH.toFloat(), scrimPaint)

    val scaledRadius = (blurRadiusPx / StaticBlurDownscale).roundToInt().coerceIn(1, 48)
    boxBlurInPlace(out, scaledRadius, passes = 3)
    return out.asImageBitmap()
}

// O(1)/像素可分离滑窗盒式模糊：3 遍等效高斯模糊；270x600 图在 ARM64 耗时约 1.5ms，全 API 通用无硬件依赖。
internal fun boxBlurInPlace(bitmap: Bitmap, radius: Int, passes: Int = 3) {
    val w = bitmap.width
    val h = bitmap.height
    if (w <= 1 || h <= 1 || radius <= 0) return
    val r = radius.coerceAtMost(min(w, h) - 1)
    val pixels = IntArray(w * h)
    val temp = IntArray(w * h)
    bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
    val div = r * 2 + 1
    repeat(passes) {
        blurHorizontal(pixels, temp, w, h, r, div)
        blurVertical(temp, pixels, w, h, r, div)
    }
    bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
}

private fun blurHorizontal(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, div: Int) {
    for (y in 0 until h) {
        val row = y * w
        var sr = 0
        var sg = 0
        var sb = 0
        for (i in -r..r) {
            val c = src[row + i.coerceIn(0, w - 1)]
            sr += (c ushr 16) and 0xFF
            sg += (c ushr 8) and 0xFF
            sb += c and 0xFF
        }
        for (x in 0 until w) {
            dst[row + x] = (0xFF shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
            val addX = (x + r + 1).coerceAtMost(w - 1)
            val subX = (x - r).coerceAtLeast(0)
            val cAdd = src[row + addX]
            val cSub = src[row + subX]
            sr += ((cAdd ushr 16) and 0xFF) - ((cSub ushr 16) and 0xFF)
            sg += ((cAdd ushr 8) and 0xFF) - ((cSub ushr 8) and 0xFF)
            sb += (cAdd and 0xFF) - (cSub and 0xFF)
        }
    }
}

private fun blurVertical(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, div: Int) {
    for (x in 0 until w) {
        var sr = 0
        var sg = 0
        var sb = 0
        for (i in -r..r) {
            val c = src[i.coerceIn(0, h - 1) * w + x]
            sr += (c ushr 16) and 0xFF
            sg += (c ushr 8) and 0xFF
            sb += c and 0xFF
        }
        for (y in 0 until h) {
            dst[y * w + x] = (0xFF shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
            val addY = (y + r + 1).coerceAtMost(h - 1)
            val subY = (y - r).coerceAtLeast(0)
            val cAdd = src[addY * w + x]
            val cSub = src[subY * w + x]
            sr += ((cAdd ushr 16) and 0xFF) - ((cSub ushr 16) and 0xFF)
            sg += ((cAdd ushr 8) and 0xFF) - ((cSub ushr 8) and 0xFF)
            sb += (cAdd and 0xFF) - (cSub and 0xFF)
        }
    }
}

/**
 * 在气泡 draw 阶段绘制静态预模糊玻璃底：
 * - 仅绘制与视口相交的可见片段（巨型万像素气泡零全高采样、零 Constraints 上限问题）；
 * - PassthroughTint 模式不读窗口坐标，滚动期间零重绘失效。
 */
internal fun DrawScope.drawStaticGlassBackdrop(
    backdrop: StaticBlurredBackdropState,
    tint: Color,
    bubbleOriginX: Float,
    bubbleOriginY: Float,
    viewportBounds: Rect? = null,
) {
    val tintColor = tint.copy(alpha = GlassTintAlpha)
    if (backdrop.mode == StaticBackdropMode.PassthroughTint) {
        drawRect(tintColor)
        return
    }
    val bmp = backdrop.blurredBitmap
    val bgSize = backdrop.sizePx
    if (bmp == null || bgSize.width <= 0 || bgSize.height <= 0 || size.width <= 0f || size.height <= 0f) {
        drawRect(tintColor)
        return
    }
    val bgOrigin = backdrop.originInWindow
    val visTopLocal = if (viewportBounds != null) {
        max(0f, viewportBounds.top - bubbleOriginY)
    } else {
        max(0f, bgOrigin.y - bubbleOriginY)
    }
    val visBottomLocal = if (viewportBounds != null) {
        min(size.height, viewportBounds.bottom - bubbleOriginY)
    } else {
        min(size.height, bgOrigin.y + bgSize.height - bubbleOriginY)
    }
    if (visBottomLocal <= visTopLocal) {
        drawRect(tintColor)
        return
    }

    val dstTop = floor(visTopLocal).toInt().coerceIn(0, size.height.roundToInt())
    val dstBottom = ceil(visBottomLocal).toInt().coerceIn(dstTop, size.height.roundToInt())
    val dstW = size.width.roundToInt()
    val dstH = dstBottom - dstTop
    if (dstW <= 0 || dstH <= 0) {
        drawRect(tintColor)
        return
    }

    val scaleX = bmp.width.toFloat() / bgSize.width.toFloat()
    val scaleY = bmp.height.toFloat() / bgSize.height.toFloat()
    val relLeft = (bubbleOriginX - bgOrigin.x).coerceIn(0f, bgSize.width.toFloat())
    val relRight = (bubbleOriginX + size.width - bgOrigin.x).coerceIn(relLeft, bgSize.width.toFloat())
    val relTop = (bubbleOriginY + dstTop - bgOrigin.y).coerceIn(0f, bgSize.height.toFloat())
    val relBottom = (bubbleOriginY + dstBottom - bgOrigin.y).coerceIn(relTop, bgSize.height.toFloat())

    val srcL = floor(relLeft * scaleX).toInt().coerceIn(0, bmp.width - 1)
    val srcT = floor(relTop * scaleY).toInt().coerceIn(0, bmp.height - 1)
    val srcR = ceil(relRight * scaleX).toInt().coerceIn(srcL + 1, bmp.width)
    val srcB = ceil(relBottom * scaleY).toInt().coerceIn(srcT + 1, bmp.height)

    drawImage(
        image = bmp,
        srcOffset = IntOffset(srcL, srcT),
        srcSize = IntSize(srcR - srcL, srcB - srcT),
        dstOffset = IntOffset(0, dstTop),
        dstSize = IntSize(dstW, dstH),
        filterQuality = FilterQuality.Low,
    )
    drawRect(
        color = tintColor,
        topLeft = Offset(0f, dstTop.toFloat()),
        size = androidx.compose.ui.geometry.Size(size.width, dstH.toFloat()),
    )
}

/** 轻量静态玻璃绘制修饰符（供短气泡如 UserBodyBubble / Thinking / Summary 复用，零 Layout 重测）。 */
internal fun Modifier.staticGlassFill(
    backdrop: StaticBlurredBackdropState,
    tint: Color,
    originX: () -> Float,
    originY: () -> Float,
    onPositioned: (Float, Float) -> Unit,
): Modifier = if (backdrop.mode == StaticBackdropMode.PassthroughTint) {
    this.drawBehind { drawRect(tint.copy(alpha = GlassTintAlpha)) }
} else {
    this
        .onGloballyPositioned { coords ->
            val p = coords.positionInWindow()
            onPositioned(p.x, p.y)
        }
        .drawBehind {
            drawStaticGlassBackdrop(
                backdrop = backdrop,
                tint = tint,
                bubbleOriginX = originX(),
                bubbleOriginY = originY(),
            )
        }
}
