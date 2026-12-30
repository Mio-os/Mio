package com.mine.mio.core.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

internal data class BrowserShotResult(
    val file: File,
    val viewportWidth: Int,
    val viewportHeight: Int,
    val imageWidth: Int,
    val imageHeight: Int,
)

// WebView 可视区截屏（可选叠加 0..1000 归一化坐标网格）：供 browser_screenshot 经 modelImages 回填给视觉模型。
internal object BrowserScreenshot {
    private const val MAX_EDGE = 1280
    private const val MAX_KEEP = 20

    suspend fun capture(
        context: Context,
        view: WebView,
        grid: Boolean,
        quality: Int,
    ): BrowserShotResult? {
        val w = view.width
        val h = view.height
        if (w <= 0 || h <= 0) return null
        val scale = (MAX_EDGE.toFloat() / maxOf(w, h)).coerceAtMost(1f)
        val outW = (w * scale).toInt().coerceAtLeast(1)
        val outH = (h * scale).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val file = try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE) // optical-color: headless WebView JPEG screenshot opaque paper backdrop
            canvas.save()
            canvas.scale(scale, scale)
            // WebView.draw 需抵消内部滚动偏移，精准截取当前可视视口。
            canvas.translate(-view.scrollX.toFloat(), -view.scrollY.toFloat())
            view.draw(canvas)
            canvas.restore()
            if (grid) drawCoordinateGrid(canvas, outW, outH)

            val clampedQuality = quality.coerceIn(40, 95)
            withContext(Dispatchers.IO) {
                val dir = File(context.applicationContext.cacheDir, "browser-shots").apply { mkdirs() }
                pruneOldShots(dir)
                val target = File(dir, "shot_${System.currentTimeMillis()}.jpg")
                FileOutputStream(target).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, clampedQuality, out)
                }
                target
            }
        } finally {
            bitmap.recycle()
        }
        return BrowserShotResult(file, viewportWidth = w, viewportHeight = h, imageWidth = outW, imageHeight = outH)
    }

    private fun drawCoordinateGrid(canvas: Canvas, width: Int, height: Int) {
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(120, 220, 38, 38) // optical-color: AI vision coordinate grid crosshair overlay
            strokeWidth = 1.5f
            style = Paint.Style.STROKE
        }
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(175, 20, 20, 24) // optical-color: AI vision coordinate label high-contrast backing
            style = Paint.Style.FILL
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE // optical-color: AI vision coordinate label high-contrast text
            textSize = (minOf(width, height) * 0.024f).coerceIn(14f, 22f)
            isFakeBoldText = true
        }
        for (step in 1..9) {
            val coord = step * 100
            val x = width * (step / 10f)
            val y = height * (step / 10f)
            canvas.drawLine(x, 0f, x, height.toFloat(), linePaint)
            canvas.drawLine(0f, y, width.toFloat(), y, linePaint)
            drawLabel(canvas, "$coord", x + 3f, textPaint.textSize + 4f, bgPaint, textPaint)
            drawLabel(canvas, "$coord", 4f, y - 4f, bgPaint, textPaint)
        }
    }

    private fun drawLabel(canvas: Canvas, text: String, x: Float, y: Float, bg: Paint, fg: Paint) {
        val tw = fg.measureText(text)
        val th = fg.textSize
        canvas.drawRect(x - 2f, y - th, x + tw + 4f, y + 3f, bg)
        canvas.drawText(text, x + 1f, y, fg)
    }

    private fun pruneOldShots(dir: File) {
        val files = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        files.drop(MAX_KEEP).forEach { runCatching { it.delete() } }
    }
}
