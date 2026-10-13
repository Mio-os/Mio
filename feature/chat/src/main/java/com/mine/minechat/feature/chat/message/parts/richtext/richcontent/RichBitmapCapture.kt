package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.graphics.Bitmap
import android.graphics.Canvas
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * 共享 WebView 的**位图摄取与编码**（2026-10-12 P0 自 [RichHtmlDirectEngine] 拆出守 300 硬门；
 * 行为零变）：探针缩采样、正式截帧、PNG 后台编码。
 *
 * 拆出理由 =「同变更原因」聚集：三函数同为**像素摄取**这一件事（设备像素采样 → 字节），
 * 与引擎的装载/排版/稳定门语义无关；P0 后引擎超硬门，此处最自然。
 *
 * 线程契约（D11 原样保留）：[captureProbe]/[capture] 必须**主线程**（`webView.draw` = JNI 派发，
 * 且 draw 与 measure/layout 同线程才有一致状态）；[encodePng] 走 IO 派发（主线程只留 JNI）。
 */

/** 探针截帧（主线程）：缩采样画到小位图取像素——一致性比对用，成本 ≪ 正式截帧。 */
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

/** 截帧（主线程 = JNI 派发；CSS 像素 ×density = 设备像素采样）。前置：排版 + 再光栅等待。 */
internal fun capture(webView: WebView, widthPx: Int, heightPx: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
    webView.draw(Canvas(bitmap))
    return bitmap
}

/** PNG 编码后台线程（D11：主线程只留 JNI 派发；编码 IO 派离）。返回字节 + 宽高比。 */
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