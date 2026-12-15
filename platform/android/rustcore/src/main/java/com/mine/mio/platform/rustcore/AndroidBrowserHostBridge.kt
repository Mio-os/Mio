package com.mine.mio.platform.rustcore

import com.mine.mio.core.browser.BrowserBackend
import com.mine.mio.core.browser.BrowserHistoryAction
import com.mine.mio.core.browser.BrowserReadOutcome
import com.mine.mio.core.browser.BrowserReadRequest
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
 * 完整对齐 `BrowserInteractiveOps` 真实契约（`status="ready"`、`Pair(url, BrowserReadOutcome)`、
 * 真实 `tab-N` / `active_tab_id` 追踪、`handoff` 不重载页面、原生截屏叠层/JPEG 格式与原生 CookieManager）。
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
                    url = res.url ?: res.snapshot?.url ?: url,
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
                    url = res.url ?: res.snapshot?.url ?: url,
                    active = true,
                )
            }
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
            "click" -> {
                maybeSwitchTab(backend, payload.optStr("tabId"))
                val sel = payload.str("selector")
                val cmd = buildJsonObject {
                    put("action", "click")
                    put("locator", buildJsonObject {
                        put("by", "css")
                        put("value", sel)
                    })
                }
                val res = backend.act(sid, cmd, waitText = "", trace = null)
                JsonPrimitive(ensureActSucceeded("click", sel, res.status, res.text))
            }
            "type_text" -> {
                maybeSwitchTab(backend, payload.optStr("tabId"))
                val sel = payload.str("selector")
                val text = payload.str("text")
                val cmd = buildJsonObject {
                    put("action", "fill")
                    put("locator", buildJsonObject {
                        put("by", "css")
                        put("value", sel)
                    })
                    put("value", text)
                }
                val res = backend.act(sid, cmd, waitText = "", trace = null)
                JsonPrimitive(ensureActSucceeded("fill", sel, res.status, res.text))
            }
            "scroll" -> {
                maybeSwitchTab(backend, payload.optStr("tabId"))
                val dy = payload.optInt("deltaY") ?: 480
                val direction = when {
                    dy <= -50_000 -> "top"
                    dy >= 50_000 -> "bottom"
                    dy >= 0 -> "down"
                    else -> "up"
                }
                val cmd = buildJsonObject {
                    put("action", "scroll")
                    put("direction", direction)
                }
                val res = backend.act(sid, cmd, waitText = "", trace = null)
                JsonPrimitive(ensureActSucceeded("scroll", direction, res.status, res.text))
            }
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
                }
            }
            "cookies" -> {
                maybeSwitchTab(backend, payload.optStr("tabId"))
                val action = payload.optStr("action") ?: "list"
                val domain = payload.optStr("domain")
                val res = backend.cookies(sid, action, domain)
                val status = res.optStr("status").orEmpty()
                if (status in setOf("domain_required", "invalid_action", "error")) {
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
                val res = backend.navigate(sid, BrowserHistoryAction.Back, trace = null)
                JsonPrimitive(res.text ?: res.status)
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

    private suspend fun maybeSwitchTab(backend: BrowserBackend, tabId: String?) {
        val target = tabId?.trim()?.takeIf { it.isNotEmpty() && it != "active" } ?: return
        runCatching { backend.tabSwitch(target) }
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

    private fun ensureOpenSucceeded(res: com.mine.mio.core.browser.BrowserResult, url: String) {
        if (res.status in setOf("needs_foreground", "manual_control", "renderer_gone", "invalid_url", "blocked_url")) {
            error("打开网页失败（${res.status}，url=$url）：${res.text ?: res.status}")
        }
    }

    private fun ensureSessionCallOk(op: String, res: JsonObject) {
        val status = res.optStr("status").orEmpty()
        if (status in setOf("needs_foreground", "manual_control", "tab_not_found", "renderer_gone", "error")) {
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
