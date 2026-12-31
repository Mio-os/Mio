package com.mine.mio.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

private val patchJson = Json { encodeDefaults = true; ignoreUnknownKeys = true }

/** Class A 合法会话配置键白名单（1:1 对齐 Rust `mio-model::CLASS_A_SESSION_CONFIG_KEYS`）。 */
val ClassASessionConfigKeys: Set<String> = setOf(
    "localTools",
    "presetId",
    "regexEnabled",
    "regexGroupIds",
    "compressModelId",
    "compressPrecompactPercent",
    "compressTriggerPercent",
    "compressKeepPercent",
    "compressRatio",
    "knowledgeBaseId",
    "containerId",
    "workspaceId",
    "defaultAssistantId",
    "imageModelId",
    "advancedImageProfileId",
    "chatModelId",
    "workspaceContext",
    "workspaceBindingId",
    "workspaceCwd",
    "memoryAutoExtract",
    "memoryExtractModelId",
    "memoryExtractPresetId",
    "videoProfileId",
    "enabledHooks",
    "sandboxMode",
    "sandboxNetwork",
    "autoCheckpoints",
)

private val listKeys = setOf("localTools", "regexGroupIds", "enabledHooks")
private val boolKeys = setOf("regexEnabled", "workspaceContext", "memoryAutoExtract", "autoCheckpoints")
private val percentKeys = setOf("compressPrecompactPercent", "compressTriggerPercent", "compressKeepPercent")

/** 将 [SessionConfig] 转为标准 Class A 键值表（显式保留全部 27 键）。 */
fun SessionConfig.toClassAJsonObject(): JsonObject =
    patchJson.encodeToJsonElement(copy(regexGroupIds = regexGroupIds.distinct())).jsonObject

/** 计算 `this` 相对 [base] 发生变化的稀疏差异键集合（显式保留空数组 `[]`、空串 `""`、`false`）。 */
fun SessionConfig.diffAgainst(base: SessionConfig): JsonObject {
    val baseMap = base.toClassAJsonObject()
    val nextMap = this.toClassAJsonObject()
    val diff = linkedMapOf<String, JsonElement>()
    for ((k, v) in nextMap) {
        if (k in ClassASessionConfigKeys && baseMap[k] != v) {
            diff[k] = v
        }
    }
    return JsonObject(diff)
}

/** 将稀疏补丁叠加到当前 [SessionConfig]（`null` 表示不覆写，空数组/空串/`false` 均作为显式值覆盖）。 */
fun SessionConfig.applySparsePatch(patch: JsonObject?): SessionConfig {
    if (patch == null || patch.isEmpty()) return this
    val merged = toClassAJsonObject().toMutableMap()
    for ((k, v) in patch) {
        if (k !in ClassASessionConfigKeys || v is JsonNull) continue
        if (k == "workspaceId" && (v as? JsonPrimitive)?.content?.isBlank() == true) continue
        if (k == "presetId" && (v as? JsonPrimitive)?.takeIf { it.isString }?.content?.isBlank() == true) continue
        merged[k] = normalizeClassAValue(k, v)
    }
    return patchJson.decodeFromJsonElement(JsonObject(merged))
}

/** 严禁写入全局/工作区/会话配置的 Class B 凭据/安全底线键（1:1 对齐 Rust `CLASS_B_FORBIDDEN_CONFIG_KEYS`）。 */
val ClassBForbiddenConfigKeys: Set<String> = setOf(
    "apiKey",
    "baseUrl",
    "providerId",
    "token",
    "authToken",
    "secret",
)

/**
 * 严格校验并净化稀疏配置补丁（1:1 对齐 Rust `sanitize_session_config_patch` 4 态脏输入规则）。
 * - 未知键或 Class B 键（如 `apiKey` / `baseUrl`）抛出 [IllegalArgumentException]；
 * - `compressRatio == 0` 或越界整型抛出 [IllegalArgumentException]；
 * - `null` 原样保留（用于工作区默认清除覆写回归继承全局）。
 */
fun sanitizeSessionConfigPatch(
    raw: JsonObject,
    allowWorkspaceId: Boolean,
): JsonObject = sanitizeSessionConfigInternal(raw, allowWorkspaceId, rejectUnknown = true)

/**
 * 校验并净化既有会话/全局配置更新请求（1:1 对齐 Rust `sanitize_session_config_update`）：
 * - 始终拒收 Class B 凭据键与非法/越界 Class A 字段（如 `compressRatio == 0`）；
 * - 兼容历史客户端的无害未知扩展键予以静默过滤。
 */
fun sanitizeSessionConfigUpdate(raw: JsonObject): JsonObject =
    sanitizeSessionConfigInternal(raw, allowWorkspaceId = true, rejectUnknown = false)

private fun sanitizeSessionConfigInternal(
    raw: JsonObject,
    allowWorkspaceId: Boolean,
    rejectUnknown: Boolean,
): JsonObject {
    val out = linkedMapOf<String, JsonElement>()
    for ((k, v) in raw) {
        if (k in ClassBForbiddenConfigKeys) {
            throw IllegalArgumentException("配置不允许包含凭据或底层安全字段: '$k'")
        }
        if (k !in ClassASessionConfigKeys) {
            if (rejectUnknown) {
                throw IllegalArgumentException("不允许的配置字段: '$k'")
            }
            continue
        }
        if (k == "workspaceId" && !allowWorkspaceId) {
            throw IllegalArgumentException("工作区默认配置不允许修改 'workspaceId'")
        }
        if (v is JsonNull) {
            out[k] = JsonNull
            continue
        }
        out[k] = normalizeClassAValue(k, v)
    }
    return JsonObject(out)
}

private fun normalizeClassAValue(key: String, value: JsonElement): JsonElement = when (key) {
    in listKeys -> {
        val arr = value as? JsonArray ?: throw IllegalArgumentException("字段 '$key' 必须是字符串数组")
        val dedup = linkedSetOf<String>()
        for (el in arr) {
            val prim = el as? JsonPrimitive
            if (prim == null || !prim.isString) {
                throw IllegalArgumentException("字段 '$key' 的元素必须是字符串")
            }
            val clean = prim.content.trim()
            if (clean.isNotEmpty()) dedup += clean
        }
        JsonArray(dedup.map { JsonPrimitive(it) })
    }
    in boolKeys -> {
        val b = (value as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
            ?: throw IllegalArgumentException("字段 '$key' 必须是布尔值")
        JsonPrimitive(b)
    }
    "compressRatio" -> {
        val n = (value as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
            ?: throw IllegalArgumentException("字段 'compressRatio' 必须是正整数")
        if (n !in 1..100) throw IllegalArgumentException("字段 'compressRatio' 超出范围 (1..100): $n")
        JsonPrimitive(n)
    }
    in percentKeys -> {
        val n = (value as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
            ?: throw IllegalArgumentException("字段 '$key' 必须是整数")
        if (n !in 0..100) throw IllegalArgumentException("字段 '$key' 超出范围 (0..100): $n")
        JsonPrimitive(n)
    }
    "sandboxMode" -> {
        val prim = value as? JsonPrimitive
            ?: throw IllegalArgumentException("字段 'sandboxMode' 必须是 'off' 或 'strict'")
        val normalized = when {
            prim.isString -> when (prim.content.trim()) {
                "off" -> "off"
                "strict" -> "strict"
                else -> throw IllegalArgumentException("字段 'sandboxMode' 非法取值: '${prim.content}'")
            }
            prim.booleanOrNull != null -> if (prim.booleanOrNull == true) "strict" else "off"
            else -> throw IllegalArgumentException("字段 'sandboxMode' 必须是 'off' 或 'strict'")
        }
        JsonPrimitive(normalized)
    }
    "sandboxNetwork" -> {
        val prim = (value as? JsonPrimitive)?.takeIf { it.isString }
            ?: throw IllegalArgumentException("字段 'sandboxNetwork' 必须是 'inherit' 或 'deny'")
        when (prim.content.trim()) {
            "inherit" -> JsonPrimitive("inherit")
            "deny" -> JsonPrimitive("deny")
            else -> throw IllegalArgumentException("字段 'sandboxNetwork' 非法取值: '${prim.content}'")
        }
    }
    "presetId" -> {
        val prim = (value as? JsonPrimitive)?.takeIf { it.isString }
            ?: throw IllegalArgumentException("字段 'presetId' 必须是字符串")
        val trimmed = prim.content.trim()
        if (trimmed.isEmpty()) throw IllegalArgumentException("字段 'presetId' 不能为空")
        JsonPrimitive(trimmed)
    }
    else -> {
        val prim = (value as? JsonPrimitive)?.takeIf { it.isString }
            ?: throw IllegalArgumentException("字段 '$key' 必须是字符串")
        JsonPrimitive(prim.content)
    }
}
