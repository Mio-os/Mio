package com.mine.mio.core.browser

import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolResultContent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

// 高级语义操作（browser_act）、真机原生触控（browser_touch）、主世界 JS 求值（browser_eval）与单站 Cookie（browser_cookies）。
internal fun browserActionTools(session: BrowserSession): List<Tool> = listOf(
    BrowserActTool(session),
    BrowserTouchTool(session),
    BrowserEvalTool(session),
    BrowserCookiesTool(session),
)

private class BrowserActTool(private val session: BrowserSession) : Tool {
    override val definition = browserToolDef(
        name = "browser_act",
        description = "对当前页执行高级语义操作：click/fill/select/clear/hover/press_key/scroll/scroll_to/back/forward/reload。元素操作支持既有 target 引用或 Playwright 风格直接定位 locator（无需先 observe）。",
        access = ToolAccess.WRITE,
        required = listOf("action"),
    ) {
        field("action", "网页动作",
            "click", "fill", "select", "clear", "hover", "press_key", "scroll", "scroll_to",
            *BrowserHistoryAction.entries.map { it.wireName }.toTypedArray())
        field("target", "元素操作的完整控件引用（documentId:id），与 locator 二选一；press_key 不使用")
        putJsonObject("locator") {
            put("type", "object")
            put("description", "元素操作直接定位对象，免先 observe；press_key 不使用")
            putJsonObject("properties") {
                field("by", "定位方式", "role", "text", "label", "placeholder", "css")
                field("value", "匹配文本、标签、占位符或 CSS 选择器")
                field("role", "仅 by=role 时可选：button/link/textbox/checkbox/tab/menuitem 等")
                boolField("exact", "是否精确匹配文本，默认 false（子串忽略大小写）")
                offsetField("index", "匹配多项时取第几个（默认 0）")
                field("within", "可选限定范围的 CSS 选择器或区域名称")
            }
        }
        field("value", "fill 文本、select 选项值/名称，或 press_key 键名（Enter/Tab/Escape 等；发给当前焦点）")
        field("direction", "scroll 或无目标 scroll_to 方向，默认 down", "up", "down", "top", "bottom")
        field("wait_text", "可选，等待动作后新出现的文字；press_key 忽略，back/forward/reload 不接受")
        boolField("trace_history", "可选，同步记录 WebView 历史及索引")
    }

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        validateBrowserId(arguments)?.let { return it }
        val sid = call.sessionId.takeIf { it.isNotBlank() } ?: return browserError("needs_chat_session")
        val action = arguments.string("action").orEmpty()
        if (action == "press_key") {
            val key = arguments.string("value").orEmpty()
            if (key.isBlank()) return browserError("invalid_action_or_target")
            return jsonToolResult(session.pressKey(sid, key))
        }
        val waitText = arguments.string("wait_text").orEmpty().trim().take(220)
        val trace = if (traceBrowserHistory(action, arguments.boolean("trace_history"))) {
            BrowserTraceCall(sid, call.callId, "browser_act", arguments)
        } else null
        val history = BrowserHistoryAction.entries.firstOrNull { it.wireName == action }
        if (history != null) {
            if (waitText.isNotEmpty()) return browserError("invalid_action_or_target")
            return session.navigate(sid, history, trace).toToolResult(null)
        }
        val command = buildBrowserActCommand(arguments) ?: return browserError("invalid_action_or_target")
        return session.act(sid, command, waitText, trace).toToolResult(null)
    }
}

internal fun buildBrowserActCommand(arguments: JsonObject): JsonObject? {
    val action = arguments.string("action") ?: return null
    if (action !in setOf("click", "fill", "select", "clear", "hover", "scroll", "scroll_to")) return null
    val value = arguments.string("value")
    if (action in setOf("fill", "select") && (value == null || value.length > 16_000)) return null
    val locator = runCatching { arguments["locator"]?.jsonObject }.getOrNull()?.takeIf { !it.string("by").isNullOrBlank() }
    val target = arguments.string("target").orEmpty()
    val id = target.substringAfterLast(':', "").toIntOrNull()
    val documentId = target.substringBeforeLast(':', "")
    val hasValidTarget = id != null && id > 0 && documentId.isNotBlank()
    val needsNode = action !in setOf("scroll", "scroll_to")
    if (needsNode && locator == null && !hasValidTarget) return null
    return buildJsonObject {
        put("op", "act")
        put("action", action)
        put("direction", arguments.string("direction") ?: "down")
        if (locator != null) {
            put("locator", locator)
        } else if (hasValidTarget) {
            put("documentId", documentId)
            put("id", id)
        }
        value?.let { put("value", it) }
    }
}

private class BrowserTouchTool(private val session: BrowserSession) : Tool {
    override val definition = browserToolDef(
        name = "browser_touch",
        description = "按 0..1000 归一化可视区坐标直接派发真机级 Android MotionEvent 触控（tap/double_tap/long_press/swipe），适合 Canvas、地图、滑块与非标准 DOM，建议先 browser_screenshot(grid=true) 定位。",
        access = ToolAccess.WRITE,
        required = listOf("action"),
    ) {
        field("action", "触控动作", "tap", "double_tap", "long_press", "swipe")
        intField("x", "目标 X 坐标（0..1000，tap/double_tap/long_press 必填）", min = 0, max = 1000)
        intField("y", "目标 Y 坐标（0..1000，tap/double_tap/long_press 必填）", min = 0, max = 1000)
        intField("from_x", "滑动起点 X（0..1000，swipe 必填）", min = 0, max = 1000)
        intField("from_y", "滑动起点 Y（0..1000，swipe 必填）", min = 0, max = 1000)
        intField("to_x", "滑动终点 X（0..1000，swipe 必填）", min = 0, max = 1000)
        intField("to_y", "滑动终点 Y（0..1000，swipe 必填）", min = 0, max = 1000)
        intField("duration_ms", "可选持续毫秒数（long_press 默认 600，swipe 默认 320）", min = 100, max = 2500)
    }

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        validateBrowserId(arguments)?.let { return it }
        val sid = call.sessionId.takeIf { it.isNotBlank() } ?: return browserError("needs_chat_session")
        val payload = session.touch(
            sessionId = sid,
            action = arguments.string("action").orEmpty(),
            x = arguments.intValue("x"),
            y = arguments.intValue("y"),
            fromX = arguments.intValue("from_x"),
            fromY = arguments.intValue("from_y"),
            toX = arguments.intValue("to_x"),
            toY = arguments.intValue("to_y"),
            durationMs = arguments.intValue("duration_ms")?.toLong(),
        )
        return jsonToolResult(payload)
    }
}

private class BrowserEvalTool(private val session: BrowserSession) : Tool {
    override val definition = browserToolDef(
        name = "browser_eval",
        description = "在当前页主 JS 世界执行受控表达式或异步脚本（支持 Promise）并返回 JSON 序列化结果，适合 Shadow DOM 查询、自定义正则/XPath 搜索或批量数据提取。",
        access = ToolAccess.WRITE,
        required = listOf("expression"),
    ) {
        field("expression", "要执行的 JavaScript 表达式或 IIFE（上限 16000 字符）")
        intField("timeout_ms", "异步 Promise 等待超时毫秒数（默认 5000，上限 10000）", min = 500, max = 10_000)
    }

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        validateBrowserId(arguments)?.let { return it }
        val sid = call.sessionId.takeIf { it.isNotBlank() } ?: return browserError("needs_chat_session")
        val expr = arguments.string("expression").orEmpty()
        if (expr.isBlank() || expr.length > 16_000) return jsonToolResult(browserErrorPayload("invalid_expression"))
        val timeout = (arguments.intValue("timeout_ms") ?: 5_000).toLong()
        return jsonToolResult(session.evalJs(sid, expr, timeout))
    }
}

private class BrowserCookiesTool(private val session: BrowserSession) : Tool {
    override val definition = browserToolDef(
        name = "browser_cookies",
        description = "读取或清理 MioBrowser 中指定 HTTPS 域名根路径可见的 Cookie。list 返回脱敏摘要；clear_domain 按这些名称清理 Path=/ 的 Cookie，不做全局清空，也不保证清除其他路径的登录态。",
        access = ToolAccess.WRITE,
        required = listOf("action"),
    ) {
        field("action", "Cookie 操作", "list", "clear_domain")
        field("domain", "可选目标域名（如 github.com）；省略则默认取当前活跃页域名")
    }

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        validateBrowserId(arguments)?.let { return it }
        val sid = call.sessionId.takeIf { it.isNotBlank() } ?: return browserError("needs_chat_session")
        return jsonToolResult(session.cookies(sid, arguments.string("action").orEmpty(), arguments.string("domain")))
    }
}
