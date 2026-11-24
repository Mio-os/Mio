package com.mine.mio.core.browser

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.webkit.WebView
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.put

// 解析 browser-use.js 返回的 native_tap_ready 命中点并派发原生触控；视图尚未量好时回退 JS 点击。
internal suspend fun completeNativeTapOrFallback(
    view: WebView?,
    bridge: BrowserBridge?,
    receipt: JsonObject?,
    command: JsonObject,
    waitText: String,
): String? {
    val pt = receipt?.get("point") as? JsonArray
    val u = (pt?.getOrNull(0) as? JsonPrimitive)?.floatOrNull
    val v = (pt?.getOrNull(1) as? JsonPrimitive)?.floatOrNull
    val tapped = if (u != null && v != null && view != null) dispatchNativeTap(view, u, v) else false
    if (tapped) return "dispatched"
    val fallback = if (waitText.isEmpty()) command else buildJsonObject {
        command.forEach { (k, vl) -> put(k, vl) }
        put("waitText", waitText)
    }
    return bridge?.request(fallback)?.string("status")
}

// 向 WebView 派发原生 Android 触控点击（MotionEvent DOWN→UP，SOURCE_TOUCHSCREEN）：
// 网页侧获得真实 isTrusted=true 与 Chromium User Activation，避免纯 JS click 触发历史篡改跳过（back 报 no_history）。
internal suspend fun dispatchNativeTap(view: WebView, normX: Float, normY: Float): Boolean {
    val w = view.width
    val h = view.height
    if (w <= 0 || h <= 0) return false
    if (!normX.isFinite() || !normY.isFinite()) return false
    val px = (normX.coerceIn(0f, 1f) * w).coerceIn(1f, (w - 1).coerceAtLeast(1).toFloat())
    val py = (normY.coerceIn(0f, 1f) * h).coerceIn(1f, (h - 1).coerceAtLeast(1).toFloat())
    val downTime = SystemClock.uptimeMillis()
    val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, px, py, 0).apply {
        source = InputDevice.SOURCE_TOUCHSCREEN
    }
    val downHandled = try {
        view.dispatchTouchEvent(down)
    } finally {
        down.recycle()
    }
    delay(28)
    val upTime = SystemClock.uptimeMillis()
    val up = MotionEvent.obtain(downTime, upTime, MotionEvent.ACTION_UP, px, py, 0).apply {
        source = InputDevice.SOURCE_TOUCHSCREEN
    }
    val upHandled = try {
        view.dispatchTouchEvent(up)
    } finally {
        up.recycle()
    }
    return downHandled || upHandled
}
