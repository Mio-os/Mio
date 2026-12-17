package com.mine.mio.core.browser

import android.content.Context
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.URI

// 等待、活页深读、截屏、原生按键/触控、主世界 JS 求值与单站 Cookie 操作（自 BrowserSession 拆出）。
internal suspend fun BrowserSession.waitFor(
    sessionId: String,
    condition: String,
    value: String,
    timeoutMs: Long,
): JsonObject = runSerialized {
    core.ownerSessionId = sessionId
    val start = System.currentTimeMillis()
    if (condition == "ms") {
        delay(timeoutMs.coerceIn(BROWSER_WAIT_MIN_MS, BROWSER_WAIT_MAX_MS))
        return@runSerialized buildJsonObject {
            put("status", "condition_met")
            put("elapsed_ms", System.currentTimeMillis() - start)
            core.activeTab()?.let { put("url", it.url); put("title", it.title) }
        }
    }
    val reason = unavailable(action = false, needsSnapshot = false, needsBridge = condition != "url_contains")
    if (reason != null) return@runSerialized browserErrorPayload(reason.status)
    val tab = checkNotNull(core.activeTab())
    val deadline = start + timeoutMs.coerceIn(BROWSER_WAIT_MIN_MS, BROWSER_WAIT_MAX_MS)
    while (System.currentTimeMillis() <= deadline) {
        if (!core.foreground) return@runSerialized browserErrorPayload("needs_foreground")
        if (core.manual) return@runSerialized browserErrorPayload("manual_control")
        val matched = if (condition == "url_contains") {
            tab.url.contains(value, ignoreCase = true)
        } else {
            val reply = tab.bridge?.request(buildJsonObject {
                put("op", "wait_check")
                put("condition", condition)
                put("value", value)
            })
            reply?.boolean("matched") == true
        }
        if (matched) {
            return@runSerialized buildJsonObject {
                put("status", "condition_met")
                put("elapsed_ms", System.currentTimeMillis() - start)
                put("url", tab.url)
                put("title", tab.title)
            }
        }
        delay(150L)
    }
    buildJsonObject {
        put("status", "timeout")
        put("elapsed_ms", System.currentTimeMillis() - start)
        put("url", tab.url)
        put("title", tab.title)
    }
}

internal suspend fun BrowserSession.readPageContent(
    context: Context,
    sessionId: String,
    request: BrowserReadRequest,
): Pair<String, BrowserReadOutcome> = runSerialized {
    val reason = unavailable(action = false, needsSnapshot = false, needsBridge = false)
    if (reason != null) return@runSerialized "" to BrowserReadOutcome.Fail(reason.status, reason.status)
    core.ownerSessionId = sessionId
    val tab = checkNotNull(core.activeTab())
    val view = tab.view ?: return@runSerialized "" to BrowserReadOutcome.Fail("renderer_gone", "renderer_gone")
    val outcome = BrowserReadEngine.read(context, view, request)
    tab.url to outcome
}

internal suspend fun BrowserSession.captureScreenshot(
    context: Context,
    sessionId: String,
    grid: Boolean,
    numbers: Boolean,
    quality: Int,
): Pair<JsonObject, String?> = runSerialized {
    val reason = unavailable(action = false, needsSnapshot = false, needsBridge = false)
    if (reason != null) return@runSerialized browserErrorPayload(reason.status) to null
    core.ownerSessionId = sessionId
    val tab = checkNotNull(core.activeTab())
    val view = tab.view ?: return@runSerialized browserErrorPayload("renderer_gone") to null
    val prevNumbers = core.numbers
    if (numbers && !prevNumbers) {
        core.numbers = true
        core.publishState(pushDisplay = true)
        delay(80L)
    }
    val shot = try {
        BrowserScreenshot.capture(context, view, grid, quality)
    } finally {
        if (numbers && !prevNumbers) {
            core.numbers = false
            core.publishState(pushDisplay = true)
        }
    }
    if (shot == null) return@runSerialized browserErrorPayload("needs_visible_page") to null
    val payload = buildJsonObject {
        put("status", "ready")
        put("browser_id", DEFAULT_BROWSER_ID)
        put("url", tab.url)
        put("title", tab.title)
        put("coordinate_space", "0..1000")
        put("grid", grid)
        put("viewport_width", shot.viewportWidth)
        put("viewport_height", shot.viewportHeight)
    }
    payload to "file://${shot.file.absolutePath}"
}

internal suspend fun BrowserSession.pressKey(sessionId: String, keyName: String): JsonObject = runSerialized {
    val reason = unavailable(action = true, needsSnapshot = false, needsBridge = false)
    if (reason != null) return@runSerialized browserErrorPayload(reason.status)
    core.ownerSessionId = sessionId
    val tab = checkNotNull(core.activeTab())
    val view = tab.view ?: return@runSerialized browserErrorPayload("renderer_gone")
    val beforeUrl = tab.url
    if (!dispatchNativeKey(view, keyName)) return@runSerialized browserErrorPayload("unsupported_key")
    delay(250L)
    buildJsonObject {
        put("status", "dispatched")
        put("key", keyName)
        put("url", tab.url)
        put("title", tab.title)
        put("navigated", !samePageUrl(beforeUrl, tab.url))
    }
}

internal suspend fun BrowserSession.touch(
    sessionId: String,
    action: String,
    x: Int?,
    y: Int?,
    fromX: Int?,
    fromY: Int?,
    toX: Int?,
    toY: Int?,
    durationMs: Long?,
): JsonObject = runSerialized {
    val reason = unavailable(action = true, needsSnapshot = false, needsBridge = false)
    if (reason != null) return@runSerialized browserErrorPayload(reason.status)
    core.ownerSessionId = sessionId
    val tab = checkNotNull(core.activeTab())
    val view = tab.view ?: return@runSerialized browserErrorPayload("renderer_gone")
    if (view.width <= 0 || view.height <= 0) return@runSerialized browserErrorPayload("needs_visible_page")
    val beforeUrl = tab.url
    val dispatched = when (action) {
        "tap" -> x != null && y != null && dispatchNativeTap(view, normalizeThousandCoord(x), normalizeThousandCoord(y))
        "double_tap" -> x != null && y != null && dispatchNativeDoubleTap(view, normalizeThousandCoord(x), normalizeThousandCoord(y))
        "long_press" -> x != null && y != null && dispatchNativeLongPress(
            view, normalizeThousandCoord(x), normalizeThousandCoord(y), durationMs ?: 600L,
        )
        "swipe" -> fromX != null && fromY != null && toX != null && toY != null && dispatchNativeSwipe(
            view,
            normalizeThousandCoord(fromX), normalizeThousandCoord(fromY),
            normalizeThousandCoord(toX), normalizeThousandCoord(toY),
            durationMs ?: 320L,
        )
        else -> return@runSerialized browserErrorPayload("invalid_action")
    }
    if (!dispatched) return@runSerialized browserErrorPayload("invalid_coordinates")
    delay(320L)
    buildJsonObject {
        put("status", "dispatched")
        put("action", action)
        put("url", tab.url)
        put("title", tab.title)
        put("navigated", !samePageUrl(beforeUrl, tab.url))
    }
}

internal suspend fun BrowserSession.evalJs(sessionId: String, expression: String, timeoutMs: Long): JsonObject = runSerialized {
    val reason = unavailable(action = true, needsSnapshot = false, needsBridge = false)
    if (reason != null) return@runSerialized browserErrorPayload(reason.status)
    core.ownerSessionId = sessionId
    val tab = checkNotNull(core.activeTab())
    val view = tab.view ?: return@runSerialized browserErrorPayload("renderer_gone")
    val res = BrowserEvalAndCookies.evaluate(view, expression, timeoutMs)
    buildJsonObject {
        put("status", res.status)
        put("url", tab.url)
        res.resultJson?.let { put("result", it) }
        if (res.truncated) put("truncated", true)
        res.error?.let { put("error", it) }
    }
}

internal suspend fun BrowserSession.cookies(sessionId: String, action: String, domain: String?): JsonObject = runSerialized {
    core.ownerSessionId = sessionId
    val tab = core.activeTab()
    val resolvedDomain = domain?.let(BrowserEvalAndCookies::normalizeCookieDomain)
        ?: tab?.url?.let { runCatching { URI(it).host }.getOrNull() }?.let(BrowserEvalAndCookies::normalizeCookieDomain)
        ?: tab?.snapshot?.url?.let { runCatching { URI(it).host }.getOrNull() }?.let(BrowserEvalAndCookies::normalizeCookieDomain)
        ?: return@runSerialized buildJsonObject {
            put("status", "domain_required")
            put("browser_id", DEFAULT_BROWSER_ID)
            put("error", "当前无可用活跃页域名，请显式传入 domain（如 github.com）或先打开目标网页。")
        }
    when (action) {
        "list" -> BrowserEvalAndCookies.listCookies(resolvedDomain)
        "clear_domain" -> BrowserEvalAndCookies.clearDomainCookies(resolvedDomain)
        else -> browserErrorPayload("invalid_action")
    }
}
