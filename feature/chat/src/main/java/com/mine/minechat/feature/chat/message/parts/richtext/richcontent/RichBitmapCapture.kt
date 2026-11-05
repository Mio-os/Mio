package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.graphics.Bitmap
import android.graphics.Canvas
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

// 共享 WebView 的位图摄取与编码：探针缩采样、正式截帧、PNG 后台编码。
// 线程契约：captureProbe/capture 必须主线程；encodePng 走 IO 派发。

// 探针截帧（主线程）：缩采样画到小位图取像素——一致性比对用，成本远小于正式截帧。
internal fun captureProbe(webView: WebView, widthPx: Int, heightPx: Int, probeW: Int, probeH: Int): IntArray {
    val bitmap = Bitmap.createBitmap(probeW, probeH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.scale(probeW.toFloat() / widthPx, probeH.toFloat() / heightPx)
    webView.draw(canvas)
    val pixels = IntArray(probeW * probeH)
    bitmap.getPixels(pixels, 0, probeW, 0, 0, probeW, probeH)
    bitmap.recycle()
    return pixels
}

// 截帧（主线程）：CSS 像素 ×density = 设备像素采样；前置排版 + 再光栅等待。
internal fun capture(webView: WebView, widthPx: Int, heightPx: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
    webView.draw(Canvas(bitmap))
    return bitmap
}

// PNG 编码（后台 IO 线程）：返回字节 + 宽高比。
internal suspend fun encodePng(bitmap: Bitmap, widthPx: Int): Pair<ByteArray, Float> =
    withContext(Dispatchers.IO) {
        val aspect = widthPx.toFloat() / bitmap.height
        val bytes = ByteArrayOutputStream().use { stream ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            stream.toByteArray()
        }
        bitmap.recycle()
        bytes to aspect
    }