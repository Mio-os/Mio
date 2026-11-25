package com.mine.mio.core.tools.mcp

import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val ARG_BACKGROUND = "background"
private const val ARG_NOTIFY = "notify"

// MCP 工具：把远程 server 的一个工具包装成 domain Tool，invoke 转发 tools/call。
// 当服务端支持 2026-07-28 tasks 且原 schema 未占用同名键时，补充可选 background/notify 参数（默认前台等待）。
internal class McpTool(
    private val client: McpClient,
    private val rawDef: ToolDefinition,
    private val supportsBackgroundTask: Boolean = false,
) : Tool {
    private val rawProps: Set<String> = rawDef.inputSchema["properties"].obj()?.keys.orEmpty()
    private val injectBackground: Boolean = supportsBackgroundTask && ARG_BACKGROUND !in rawProps
    private val injectNotify: Boolean = supportsBackgroundTask && ARG_NOTIFY !in rawProps

    override val definition: ToolDefinition = if (!injectBackground && !injectNotify) rawDef else {
        rawDef.copy(inputSchema = augmentSchema(rawDef.inputSchema, injectBackground, injectNotify))
    }

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val defaultNotify = !call.context.silentBackgroundJobs
        val background = if (injectBackground) arguments[ARG_BACKGROUND].boolOrDefault(false) else false
        val notify = if (injectNotify) arguments[ARG_NOTIFY].boolOrDefault(defaultNotify) else defaultNotify
        val forwarded = if (injectBackground || injectNotify) {
            JsonObject(arguments.filterKeys { k ->
                !(injectBackground && k == ARG_BACKGROUND) && !(injectNotify && k == ARG_NOTIFY)
            })
        } else {
            arguments
        }
        return client.callTool(
            name = rawDef.name,
            arguments = coerceArguments(forwarded, rawDef.inputSchema),
            background = background,
            notify = notify,
            call = call,
            mcpUi = rawDef.mcpUi,
        )
    }
}

private fun JsonElement?.boolOrDefault(default: Boolean): Boolean {
    val prim = this as? JsonPrimitive ?: return default
    return prim.booleanOrNull ?: when (prim.content.trim().lowercase()) {
        "true" -> true
        "false" -> false
        else -> default
    }
}

private fun augmentSchema(schema: JsonObject, addBackground: Boolean, addNotify: Boolean): JsonObject {
    val origProps = schema["properties"].obj() ?: JsonObject(emptyMap())
    val mergedProps = buildJsonObject {
        origProps.forEach { (k, v) -> put(k, v) }
        if (addBackground) {
            put(ARG_BACKGROUND, buildJsonObject {
                put("type", "boolean")
                put("description", "设为 true 且服务端返回异步长任务时转后台并立即返回 job_id；默认 false 前台等待。后台完成后默认自动通知，无需反复查询。")
            })
        }
        if (addNotify) {
            put(ARG_NOTIFY, buildJsonObject {
                put("type", "boolean")
                put("description", "仅 background=true 时生效：完成或失败后是否自动通知本会话；默认开启，静默运行默认关闭。")
            })
        }
    }
    return buildJsonObject {
        schema.forEach { (k, v) -> if (k != "properties") put(k, v) }
        put("properties", mergedProps)
    }
}

// 按 schema 声明类型强转模型参数（字符串↔数字/布尔）；仅顶层、转不动保留原样交 server 报错。
private fun coerceArguments(arguments: JsonObject, schema: JsonObject): JsonObject {
    val properties = schema["properties"].obj() ?: return arguments
    val coerced = arguments.toMutableMap()
    for ((key, propSchema) in properties) {
        val value = arguments[key] ?: continue
        val expected = expectedType(propSchema.obj()) ?: continue
        coerced[key] = coerceValue(value, expected)
    }
    return JsonObject(coerced)
}

private fun expectedType(propSchema: JsonObject?): String? {
    if (propSchema == null) return null
    propSchema["type"]?.str()?.let { return it }
    for (key in listOf("oneOf", "anyOf")) {
        val t = propSchema[key].arr()
            ?.mapNotNull { it.obj()?.get("type")?.str() }
            ?.firstOrNull { it != "null" }
        if (t != null) return t
    }
    return null
}

private fun coerceValue(value: JsonElement, expected: String): JsonElement {
    if (value !is JsonPrimitive || value is JsonNull) return value
    val text = value.content.trim()
    return if (value.isString) {
        when (expected) {
            "integer" -> text.toLongOrNull()?.let { JsonPrimitive(it) } ?: value
            "number" -> text.toLongOrNull()?.let { JsonPrimitive(it) }
                ?: text.toDoubleOrNull()?.let { JsonPrimitive(it) }
                ?: value
            "boolean" -> when (text.lowercase()) {
                "true" -> JsonPrimitive(true)
                "false" -> JsonPrimitive(false)
                else -> value
            }
            else -> value
        }
    } else {
        if (expected == "string") JsonPrimitive(text) else value
    }
}
