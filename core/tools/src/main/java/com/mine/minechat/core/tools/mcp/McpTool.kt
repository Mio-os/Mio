package com.mine.minechat.core.tools.mcp

import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// MCP 工具：把远程 server 的一个工具包装成 domain Tool，invoke 转发 tools/call。
internal class McpTool(
    private val client: McpClient,
    private val def: ToolDefinition,
) : Tool {
    override val definition: ToolDefinition get() = def
    override suspend fun invoke(arguments: JsonObject, call: com.mine.minechat.core.domain.tool.ToolCallContext): ToolResultContent =
        client.callTool(def.name, coerceArguments(arguments, def.inputSchema))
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

// 取参数声明的期望类型：优先顶层 "type"，否则取 oneOf/anyOf 第一个非 null 分支。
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

// 单值转换：字符串→integer/number/boolean、数字|布尔→字符串；其余原样保留。
private fun coerceValue(value: JsonElement, expected: String): JsonElement {
    if (value !is JsonPrimitive || value is JsonNull) return value // object/array/null 不动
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
        // 反向：schema 要 string 而模型给了数字/布尔 → 转成字符串（严格 server 同样会拒类型不符）
        if (expected == "string") JsonPrimitive(text) else value
    }
}
