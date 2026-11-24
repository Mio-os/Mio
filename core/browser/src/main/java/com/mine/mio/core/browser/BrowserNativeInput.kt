package com.mine.mio.core.browser

import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.webkit.WebView
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.put
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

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
// 网页侧获得真实 isTrusted=true 与 Chromium User Activation，避免纯 JS click 触发历史篡改跳过。
internal suspend fun dispatchNativeTap(view: WebView, normX: Float, normY: Float, holdMs: Long = 28L): Boolean {
    val (px, py) = toViewPixels(view, normX, normY) ?: return false
    val downTime = SystemClock.uptimeMillis()
    val downHandled = emitMotion(view, downTime, downTime, MotionEvent.ACTION_DOWN, px, py)
    delay(holdMs.coerceIn(16L, 2500L))
    val upHandled = emitMotion(view, downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, px, py)
    return downHandled || upHandled
}

internal suspend fun dispatchNativeDoubleTap(view: WebView, normX: Float, normY: Float): Boolean {
    val first = dispatchNativeTap(view, normX, normY, holdMs = 24L)
    delay(90L)
    val second = dispatchNativeTap(view, normX, normY, holdMs = 24L)
    return first || second
}

internal suspend fun dispatchNativeLongPress(view: WebView, normX: Float, normY: Float, durationMs: Long): Boolean =
    dispatchNativeTap(view, normX, normY, holdMs = durationMs.coerceIn(300L, 2500L))

// 平滑原生滑动：按 16ms 帧步进 + ease-in-out 插值派发多帧 ACTION_MOVE。
internal suspend fun dispatchNativeSwipe(
    view: WebView,
    fromX: Float,
    fromY: Float,
    toX: Float,
    toY: Float,
    durationMs: Long,
): Boolean {
    val start = toViewPixels(view, fromX, fromY) ?: return false
    val end = toViewPixels(view, toX, toY) ?: return false
    val clampedDuration = durationMs.coerceIn(100L, 2000L)
    val steps = (clampedDuration / 16L).toInt().coerceIn(5, 90)
    val stepDelay = clampedDuration / steps
    val downTime = SystemClock.uptimeMillis()
    val handled = emitMotion(view, downTime, downTime, MotionEvent.ACTION_DOWN, start.first, start.second)
    val dx = end.first - start.first
    val dy = end.second - start.second
    // 轻微垂直法向偏移（最多 4px）使轨迹贴近真实手指，不破坏起终点精度。
    val perpScale = if (kotlin.math.hypot(dx.toDouble(), dy.toDouble()) > 40.0) 3.5f else 0f
    val len = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(1f)
    val nx = -dy / len
    val ny = dx / len
    for (i in 1..steps) {
        delay(stepDelay)
        val t = i.toFloat() / steps
        val eased = (0.5 - 0.5 * cos(PI * t)).toFloat()
        val arc = sin(PI * t).toFloat() * perpScale
        val cx = (start.first + dx * eased + nx * arc).coerceIn(1f, (view.width - 1).coerceAtLeast(1).toFloat())
        val cy = (start.second + dy * eased + ny * arc).coerceIn(1f, (view.height - 1).coerceAtLeast(1).toFloat())
        emitMotion(view, downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, cx, cy)
    }
    val upHandled = emitMotion(view, downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, end.first, end.second)
    return handled || upHandled
}

internal fun resolveAndroidKeyCode(rawKey: String): Int? = when (rawKey.trim().lowercase()) {
    "enter", "return" -> KeyEvent.KEYCODE_ENTER
    "tab" -> KeyEvent.KEYCODE_TAB
    "escape", "esc" -> KeyEvent.KEYCODE_ESCAPE
    "backspace" -> KeyEvent.KEYCODE_DEL
    "delete", "del" -> KeyEvent.KEYCODE_FORWARD_DEL
    "space", " " -> KeyEvent.KEYCODE_SPACE
    "arrowup", "up" -> KeyEvent.KEYCODE_DPAD_UP
    "arrowdown", "down" -> KeyEvent.KEYCODE_DPAD_DOWN
    "arrowleft", "left" -> KeyEvent.KEYCODE_DPAD_LEFT
    "arrowright", "right" -> KeyEvent.KEYCODE_DPAD_RIGHT
    "home" -> KeyEvent.KEYCODE_MOVE_HOME
    "end" -> KeyEvent.KEYCODE_MOVE_END
    "pageup" -> KeyEvent.KEYCODE_PAGE_UP
    "pagedown" -> KeyEvent.KEYCODE_PAGE_DOWN
    else -> null
}

internal fun dispatchNativeKey(view: WebView, rawKey: String): Boolean {
    val code = resolveAndroidKeyCode(rawKey) ?: return false
    val down = KeyEvent(KeyEvent.ACTION_DOWN, code)
    val up = KeyEvent(KeyEvent.ACTION_UP, code)
    val d = view.dispatchKeyEvent(down)
    val u = view.dispatchKeyEvent(up)
    return d || u
}

internal fun normalizeThousandCoord(value: Int): Float = (value.coerceIn(0, 1000) / 1000f)

private fun toViewPixels(view: WebView, normX: Float, normY: Float): Pair<Float, Float>? {
    val w = view.width
    val h = view.height
    if (w <= 0 || h <= 0 || !normX.isFinite() || !normY.isFinite()) return null
    val px = (normX.coerceIn(0f, 1f) * w).roundToInt().toFloat().coerceIn(1f, (w - 1).coerceAtLeast(1).toFloat())
    val py = (normY.coerceIn(0f, 1f) * h).roundToInt().toFloat().coerceIn(1f, (h - 1).coerceAtLeast(1).toFloat())
    return px to py
}

private fun emitMotion(view: WebView, downTime: Long, eventTime: Long, action: Int, px: Float, py: Float): Boolean {
    val event = MotionEvent.obtain(downTime, eventTime, action, px, py, 0).apply {
        source = InputDevice.SOURCE_TOUCHSCREEN
    }
    return try {
        view.dispatchTouchEvent(event)
    } finally {
        event.recycle()
    }
}
