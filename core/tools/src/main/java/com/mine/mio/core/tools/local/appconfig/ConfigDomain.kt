package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ToolResultContent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 配置域支持的动作集合。 */
enum class ConfigOp { GET, CREATE, PATCH, DELETE }

/** 配置域单一字段元数据（同时驱动 config_schema 说明书、写前校验提示与 SerialDescriptor 防漂移门禁）。 */
data class FieldSpec(
    val name: String,
    val type: String,
    val doc: String,
    val requiredOnCreate: Boolean = false,
    val writableOnPatch: Boolean = true,
    val enumValues: List<String> = emptyList(),
    val refDomain: String? = null,
    val secret: Boolean = false,
    val effect: String? = null,
    // 对应的 Kotlin 领域模型属性名（用于 SerialDescriptor 防漂移校验；null 时由 snake_case 自动推算 camelCase）
    val modelProperty: String? = null,
) {
    fun renderLine(): String = buildString {
        append("· $name ($type)")
        if (requiredOnCreate) append(" [新建必填]")
        if (!writableOnPatch) append(" [创建后不可改]")
        if (secret) append(" [只写不读/脱敏]")
        if (enumValues.isNotEmpty()) append(" [枚举: ${enumValues.joinToString("|")}]")
        if (refDomain != null) append(" [引用域: $refDomain]")
        append(" — $doc")
        if (!effect.isNullOrBlank()) append("（生效: $effect）")
    }
}

/** 统一配置域处理器：一个域实现本接口并挂进 ConfigDomainRegistry，5 个元工具自动接管。 */
interface ConfigDomainHandler {
    val domain: String
    val label: String
    val summary: String
    val singleton: Boolean get() = false
    val parentLabel: String? get() = null
    val supportedOps: Set<ConfigOp>
    val fields: List<FieldSpec>
    val extraCreateKeys: Set<String> get() = emptySet()
    val extraPatchKeys: Set<String> get() = emptySet()
    val notes: List<String> get() = emptyList()
    val createExample: String? get() = null

    suspend fun get(args: JsonObject, call: ToolCallContext): ToolResultContent

    suspend fun create(args: JsonObject, call: ToolCallContext): ToolResultContent =
        unsupported("create")

    suspend fun patch(args: JsonObject, call: ToolCallContext): ToolResultContent =
        unsupported("patch")

    suspend fun delete(args: JsonObject, call: ToolCallContext): ToolResultContent =
        unsupported("delete")

    fun unsupported(op: String): ToolResultContent =
        ToolResultContent(
            "❌ 配置域 `$domain` 不支持 `$op`（支持：${supportedOps.joinToString(", ") { it.name.lowercase() }}）。",
            isError = true,
        )
}

/** 凭证脱敏与红线工具：任何密钥/认证头绝对禁止原样回显给模型。 */
internal object SecretMask {
    private val json = Json { ignoreUnknownKeys = true }

    fun maskValue(raw: String?): String {
        val v = raw?.trim().orEmpty()
        if (v.isEmpty()) return "未配置"
        if (v.length <= 4) return "已配置（****）"
        return "已配置（****${v.takeLast(4)}）"
    }

    fun maskHeadersJson(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return "（无）"
        val obj = runCatching { json.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
            ?: return "已配置（非对象 JSON，已脱敏）"
        if (obj.isEmpty()) return "（无）"
        return obj.entries.joinToString(", ") { (k, v) ->
            val plain = (v as? JsonPrimitive)?.content
            "$k=${maskValue(plain)}"
        }
    }
}

internal fun okResult(text: String): ToolResultContent = ToolResultContent(text)

internal fun errResult(text: String): ToolResultContent = ToolResultContent("❌ $text", isError = true)

internal fun ConfigDomainHandler.allowedFieldNames(forCreate: Boolean): Set<String> {
    val base = fields
        .filter { forCreate || it.writableOnPatch }
        .map { it.name }
    return (base + if (forCreate) extraCreateKeys else extraPatchKeys).toSet()
}

internal fun ConfigDomainHandler.validatePayloadKeys(
    payload: JsonObject,
    forCreate: Boolean,
): ToolResultContent? {
    val allowed = allowedFieldNames(forCreate)
    val unknown = payload.keys.filterNot { it in allowed }.sorted()
    if (unknown.isEmpty()) return null
    val legal = allowed.sorted().joinToString(", ")
    return errResult(
        "配置域 `$domain` 的 fields 包含未知或不支持的字段 [${unknown.joinToString(", ")}]。" +
            "合法字段：[$legal]。请先调用 config_schema(domain=\"$domain\") 核对字段后重试。",
    )
}

internal fun snakeToCamel(snake: String): String =
    snake.split('_').mapIndexed { idx, part ->
        if (idx == 0) part else part.replaceFirstChar { it.uppercaseChar() }
    }.joinToString("")
