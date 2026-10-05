package com.mine.minechat.core.tools.mcp

import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * MCP 工具：把远程 server 里的一个工具包装成 domain Tool，invoke 转发 tools/call。
 * 转发前先按 inputSchema 对模型生成的参数做类型强转（见 [coerceArguments]）。
 */
internal class McpTool(
    private val client: McpClient,
    private val def: ToolDefinition,
) : Tool {
    override val definition: ToolDefinition get() = def
    override suspend fun invoke(arguments: JsonObject): ToolResultContent =
        client.callTool(def.name, coerceArguments(arguments, def.inputSchema))
}

/**
 * 参数类型强转：模型（尤其小模型）常把数字/布尔写成字符串（"42"/"true"），严格 server
 * 按 schema 校验会直接拒收——MCP 协议不假设 AI 输出类型正确，转换责任在客户端一侧。
 * 按 schema.properties 的声明类型逐参数转换；转不动的保留原样（交给 server 报错，
 * 错误文本经多轮循环回炉给模型自纠）。仅处理顶层参数，嵌套 object/array 不递归。
 */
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

/**
 * 取参数声明的期望类型：优先顶层 "type"；没有则从 oneOf/anyOf 联合里取第一个非 null
 * 分支的类型——FastMCP/Gradio 把 Optional[int] 等编成 oneOf:[null,integer]，顶层无 "type"，
 * 只认扁平 type 会整类漏转（server jsonschema 严格校验直接拒收字符串数字）。
 */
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

/** 单值转换：字符串→integer/number/boolean、数字|布尔→字符串；其余情形（含转不动）原样保留。 */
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
