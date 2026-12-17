package com.mine.mio.core.browser

import com.mine.mio.core.domain.tool.BROWSER_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolExecutionMode
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

// 跨平台统一 Browser use 工具组（共 12 个工具，Android / Windows / Linux 共享唯一实现）。
fun browserTools(backend: BrowserBackend): List<Tool> =
    browserSessionTools(backend) + browserReadTools(backend) + browserActionTools(backend)

internal fun browserToolDef(
    name: String,
    description: String,
    access: ToolAccess,
    executionMode: ToolExecutionMode = ToolExecutionMode.AUTO,
    required: List<String> = emptyList(),
    properties: JsonObjectBuilder.() -> Unit,
) = ToolDefinition(
    name = name,
    description = description,
    inputSchema = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            browserIdField()
            properties()
        }
        putJsonArray("required") { required.forEach { add(it) } }
    },
    source = ToolSource.LOCAL,
    group = BROWSER_TOOL_ID,
    access = access,
    executionMode = executionMode,
)

fun validateBrowserId(arguments: JsonObject): ToolResultContent? {
    val raw = arguments.string("browser_id")?.trim().orEmpty()
    if (raw.isEmpty() || raw == DEFAULT_BROWSER_ID) return null
    return jsonToolResult(browserErrorPayload("unknown_browser_id"))
}

fun validateAllowedBrowserArgs(
    toolName: String,
    arguments: JsonObject,
    allowed: Set<String>,
): ToolResultContent? {
    val unknown = arguments.keys.filter { it !in allowed }.sorted()
    if (unknown.isEmpty()) return null
    val allowedList = allowed.sorted().joinToString(", ")
    return jsonToolResult(buildJsonObject {
        put("status", "unknown_arguments")
        put("browser_id", DEFAULT_BROWSER_ID)
        put("error", "工具 '$toolName' 收到未知参数 [${unknown.joinToString(", ")}]。合法参数列表：[$allowedList]。请移除未知字段后重试。")
    })
}

fun jsonToolResult(payload: JsonObject, modelImages: List<String> = emptyList()): ToolResultContent {
    val status = payload.string("status").orEmpty()
    val ok = status in OK_BROWSER_STATUSES
    return ToolResultContent(text = payload.toString(), isError = !ok, modelImages = modelImages)
}

fun browserError(status: String): ToolResultContent = BrowserResult(status).toToolResult(null)

fun BrowserResult.toToolResult(filter: JsonObject?): ToolResultContent {
    val payload = buildJsonObject {
        put("status", status)
        put("browser_id", DEFAULT_BROWSER_ID)
        loadFailure?.let { failure ->
            putJsonObject("error") {
                put("kind", failure.kind)
                put("code", failure.code)
                put("description", failure.description)
            }
        }
        historyTrace?.let { put("history_trace", it) }
        (snapshot?.url ?: url)?.let { put("url", it) }
        text?.takeIf { it.isNotEmpty() }?.let { put("page_text", it) }
        scroll?.let { put("scroll_result", it) }
        content?.let { fields ->
            for (key in listOf("table_count", "table", "json_body", "tab_id", "text_total", "next_text_offset")) {
                fields[key]?.let { put(key, it) }
            }
        }
        form?.let { value ->
            putJsonObject("form_result") {
                put("verified", value.verified)
                value.selectedValue?.let { put("selected_value", it) }
                value.selectedLabel?.let { put("selected_label", it) }
            }
        }
        snapshot?.let { page ->
            put("title", page.title)
            val requestedScope = filter?.string("scope")
            val query = filter?.string("query").orEmpty().trim()
            val kind = filter?.string("kind").orEmpty()
            val region = filter?.string("region").orEmpty().trim()
            val initial = page.filtered(query, kind, region, loaded = requestedScope == "loaded").toList()
            val candidates = if (initial.isEmpty() && requestedScope == null) {
                page.filtered(query, kind, region, loaded = true).toList()
            } else {
                initial
            }
            val offset = filter?.string("offset")?.toIntOrNull()?.coerceIn(0, candidates.size) ?: 0
            put("matched", candidates.size)
            if (offset + 30 < candidates.size) put("next_offset", offset + 30)
            putJsonArray("elements") {
                for (item in candidates.drop(offset).take(30)) add(buildJsonObject {
                    put("id", item.id)
                    put("target", page.reference(item.id))
                    put("kind", item.kind)
                    put("name", item.name)
                    put("region", item.region)
                    item.frameOrigin?.let { put("frame_origin", it) }
                    put("visibility", item.visibility)
                    if (item.disabled) put("disabled", true)
                    if (item.manual) put("needs_user", true)
                    item.checked?.let { put("checked", it) }
                    item.toggleType?.let { put("toggle_type", it) }
                    if (item.indeterminate) put("indeterminate", true)
                })
            }
        }
    }
    val ok = status in OK_BROWSER_STATUSES
    return ToolResultContent(payload.toString(), isError = !ok)
}

private val OK_BROWSER_STATUSES = setOf(
    "ready", "closed", "dispatched", "page_changed", "navigation_observed",
    "expected_text_observed", "result_unconfirmed", "form_value_confirmed",
    "condition_met", "timeout", "handoff_requested",
)

private val tracedNavigationActions = setOf("click", "back", "forward", "reload")

fun traceBrowserHistory(action: String?, requested: Boolean?): Boolean =
    (requested ?: (action == "back")) && (action == null || action in tracedNavigationActions)

fun observeContentCommand(arguments: JsonObject) = buildJsonObject {
    put("op", "observe")
    (arguments["text_offset"] as? JsonPrimitive)?.intOrNull?.let { put("textOffset", it.coerceAtLeast(0)) }
    putJsonObject("content") {
        for (key in listOf("table_index", "row_offset", "column_offset", "cell_offset", "json_offset")) {
            (arguments[key] as? JsonPrimitive)?.intOrNull?.let { put(key, it.coerceAtLeast(0)) }
        }
    }
}

internal fun JsonObjectBuilder.browserIdField() = field("browser_id", "可选浏览器实例 ID，默认 default（预留多实例扩展）。")

internal fun JsonObjectBuilder.offsetField(name: String, description: String) =
    putJsonObject(name) {
        put("type", "integer")
        put("description", description)
        put("minimum", 0)
    }

internal fun JsonObjectBuilder.intField(name: String, description: String, min: Int? = null, max: Int? = null) =
    putJsonObject(name) {
        put("type", "integer")
        put("description", description)
        min?.let { put("minimum", it) }
        max?.let { put("maximum", it) }
    }

internal fun JsonObjectBuilder.boolField(name: String, description: String) =
    putJsonObject(name) {
        put("type", "boolean")
        put("description", description)
    }

internal fun JsonObjectBuilder.field(name: String, description: String, vararg choices: String) {
    put(name, buildJsonObject {
        put("type", "string")
        put("description", description)
        if (choices.isNotEmpty()) put("enum", buildJsonArray { choices.forEach { add(it) } })
    })
}
