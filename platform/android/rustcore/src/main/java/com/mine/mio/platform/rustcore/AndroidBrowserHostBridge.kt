package com.mine.mio.platform.rustcore

import com.mine.mio.core.browser.BrowserBackend
import com.mine.mio.core.browser.BrowserHistoryAction
import com.mine.mio.core.browser.BrowserReadOutcome
import com.mine.mio.core.browser.BrowserReadRequest
import com.mine.mio.core.browser.BrowserResult
import com.mine.mio.core.browser.sanitizeReadSelector
import com.mine.mio.core.browser.toToolResult
import com.mine.mio.core.tools.local.webgrab.WebGrabTextFormat
import java.io.File
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Android 多标签 WebView 浏览器宿主桥接（自 `AndroidRustHostBridge` 拆出）：
 * 将 Rust 12 件 `browser_*` 工具的语义操作、隔离世界观察/深读/等待、原生 `MotionEvent` 触控、
 * 原生按键与缓存直用截图完整直通 `BrowserBackend` / `BrowserSession`，彻底消除双世界割裂。
 */
internal object AndroidBrowserHostBridge {
    private const val BRIDGE_SESSION_ID = "rust-ffi"

    suspend fun handleBrowser(
        op: String,
        payload: JsonObject,
        browserProvider: () -> BrowserBackend?,
    ): JsonElement {
        val backend = browserProvider()
        if (op == "available") return JsonPrimitive(backend != null)
        if (backend == null) error("Android WebView 浏览器后端未注入")
        val sid = BRIDGE_SESSION_ID
        return when (op) {
            "status" -> {
                val raw = backend.sessionStatus()
                val tabs = normalizeTabsArray(raw["tabs"] as? JsonArray)
                buildJsonObject {
                    put("running", raw["running"]?.jsonPrimitive?.booleanOrNull ?: false)
                    put("visible", raw["visible"]?.jsonPrimitive?.booleanOrNull ?: false)
                    put("desktopMode", raw["desktop"]?.jsonPrimitive?.booleanOrNull ?: false)
                    put("backend", "android-webview")
                    put("available", true)
                    put("tabs", tabs)
                }
            }
            "start" -> {
                val res = backend.sessionStart(
                    sessionId = sid,
                    rawUrl = payload.optStr("url"),
                    desktop = payload.optBool("desktop"),
                    reveal = payload.optBool("reveal") ?: false,
                )
                ensureSessionCallOk("start", res)
                tabFromJson(res, payload.optStr("url").orEmpty())
            }
            "close_session" -> {
                backend.sessionClose()
                JsonPrimitive("已关闭 Android WebView 浏览器会话。")
            }
            "handoff" -> {
                val reason = payload.str("reason")
                val kind = payload.optStr("kind") ?: "other"
                val res = backend.handoff(sid, reason, kind)
                val status = res.optStr("status").orEmpty()
                if (status.isNotEmpty() && status !in setOf("handoff_requested", "ready", "ok")) {
                    val detail = res.optStr("error") ?: status
                    error("浏览器人工接管失败（$status）：$detail")
                }
                res
            }
            "open" -> {
                val url = payload.str("url")
                val res = backend.open(sid, url, newTab = true, desktop = payload.optBool("desktop"), trace = null)
                ensureOpenSucceeded(res, url)
                val activeId = resolveActiveTabId(backend)
                tabInfoJson(
                    id = activeId,
                    title = res.snapshot?.title.orEmpty(),
                    url = res.snapshot?.url ?: res.url ?: url,
                    active = true,
                )
            }
            "new_tab" -> {
                val rawUrl = payload.optStr("url")
                val res = backend.tabNew(sid, rawUrl, desktop = payload.optBool("desktop"))
                ensureOpenSucceeded(res, rawUrl.orEmpty())
                val tabId = res.content?.optStr("tab_id")
                    ?: res.content?.optStr("tabId")
                    ?: resolveActiveTabId(backend)
                val finalUrl = res.snapshot?.url
                    ?: res.url?.takeIf { it.isNotBlank() }
                    ?: rawUrl?.takeIf { !it.equals("about:blank", ignoreCase = true) }
                    ?: "about:blank"
                tabInfoJson(
                    id = tabId,
                    title = res.snapshot?.title.orEmpty(),
                    url = finalUrl,
                    active = true,
                )
            }
            "navigate" -> {
                val url = payload.str("url")
                maybeSwitchTab(backend, payload.optStr("tabId"))
                val res = backend.open(sid, url, newTab = false, desktop = payload.optBool("desktop"), trace = null)
                ensureOpenSucceeded(res, url)
                val activeId = payload.optStr("tabId")?.takeIf { it != "active" }
                    ?: resolveActiveTabId(backend)
                tabInfoJson(
                    id = activeId,
                    title = res.snapshot?.title.orEmpty(),
                    url = res.snapshot?.url ?: res.url ?: url,
                    active = true,
                )
            }
            "observe" -> {
                maybeSwitchTab(backend, payload.optStr("tabId"))
                val res = backend.observe(sid, payload, trace = null)
                if (res.status != "ready") {
                    val detail = res.loadFailure?.let { "${it.kind}/${it.code}: ${it.description}" } ?: res.status
                    error("页面观察失败（${res.status}）：$detail")
                }
                JsonPrimitive(res.toToolResult(payload).text)
            }
            "read" -> handleRead(backend, sid, payload)
            "snapshot" -> {
                maybeSwitchTab(backend, payload.optStr("tabId"))
                val (_, outcome) = backend.readPageContent(
                    sid,
                    BrowserReadRequest(
                        format = WebGrabTextFormat.MARKDOWN,
                        selector = null,
                        slice = null,
                        script = null,
                        maxChars = 16_000,
                    ),
                )
                when (outcome) {
                    is BrowserReadOutcome.Ok -> JsonPrimitive(outcome.text)
                    is BrowserReadOutcome.Fail -> error("读取页面内容失败（${outcome.status}）：${outcome.reason}")
                }
            }
            "wait" -> handleWait(backend, sid, payload)
            "act" -> handleAct(backend, sid, payload)
            "touch" -> handleTouch(backend, sid, payload)
            "click" -> handleLegacyDomAct(backend, sid, payload, action = "click")
            "type_text" -> handleLegacyDomAct(backend, sid, payload, action = "fill")
            "scroll" -> handleLegacyScroll(backend, sid, payload)
            "eval_js" -> {
                maybeSwitchTab(backend, payload.optStr("tabId"))
                val res = backend.evalJs(sid, payload.str("script"), timeoutMs = 15_000L)
                val status = res.optStr("status").orEmpty()
                if (status.isNotEmpty() && status != "ready" && status != "ok") {
                    val detail = res.optStr("error")?.takeIf { it.isNotBlank() } ?: status
                    error("页面脚本执行失败（$status）：$detail")
                }
                val raw = res["value"] ?: res["result"]
                JsonPrimitive(unwrapEvalJsResult(raw))
            }
            "screenshot" -> {
                maybeSwitchTab(backend, payload.optStr("tabId"))
                val grid = payload.optBool("grid") ?: false
                val numbers = payload.optBool("numbers") ?: false
                val quality = (payload.optInt("quality") ?: 80).coerceIn(10, 100)
                val (meta, rawPath) = backend.captureScreenshot(sid, grid = grid, numbers = numbers, quality = quality)
                val filePath = rawPath?.let(::stripFileScheme)
                val file = filePath?.let(::File)?.takeIf { it.isFile }
                    ?: run {
                        val status = meta.optStr("status")?.takeIf { it.isNotBlank() }
                        val hint = when (status) {
                            "needs_visible_page" -> "（needs_visible_page：请先调用 browser_session(action=\"start\", reveal=true) 展开可见页面后再截图）"
                            null -> ""
                            else -> "（status=$status）"
                        }
                        error("Android WebView 截图失败$hint")
                    }
                val bytes = file.readBytes()
                val ext = detectImageExt(file, bytes)
                buildJsonObject {
                    put("base64", java.util.Base64.getEncoder().encodeToString(bytes))
                    put("ext", ext)
                    put("path", file.absolutePath)
                }
            }
            "cookies" -> {
                maybeSwitchTab(backend, payload.optStr("tabId"))
                val action = payload.optStr("action") ?: "list"
                val domain = payload.optStr("domain")
                val res = backend.cookies(sid, action, domain)
                val status = res.optStr("status").orEmpty()
                if (status in setOf("domain_required", "invalid_action", "error", "invalid_domain", "unavailable")) {
                    error(res.optStr("error") ?: "Cookie 操作失败（$status）")
                }
                res
            }
            "activate_tab" -> {
                val tabId = payload.str("tabId")
                if (tabId.isBlank()) error("缺少 tabId")
                val res = backend.tabSwitch(tabId)
                ensureSessionCallOk("activate_tab", res)
                JsonPrimitive("已切换并激活标签页 $tabId。")
            }
            "list_tabs" -> {
                val raw = backend.tabsList()
                normalizeTabsArray(raw["tabs"] as? JsonArray)
            }
            "back" -> {
                maybeSwitchTab(backend, payload.optStr("tabId"))
                val beforeUrl = resolveActiveUrl(backend)
                val res = backend.navigate(sid, BrowserHistoryAction.Back, trace = null)
                val activeId = resolveActiveTabId(backend)
                JsonPrimitive(formatAndroidActResult("back", "history", res, activeId, beforeUrl))
            }
            "close" -> {
                val requestedId = payload.optStr("tabId").orEmpty()
                if (requestedId.isBlank()) {
                    backend.sessionClose()
                } else {
                    val realId = if (requestedId == "active") resolveActiveTabId(backend) else requestedId
                    val res = backend.tabClose(realId)
                    ensureSessionCallOk("close", res)
                }
                JsonPrimitive("已关闭标签页。")
            }
            else -> error("未知 browser 操作：$op")
        }
    }

    private suspend fun handleRead(backend: BrowserBackend, sid: String, payload: JsonObject): JsonElement {
        maybeSwitchTab(backend, payload.optStr("tabId"))
        val format = WebGrabTextFormat.parse(payload.optStr("format")) ?: WebGrabTextFormat.MARKDOWN
        val maxChars = (payload.optInt("max_chars")?.takeIf { it > 0 } ?: 24_000).coerceIn(500, 80_000)
        val req = BrowserReadRequest(
            format = format,
            selector = sanitizeReadSelector(payload.optStr("selector")),
            slice = payload.optStr("slice"),
            script = payload.optStr("script"),
            maxChars = maxChars,
        )
        val (url, outcome) = backend.readPageContent(sid, req)
        return when (outcome) {
            is BrowserReadOutcome.Ok -> {
                val body = buildJsonObject {
                    put("status", "ready")
                    put("url", url)
                    put("format", format.wire)
                    if (outcome.selectorFallback) {
                        put("selector_fallback", true)
                        put("note", "选择器 ${req.selector} 未命中，已自动回退读取整页。")
                    } else {
                        req.selector?.let { put("selector", it) }
                    }
                    put("total_chars", outcome.totalChars)
                    if (outcome.truncated) put("truncated", true)
                    put("content", outcome.text)
                }
                JsonPrimitive(body.toString())
            }
            is BrowserReadOutcome.Fail -> error("读取页面内容失败（${outcome.status}，url=$url）：${outcome.reason}")
        }
    }

    private suspend fun handleWait(backend: BrowserBackend, sid: String, payload: JsonObject): JsonElement {
        maybeSwitchTab(backend, payload.optStr("tabId"))
        val req = parseAndroidWaitRequest(payload)
        val res = backend.waitFor(sid, req.condition, req.value, req.timeoutMs)
        val status = res.optStr("status").orEmpty()
        if (status == "condition_met") return JsonPrimitive(res.toString())
        if (status == "timeout") {
            val url = res.optStr("url").orEmpty()
            error("等待超时（${req.timeoutMs}ms）：条件 ${req.condition} (${req.value}) 未满足，当前 URL=$url")
        }
        error("等待页面条件失败（$status）：${res.optStr("error") ?: status}")
    }

    private suspend fun handleAct(backend: BrowserBackend, sid: String, payload: JsonObject): JsonElement {
        maybeSwitchTab(backend, payload.optStr("tabId"))
        val action = payload.optStr("action").orEmpty().trim().lowercase()
        val beforeUrl = resolveActiveUrl(backend)
        if (action == "press_key") {
            val key = payload.optStr("value") ?: "Enter"
            val res = backend.pressKey(sid, key)
            val status = res.optStr("status").orEmpty()
            if (status != "dispatched") {
                error("按键 $key 失败（$status）：${res.optStr("error") ?: status}")
            }
            return JsonPrimitive(res.toString())
        }
        val history = BrowserHistoryAction.entries.firstOrNull { it.wireName == action }
        if (history != null) {
            val res = backend.navigate(sid, history, trace = null)
            val activeId = resolveActiveTabId(backend)
            return JsonPrimitive(formatAndroidActResult(action, action, res, activeId, beforeUrl))
        }
        val (cmd, targetLabel) = buildAndroidActCommand(payload)
        val waitText = payload.optStr("wait_text").orEmpty().trim().take(220)
        val res = backend.act(sid, cmd, waitText = waitText, trace = null)
        val activeId = resolveActiveTabId(backend)
        return JsonPrimitive(formatAndroidActResult(action, targetLabel, res, activeId, beforeUrl))
    }

    private suspend fun handleTouch(backend: BrowserBackend, sid: String, payload: JsonObject): JsonElement {
        maybeSwitchTab(backend, payload.optStr("tabId"))
        val action = payload.optStr("action").orEmpty().trim().lowercase()
        val res = backend.touch(
            sessionId = sid,
            action = action,
            x = payload.optInt("x"),
            y = payload.optInt("y"),
            fromX = payload.optInt("from_x"),
            fromY = payload.optInt("from_y"),
            toX = payload.optInt("to_x"),
            toY = payload.optInt("to_y"),
            durationMs = payload.optInt("duration_ms")?.takeIf { it > 0 }?.toLong(),
        )
        val status = res.optStr("status").orEmpty()
        if (status != "dispatched") {
            val hint = when (status) {
                "needs_visible_page" -> "页面未处于可见态，请先调用 browser_session(action=\"start\", reveal=true) 展开可见页面后再触控"
                "invalid_coordinates" -> "触控坐标无效（请提供 0..1000 范围内的整数坐标）"
                "needs_foreground" -> "应用当前不在前台，无法派发原生触控"
                "manual_control" -> "当前处于人工接管模式，请等待用户完成操作"
                else -> res.optStr("error") ?: status
            }
            error("触控操作 $action 失败（$status）：$hint")
        }
        return JsonPrimitive(res.toString())
    }

    private suspend fun handleLegacyDomAct(
        backend: BrowserBackend,
        sid: String,
        payload: JsonObject,
        action: String,
    ): JsonElement {
        maybeSwitchTab(backend, payload.optStr("tabId"))
        val beforeUrl = resolveActiveUrl(backend)
        val synthetic = buildJsonObject {
            put("action", action)
            put("target", payload.str("selector"))
            if (action == "fill") put("value", payload.str("text"))
        }
        val (cmd, targetLabel) = buildAndroidActCommand(synthetic)
        val res = backend.act(sid, cmd, waitText = "", trace = null)
        val activeId = resolveActiveTabId(backend)
        return JsonPrimitive(formatAndroidActResult(action, targetLabel, res, activeId, beforeUrl))
    }

    private suspend fun handleLegacyScroll(backend: BrowserBackend, sid: String, payload: JsonObject): JsonElement {
        maybeSwitchTab(backend, payload.optStr("tabId"))
        val beforeUrl = resolveActiveUrl(backend)
        val dy = payload.optInt("deltaY") ?: 480
        val direction = when {
            dy <= -50_000 -> "top"
            dy >= 50_000 -> "bottom"
            dy >= 0 -> "down"
            else -> "up"
        }
        val (cmd, label) = buildAndroidActCommand(buildJsonObject {
            put("action", "scroll")
            put("direction", direction)
        })
        val res = backend.act(sid, cmd, waitText = "", trace = null)
        val activeId = resolveActiveTabId(backend)
        return JsonPrimitive(formatAndroidActResult("scroll", label, res, activeId, beforeUrl))
    }

    private suspend fun maybeSwitchTab(backend: BrowserBackend, tabId: String?) {
        val target = tabId?.trim()?.takeIf { it.isNotEmpty() && it != "active" } ?: return
        val res = backend.tabSwitch(target)
        ensureSessionCallOk("tab_switch", res)
    }

    private suspend fun resolveActiveTabId(backend: BrowserBackend): String {
        val tabs = (backend.tabsList()["tabs"] as? JsonArray) ?: return "active"
        var firstId: String? = null
        for (elem in tabs) {
            val obj = elem as? JsonObject ?: continue
            val id = obj.optStr("tabId") ?: obj.optStr("tab_id") ?: obj.optStr("id") ?: continue
            if (firstId == null) firstId = id
            if (obj.optBool("active") == true) return id
        }
        return firstId ?: "active"
    }

    private suspend fun resolveActiveUrl(backend: BrowserBackend): String =
        runCatching { backend.sessionStatus().optStr("url").orEmpty() }.getOrDefault("")

    private fun ensureOpenSucceeded(res: BrowserResult, url: String) {
        if (res.status == "ready" || res.status == "navigation_observed") return
        val detail = res.loadFailure?.let { "${it.kind}/${it.code}: ${it.description}" }
            ?: res.text?.takeIf { it.isNotBlank() }
            ?: res.status
        error("打开网页失败（${res.status}，url=$url）：$detail")
    }

    private fun ensureSessionCallOk(op: String, res: JsonObject) {
        val status = res.optStr("status").orEmpty()
        if (status.isNotEmpty() && status !in setOf("ready", "ok", "closed", "navigation_observed")) {
            error("浏览器 $op 失败（$status）：${res.optStr("error") ?: status}")
        }
    }

    private fun detectImageExt(file: File, bytes: ByteArray): String = when {
        bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "jpg"
        bytes.size >= 8 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() -> "png"
        file.extension.equals("jpg", ignoreCase = true) || file.extension.equals("jpeg", ignoreCase = true) -> "jpg"
        else -> "png"
    }

    private fun normalizeTabsArray(rawTabs: JsonArray?): JsonArray = buildJsonArray {
        rawTabs?.forEach { elem ->
            val obj = elem as? JsonObject ?: return@forEach
            val id = obj.optStr("tabId") ?: obj.optStr("tab_id") ?: obj.optStr("id") ?: return@forEach
            add(
                tabInfoJson(
                    id = id,
                    title = obj.optStr("title").orEmpty(),
                    url = obj.optStr("url").orEmpty(),
                    active = obj.optBool("active") ?: false,
                ),
            )
        }
    }

    private fun tabFromJson(raw: JsonObject, fallbackUrl: String): JsonObject = tabInfoJson(
        id = raw.optStr("active_tab_id")
            ?: raw.optStr("activeTabId")
            ?: raw.optStr("tabId")
            ?: raw.optStr("tab_id")
            ?: raw.optStr("id")
            ?: "active",
        title = raw.optStr("title").orEmpty(),
        url = raw.optStr("url") ?: fallbackUrl,
        active = true,
    )

    private fun tabInfoJson(id: String, title: String, url: String, active: Boolean) = buildJsonObject {
        put("tabId", id)
        put("title", title)
        put("url", url)
        put("active", active)
    }

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content.orEmpty()
    private fun JsonObject.optStr(key: String): String? =
        this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
    private fun JsonObject.optBool(key: String): Boolean? =
        this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.booleanOrNull
    private fun JsonObject.optInt(key: String): Int? =
        this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.intOrNull
}
