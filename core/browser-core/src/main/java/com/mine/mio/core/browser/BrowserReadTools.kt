package com.mine.mio.core.browser

import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolExecutionMode
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.tools.local.webgrab.WebGrabTextFormat
import com.mine.mio.core.tools.local.webgrab.WebGrabTextPipeline
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

fun browserReadTools(backend: BrowserBackend): List<Tool> = listOf(
    BrowserObserveTool(backend),
    BrowserReadTool(backend),
    BrowserScreenshotTool(backend),
    BrowserWaitTool(backend),
)

private class BrowserObserveTool(private val backend: BrowserBackend) : Tool {
    override val definition = browserToolDef(
        name = "browser_observe",
        description = "扫描当前页可交互控件（含主文档与 iframe 的 target）、结构化表格、JSON 与摘要正文。需要完整 Markdown/HTML 源码或正则检索请改用 browser_read。",
        access = ToolAccess.READ,
    ) {
        field("query", "控件名称、区域或编号")
        field("kind", "控件类型。toggle 查询全部勾选类控件",
            "input", "button", "link", "select", "toggle", "checkbox", "radio", "switch")
        field("region", "表单、栏目、弹窗、iframe 名称或来源")
        field("scope", "视口或已加载的控件", "viewport", "loaded")
        offsetField("offset", "从 0 开始的候选控件偏移，继续查看时使用 next_offset")
        offsetField("text_offset", "从 0 开始的 page_text 续读偏移（每段 3600 字），继续读取时使用 next_text_offset")
        offsetField("table_index", "从 0 开始的表格序号，默认读取第一张，表格数见 table_count")
        offsetField("row_offset", "该表的起始行，继续读取时使用 table.next_row_offset")
        offsetField("column_offset", "该表当前行页的起始单元格，继续读取时使用 table.next_column_offset")
        offsetField("cell_offset", "只读取指定单元格，从 0 或该单元格的 next_offset 继续")
        offsetField("json_offset", "JSON 原文字符位置，继续读取时使用 json_body.next_offset")
        boolField("trace_history", "可选，同步记录浏览器历史快照")
    }

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        validateBrowserId(arguments)?.let { return it }
        val sid = call.sessionId.takeIf { it.isNotBlank() } ?: return browserError("needs_chat_session")
        val trace = if (traceBrowserHistory(null, arguments.boolean("trace_history"))) {
            BrowserTraceCall(sid, call.callId, "browser_observe", arguments)
        } else null
        return backend.observe(sid, arguments, trace).toToolResult(arguments)
    }
}

private class BrowserReadTool(private val backend: BrowserBackend) : Tool {
    override val definition = browserToolDef(
        name = "browser_read",
        description = "读取当前已打开活页（带登录态与 SPA 动态渲染结果）：支持 Markdown、HTML DOM 或纯文本，可按 CSS selector 限定区域，用 slice 截取或 script（line:行区间、/正则/、regex:正则）搜索。最终工具回传总文本上限 24000 字符，超出时中间内容截断；大正文请分段读取。",
        access = ToolAccess.READ,
    ) {
        field("format", "输出格式，默认 markdown", "markdown", "html", "text")
        field("selector", "可选 CSS 选择器；仅明确知道目标选择器时填写，不确定直接省略读整页，勿猜测")
        field("slice", "可选字符截取：2000 = 从头取 2000 字；1000-3000 = 区间；5000- = 到末尾")
        field("script", "可选筛选：line:10-30 取行区间；/正则/ 或 regex:正则（支持 /pattern/i）搜索匹配行")
        intField("max_chars", "正文提取字符上限，默认 24000、最高 80000；最终回传连同元数据仍受 24000 字符上限约束", min = 500, max = 80_000)
    }

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        validateBrowserId(arguments)?.let { return it }
        val sid = call.sessionId.takeIf { it.isNotBlank() } ?: return browserError("needs_chat_session")
        val format = WebGrabTextFormat.parse(arguments.string("format"))
            ?: return jsonToolResult(browserErrorPayload("invalid_format"))
        val slice = arguments.string("slice")?.ifBlank { null }
        WebGrabTextPipeline.validateSlice(slice)?.let { err ->
            return jsonToolResult(buildJsonObject { put("status", "invalid_slice"); put("error", err) })
        }
        val req = BrowserReadRequest(
            format = format,
            selector = sanitizeReadSelector(arguments.string("selector")),
            slice = slice,
            script = arguments.string("script")?.trim()?.ifBlank { null },
            maxChars = arguments.intValue("max_chars") ?: 24_000,
        )
        val (url, outcome) = backend.readPageContent(sid, req)
        return when (outcome) {
            is BrowserReadOutcome.Ok -> jsonToolResult(buildJsonObject {
                put("status", "ready")
                put("browser_id", DEFAULT_BROWSER_ID)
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
            })
            is BrowserReadOutcome.Fail -> jsonToolResult(buildJsonObject {
                put("status", outcome.status)
                put("browser_id", DEFAULT_BROWSER_ID)
                put("url", url)
                put("error", outcome.reason)
            })
        }
    }
}

fun sanitizeReadSelector(raw: String?): String? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    return if (trimmed.lowercase() in WHOLE_PAGE_SELECTORS) null else trimmed
}

private val WHOLE_PAGE_SELECTORS = setOf("null", "none", "undefined", "*", "body", "html", "document")

private class BrowserScreenshotTool(private val backend: BrowserBackend) : Tool {
    override val definition = browserToolDef(
        name = "browser_screenshot",
        description = "截取当前浏览器可视画面并回填给视觉模型。需要配合 browser_touch 按坐标点击/滑动时建议设 grid=true 叠加 0..1000 坐标网格。",
        access = ToolAccess.READ,
        executionMode = ToolExecutionMode.EXCLUSIVE,
    ) {
        boolField("grid", "可选，叠加 0..1000 归一化坐标网格与刻度，默认 false")
        boolField("numbers", "可选，临时叠加交互控件编号标签后截图，默认 false")
        intField("quality", "可选 JPEG 质量（40..95，默认 75）", min = 40, max = 95)
    }

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        validateBrowserId(arguments)?.let { return it }
        val sid = call.sessionId.takeIf { it.isNotBlank() } ?: return browserError("needs_chat_session")
        val (payload, imageUri) = backend.captureScreenshot(
            sessionId = sid,
            grid = arguments.boolean("grid") == true,
            numbers = arguments.boolean("numbers") == true,
            quality = arguments.intValue("quality") ?: 75,
        )
        return jsonToolResult(payload, modelImages = listOfNotNull(imageUri))
    }
}

private class BrowserWaitTool(private val backend: BrowserBackend) : Tool {
    override val definition = browserToolDef(
        name = "browser_wait",
        description = "等待当前网页满足指定条件（文本出现/消失、CSS 选择器出现/消失、URL 包含子串或短延时），适用于 SPA 异步加载与操作后稳定等待。",
        access = ToolAccess.READ,
        executionMode = ToolExecutionMode.EXCLUSIVE,
        required = listOf("condition"),
    ) {
        field("condition", "等待条件类型",
            "text_appear", "text_disappear", "selector_appear", "selector_disappear", "url_contains", "ms")
        field("value", "条件值（文本、CSS 选择器或 URL 子串；condition=ms 时可省略）")
        intField("timeout_ms", "超时或等待毫秒数（50..15000）：条件等待默认 5000；ms 默认 1000", min = 50, max = 15_000)
    }

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        validateAllowedBrowserArgs("browser_wait", arguments, ALLOWED_ARGS)?.let { return it }
        validateBrowserId(arguments)?.let { return it }
        val sid = call.sessionId.takeIf { it.isNotBlank() } ?: return browserError("needs_chat_session")
        val cond = arguments.string("condition").orEmpty().trim()
        if (cond !in VALID_BROWSER_WAIT_CONDITIONS) return jsonToolResult(browserErrorPayload("invalid_condition"))
        val value = arguments.string("value").orEmpty()
        if (cond != "ms" && value.isBlank()) return jsonToolResult(browserErrorPayload("value_required"))
        val timeout = parseStrictBrowserWaitTimeoutMs(cond, arguments["timeout_ms"]).getOrElse { err ->
            return jsonToolResult(buildJsonObject {
                put("status", "invalid_timeout_ms")
                put("browser_id", DEFAULT_BROWSER_ID)
                put("error", err.message ?: "timeout_ms 超出合法范围 50..15000")
            })
        }
        return jsonToolResult(backend.waitFor(sid, cond, value, timeout))
    }

    private companion object {
        val ALLOWED_ARGS = setOf("browser_id", "condition", "value", "timeout_ms")
    }
}
