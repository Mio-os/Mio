package com.mine.mio.platform.rustcore

import com.mine.mio.core.browser.BrowserResult
import com.mine.mio.core.browser.VALID_BROWSER_WAIT_CONDITIONS
import com.mine.mio.core.browser.parseStrictBrowserWaitTimeoutMs
import com.mine.mio.core.browser.samePageUrl
import java.net.URI
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

private val bridgeEvalJson = Json { ignoreUnknownKeys = true }

private val actSuccessStatuses = setOf(
    "dispatched",
    "page_changed",
    "navigation_observed",
    "expected_text_observed",
    "form_value_confirmed",
)

private val supportedDomActActions = setOf(
    "click",
    "fill",
    "select",
    "clear",
    "hover",
    "scroll",
    "scroll_to",
)

private val docIdPattern = Regex("^[A-Za-z0-9_-]+$")

/**
 * 将 `BrowserInteractiveOps.evalJs` 返回的 `result`（其内部 `JsonPrimitive.content` 为 JS `JSON.stringify(val)`）
 * 严格解包为与桌面端 CDP `eval_string` 1:1 字节级一致的纯字符串：
 * - JS boolean `true` -> `"true"`（不再是 `"\"true\""`）
 * - JS string `'{"ok":true}'` -> `'{"ok":true}'`（不再带额外外层引号与双重反斜杠转义）
 * - JS empty string `""` -> `""`
 * - JS `null` / `undefined` -> `"null"`
 * - JS object/array -> 紧凑 JSON 文本
 */
internal fun unwrapEvalJsResult(raw: JsonElement?): String {
    if (raw == null || raw is JsonNull) return "null"
    if (raw !is JsonPrimitive) return raw.toString()
    if (!raw.isString) return raw.content
    val content = raw.content
    if (content.isEmpty()) return ""
    val parsed = runCatching { bridgeEvalJson.parseToJsonElement(content) }.getOrNull() ?: return content
    return when (parsed) {
        is JsonNull -> "null"
        is JsonPrimitive -> parsed.content
        else -> parsed.toString()
    }
}

internal fun stripFileScheme(rawPath: String): String {
    val trimmed = rawPath.trim()
    if (!trimmed.startsWith("file:", ignoreCase = true)) return trimmed
    return runCatching { URI(trimmed).path }
        .getOrNull()
        ?.takeIf { it.isNotBlank() }
        ?: trimmed.removePrefix("file://").removePrefix("file:")
}

/**
 * 构造发往 Android `BrowserSession.act`（隔离世界 `browser-use.js`）的标准协议包：
 * - 铁律：必须显式携带 `"op": "act"`，否则 `browser-use.js` 会静默丢包导致 1.8s 超时 `result_unconfirmed`；
 * - 同时支持 `locator` 语义定位对象、`target` 控件引用（`documentId:id`）与纯 CSS 选择器。
 */
internal fun buildAndroidActCommand(payload: JsonObject): Pair<JsonObject, String> {
    val action = payload.optStrHelper("action").orEmpty().trim().lowercase()
    if (action !in supportedDomActActions) {
        error("不支持的 browser_act action：$action")
    }
    val valueElem = payload["value"]?.takeUnless { it is JsonNull } as? JsonPrimitive
    val valueStr = valueElem?.content
    if (action in setOf("fill", "select") && valueStr == null) {
        error("$action 缺少必需参数 value。")
    }
    val locatorObj = runCatching { payload["locator"]?.takeUnless { it is JsonNull }?.jsonObject }
        .getOrNull()
        ?.takeIf { !it.optStrHelper("by").isNullOrBlank() }
    val rawTarget = payload.optStrHelper("target") ?: payload.optStrHelper("selector")
    val parsedRef = rawTarget?.let(::parseObserveTargetRef)
    val needsNode = action !in setOf("scroll", "scroll_to")
    if (needsNode && locatorObj == null && rawTarget.isNullOrBlank()) {
        error("$action 需要提供 locator 或 target。")
    }

    val direction = payload.optStrHelper("direction")?.lowercase() ?: "down"
    val label = when {
        locatorObj != null -> "locator(${locatorObj.optStrHelper("by")}=${locatorObj.optStrHelper("value").orEmpty()})"
        !rawTarget.isNullOrBlank() -> rawTarget
        else -> direction
    }
    val cmd = buildJsonObject {
        put("op", "act")
        put("action", action)
        put("direction", direction)
        when {
            locatorObj != null -> put("locator", locatorObj)
            parsedRef != null -> {
                put("documentId", parsedRef.first)
                put("id", parsedRef.second)
            }
            !rawTarget.isNullOrBlank() -> putJsonObject("locator") {
                put("by", "css")
                put("value", rawTarget)
            }
        }
        if (valueStr != null && action in setOf("fill", "select")) {
            put("value", valueStr)
        }
    }
    return cmd to label
}

internal fun parseObserveTargetRef(raw: String): Pair<String, Int>? {
    val trimmed = raw.trim()
    val idx = trimmed.lastIndexOf(':')
    if (idx <= 0 || idx >= trimmed.lastIndex) return null
    val docId = trimmed.substring(0, idx)
    val elemId = trimmed.substring(idx + 1).toIntOrNull() ?: return null
    if (elemId <= 0 || !docIdPattern.matches(docId)) return null
    return docId to elemId
}

internal fun formatAndroidActResult(
    action: String,
    target: String,
    res: BrowserResult,
    activeTabId: String,
    beforeUrl: String,
): String {
    val currentUrl = res.snapshot?.url ?: res.url ?: beforeUrl
    val currentTitle = res.snapshot?.title.orEmpty()
    if (res.status in actSuccessStatuses) {
        val navigated = res.status == "navigation_observed" ||
            (beforeUrl.isNotBlank() && currentUrl.isNotBlank() && !samePageUrl(beforeUrl, currentUrl))
        val out = buildJsonObject {
            put("status", res.status)
            put("action", action)
            put("active_tab_id", activeTabId)
            put("url", currentUrl)
            put("title", currentTitle)
            put("navigated", navigated)
            res.text?.takeIf { it.isNotBlank() }?.let { put("page_text", it.take(1200)) }
            res.scroll?.let { put("scroll_result", it) }
            res.form?.let { f ->
                putJsonObject("form_result") {
                    put("verified", f.verified)
                    f.selectedValue?.let { put("selected_value", it) }
                    f.selectedLabel?.let { put("selected_label", it) }
                }
            }
        }
        return out.toString()
    }

    val baseReason = when (res.status) {
        "locator_not_found", "stale_target" -> "未找到可见目标元素：$target"
        "disabled" -> "目标元素处于禁用状态：$target"
        "hidden" -> "目标元素不可见或尺寸为 0：$target（若页面尚未展开，请先调用 browser_session(action=\"start\", reveal=true)）"
        "covered" -> "目标元素被其他浮层遮挡：$target（可先滚动或处理弹窗，再操作）"
        "needs_visible_page" -> "页面未处于可见态，请先调用 browser_session(action=\"start\", reveal=true) 展开浏览器后再操作"
        "needs_foreground" -> "应用当前不在前台，无法操控 Android WebView"
        "manual_control" -> "当前浏览器处于人工接管模式，请等待用户完成操作后再继续"
        "needs_user" -> "该控件属于敏感输入（如密码/文件选择），需调用 browser_handoff 交由用户手动完成"
        "unsupported_action" -> "目标元素不支持 $action 操作：$target"
        "option_not_found" -> "下拉框中未找到目标选项：$target"
        "option_not_unique" -> "下拉框匹配到多个选项，请提供更精确的值：$target"
        "no_page" -> "当前未打开任何网页，请先调用 browser_open"
        "page_loading" -> "页面仍在加载中，请稍候用 browser_wait 后重试"
        "load_failed" -> res.loadFailure?.let { "页面加载失败（${it.kind}/${it.code}）：${it.description}" }
            ?: "页面加载失败"
        "result_unconfirmed" -> "操作发出后未观测到生效或页面状态改变（target=$target，当前 url=$currentUrl）；请先调用 browser_observe 确认页面当前控件与可见性"
        else -> "浏览器操作失败（${res.status}，target=$target，url=$currentUrl）"
    }
    val hints = res.snapshot?.elements
        ?.filter { it.visibility == "visible" }
        ?.take(5)
        ?.takeIf { it.isNotEmpty() && res.status in setOf("locator_not_found", "stale_target", "hidden", "covered", "result_unconfirmed") }
        ?.joinToString("\n") { el ->
            "- [${el.kind}] \"${el.name}\" (target=${res.snapshot?.reference(el.id)})"
        }
    val fullMsg = buildString {
        append("$action 失败（${res.status}）：$baseReason")
        if (!hints.isNullOrBlank()) {
            append("\n当前页部分可见交互控件：\n")
            append(hints)
        }
    }
    error(fullMsg)
}

internal data class AndroidWaitRequest(
    val condition: String,
    val value: String,
    val timeoutMs: Long,
)

/**
 * 严格解析 Android 宿主桥 `wait` 请求参数：
 * 绝不用 `optInt` 吞掉 64 位整数溢出（如 `99999999999`）或把非法值静默夹成默认值。
 */
internal fun parseAndroidWaitRequest(payload: JsonObject): AndroidWaitRequest {
    val condition = payload.optStrHelper("condition")?.trim()
        ?: error("缺少参数 condition（支持：text_appear / text_disappear / selector_appear / selector_disappear / url_contains / ms）。")
    if (condition !in VALID_BROWSER_WAIT_CONDITIONS) {
        error("不支持的等待条件：$condition（支持：text_appear / text_disappear / selector_appear / selector_disappear / url_contains / ms）。")
    }
    val value = payload.optStrHelper("value").orEmpty()
    if (condition != "ms" && value.isBlank()) {
        error("条件等待缺少参数 value。")
    }
    val rawTimeout = payload["timeoutMs"] ?: payload["timeout_ms"]
    val timeoutMs = parseStrictBrowserWaitTimeoutMs(condition, rawTimeout).getOrElse { err ->
        error(err.message ?: "timeout_ms 超出合法范围 50..15000")
    }
    return AndroidWaitRequest(condition = condition, value = value, timeoutMs = timeoutMs)
}

private fun JsonObject.optStrHelper(key: String): String? =
    this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
