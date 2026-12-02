package com.mine.mio.feature.pets.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import com.mine.mio.core.pets.engine.PetSpriteFrameState
import kotlin.math.roundToInt

/**
 * 轻量纯 2D 精灵绘制视图（用于后台系统悬浮窗）。
 */
internal class PetSpriteView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val src = Rect()
    private val dest = RectF()
    private var current: PetSpriteFrameState<Bitmap> = PetSpriteFrameState()

    fun updateFrame(state: PetSpriteFrameState<Bitmap>) {
        if (current.revision == state.revision && current.frame === state.frame) return
        current = state
        invalidate()
    }

    fun isPointOnSprite(x: Float, y: Float): Boolean =
        hitTestSpriteFrame(current, x, y, width, height)

    override fun onDraw(canvas: Canvas) {
        drawSpriteFrame(canvas, current, width.toFloat(), height.toFloat(), src, dest, paint)
    }
}

@Composable
internal fun PetSpriteCanvas(
    state: PetSpriteFrameState<Bitmap>,
    modifier: Modifier = Modifier,
) {
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG) }
    val src = remember { Rect() }
    val dest = remember { RectF() }
    Canvas(modifier = modifier) {
        @Suppress("UNUSED_VARIABLE")
        val tick = state.revision
        drawIntoCanvas { canvas ->
            drawSpriteFrame(canvas.nativeCanvas, state, size.width, size.height, src, dest, paint)
        }
    }
}

internal fun drawSpriteFrame(
    canvas: Canvas,
    state: PetSpriteFrameState<Bitmap>,
    viewW: Float,
    viewH: Float,
    src: Rect,
    dest: RectF,
    paint: Paint,
) {
    val frame = state.frame ?: return
    val bmp = frame.image
    if (bmp.isRecycled || viewW <= 0f || viewH <= 0f) return
    val cx = viewW * 0.5f
    val cy = viewH * 0.5f
    src.set(frame.srcRect.left, frame.srcRect.top, frame.srcRect.right, frame.srcRect.bottom)
    dest.set(0f, 0f, viewW, viewH)
    canvas.save()
    canvas.translate(cx, cy)
    if (state.tiltDeg != 0f) canvas.rotate(state.tiltDeg)
    val sx = (if (state.flipX) -1f else 1f) * state.scaleX
    canvas.scale(sx, state.scaleY)
    canvas.translate(-cx, -cy)
    canvas.drawBitmap(bmp, src, dest, paint)
    canvas.restore()
}

internal fun hitTestSpriteFrame(
    state: PetSpriteFrameState<Bitmap>,
    x: Float,
    y: Float,
    viewW: Int,
    viewH: Int,
): Boolean {
    if (viewW <= 0 || viewH <= 0 || x < 0f || y < 0f || x > viewW || y > viewH) return false
    val frame = state.frame ?: return true
    val bmp = frame.image
    if (bmp.isRecycled) return false
    val normX = (x / viewW).coerceIn(0f, 1f).let { if (state.flipX) 1f - it else it }
    val normY = (y / viewH).coerceIn(0f, 1f)
    val rect = frame.srcRect
    val px = (rect.left + normX * (rect.width - 1)).roundToInt().coerceIn(rect.left, rect.right - 1)
    val py = (rect.top + normY * (rect.height - 1)).roundToInt().coerceIn(rect.top, rect.bottom - 1)
    val radius = (rect.width * 0.06f).roundToInt().coerceAtLeast(3)
    val step = (radius / 2).coerceAtLeast(1)
    var dy = -radius
    while (dy <= radius) {
        var dx = -radius
        while (dx <= radius) {
            val sx = (px + dx).coerceIn(rect.left, rect.right - 1)
            val sy = (py + dy).coerceIn(rect.top, rect.bottom - 1)
            val alpha = (bmp.getPixel(sx, sy) ushr 24) and 0xFF
            if (alpha >= HitAlphaThreshold) return true
            dx += step
        }
        dy += step
    }
    return false
}

private const val HitAlphaThreshold = 28
