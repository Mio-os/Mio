package com.mine.mio.platform.rustcore

import java.net.URI
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

private val bridgeEvalJson = Json { ignoreUnknownKeys = true }

private val actSuccessStatuses = setOf(
    "dispatched",
    "page_changed",
    "navigation_observed",
    "expected_text_observed",
    "form_value_confirmed",
)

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

internal fun ensureActSucceeded(action: String, target: String, status: String, text: String?): String {
    if (status in actSuccessStatuses) {
        return text?.takeIf { it.isNotBlank() } ?: "已执行 $action（$status）"
    }
    val reason = when (status) {
        "locator_not_found", "stale_target" -> "未找到可见目标元素：$target"
        "disabled" -> "目标元素处于禁用状态：$target"
        "hidden" -> "目标元素不可见或尺寸为 0：$target"
        "covered" -> "目标元素被页面遮挡：$target"
        "needs_visible_page" -> "页面未处于可见态，可先调用 browser_session(action=\"start\", reveal=true) 展开可见页或改用 browser_eval"
        "needs_user" -> "该操作需要用户手动介入（如敏感控件/文件选择）"
        "unsupported_action" -> "目标元素不支持 $action 操作：$target"
        "no_page" -> "当前未打开任何网页"
        "page_loading" -> "页面仍在加载中，请稍后重试"
        "result_unconfirmed" -> "操作发出后未观测到生效或页面状态改变（target=$target）；可先用 browser_observe 确认元素可见，或改用 browser_eval"
        else -> "浏览器操作失败（$status，target=$target）"
    }
    error("$action 失败（$status）：$reason")
}
