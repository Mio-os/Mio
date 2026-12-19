package com.mine.mio.core.model

import com.mine.mio.core.model.log.MineLog
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

private const val DIALECT_LOG_TAG = "DialectProfile"

@OptIn(ExperimentalSerializationApi::class)
internal val dialectStrictJson = Json {
    ignoreUnknownKeys = false
    explicitNulls = false
    encodeDefaults = true
}

@OptIn(ExperimentalSerializationApi::class)
internal val dialectStoredJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
}

// 按标识返回内置方言 Preset（共 11 项，与 Rust `builtin_dialect_preset` 1:1 对齐）；未知标识返回 null。
fun builtinDialectPreset(presetId: String): ProtocolDialectPatch? = when (presetId) {
    "openai_chat_default" -> ProtocolDialectPatch(
        presetId = "openai_chat_default",
        maxTokensField = MaxTokensField.MaxTokens,
        systemRoleMode = SystemRoleMode.System,
        authStyle = AuthStyle.Bearer,
        sendStreamOptions = true,
        transport = StreamTransportKind.HttpSse,
    )
    "openai_chat_legacy_compat" -> ProtocolDialectPatch(
        presetId = "openai_chat_legacy_compat",
        maxTokensField = MaxTokensField.MaxTokens,
        systemRoleMode = SystemRoleMode.System,
        authStyle = AuthStyle.Bearer,
        thinkingWireMode = ThinkingWireMode.Omit,
        sendStreamOptions = false,
        transport = StreamTransportKind.HttpSse,
    )
    "openai_chat_modern" -> ProtocolDialectPatch(
        presetId = "openai_chat_modern",
        maxTokensField = MaxTokensField.MaxCompletionTokens,
        systemRoleMode = SystemRoleMode.Developer,
        authStyle = AuthStyle.Bearer,
        thinkingWireMode = ThinkingWireMode.OpenAiEffort,
        sendStreamOptions = true,
        transport = StreamTransportKind.HttpSse,
    )
    "deepseek_chat" -> ProtocolDialectPatch(
        presetId = "deepseek_chat",
        maxTokensField = MaxTokensField.MaxTokens,
        systemRoleMode = SystemRoleMode.System,
        authStyle = AuthStyle.Bearer,
        thinkingWireMode = ThinkingWireMode.DeepSeekReasoningContent,
        sendStreamOptions = true,
        transport = StreamTransportKind.HttpSse,
    )
    "openai_responses_default" -> ProtocolDialectPatch(
        presetId = "openai_responses_default",
        maxTokensField = MaxTokensField.MaxOutputTokens,
        systemRoleMode = SystemRoleMode.Developer,
        authStyle = AuthStyle.Bearer,
        thinkingWireMode = ThinkingWireMode.OpenAiEffort,
        includeEncryptedReasoning = true,
        promptCacheRetention = PromptCacheRetention.Default,
        truncationMode = TruncationMode.Disabled,
        serverStateMode = ServerStateMode.Stateless,
        supportsServerState = true,
        serverStateMaxAgeDays = 29,
        transport = StreamTransportKind.HttpSse,
    )
    "gemini_generate_default" -> ProtocolDialectPatch(
        presetId = "gemini_generate_default",
        maxTokensField = MaxTokensField.MaxOutputTokens,
        systemRoleMode = SystemRoleMode.SystemInstruction,
        authStyle = AuthStyle.GoogApiKey,
        thinkingWireMode = ThinkingWireMode.Omit,
        thinkingSummaries = ThinkingSummariesMode.Auto,
        transport = StreamTransportKind.HttpSse,
    )
    "gemini_interactions_ga" -> ProtocolDialectPatch(
        presetId = "gemini_interactions_ga",
        maxTokensField = MaxTokensField.MaxOutputTokens,
        systemRoleMode = SystemRoleMode.InteractionsSystemInput,
        authStyle = AuthStyle.GoogApiKey,
        thinkingWireMode = ThinkingWireMode.Omit,
        thinkingSummaries = ThinkingSummariesMode.Auto,
        serverStateMode = ServerStateMode.Stateless,
        supportsServerState = true,
        serverStateMaxAgeDays = 6,
        transport = StreamTransportKind.HttpSseResumable,
    )
    "gemini_interactions_beta" -> ProtocolDialectPatch(
        presetId = "gemini_interactions_beta",
        maxTokensField = MaxTokensField.MaxOutputTokens,
        systemRoleMode = SystemRoleMode.SystemInstruction,
        authStyle = AuthStyle.GoogApiKey,
        thinkingWireMode = ThinkingWireMode.Omit,
        thinkingSummaries = ThinkingSummariesMode.Auto,
        serverStateMode = ServerStateMode.Stateless,
        supportsServerState = true,
        serverStateMaxAgeDays = 6,
        transport = StreamTransportKind.HttpSseResumable,
    )
    "claude_2023_06" -> ProtocolDialectPatch(
        presetId = "claude_2023_06",
        maxTokensField = MaxTokensField.MaxTokens,
        systemRoleMode = SystemRoleMode.TopLevelSystem,
        authStyle = AuthStyle.XApiKey,
        promptCacheTtl = PromptCacheTtl.Ephemeral5m,
        promptCacheBlockFallback = false,
        anthropicVersion = "2023-06-01",
        strictClaude202610 = false,
        claudeWebSearchVersion = ClaudeWebSearchVersion.WebSearch20250305,
        transport = StreamTransportKind.HttpSse,
    )
    "claude_2026_10" -> ProtocolDialectPatch(
        presetId = "claude_2026_10",
        maxTokensField = MaxTokensField.MaxTokens,
        systemRoleMode = SystemRoleMode.TopLevelSystem,
        authStyle = AuthStyle.XApiKey,
        thinkingWireMode = ThinkingWireMode.Adaptive(ThinkingDisplayMode.Summarized),
        promptCacheTtl = PromptCacheTtl.Ephemeral5m,
        promptCacheBlockFallback = false,
        anthropicVersion = "2026-10-21",
        strictClaude202610 = true,
        claudeWebSearchVersion = ClaudeWebSearchVersion.WebSearch20260318,
        transport = StreamTransportKind.HttpSse,
    )
    "claude_bedrock_proxy" -> ProtocolDialectPatch(
        presetId = "claude_bedrock_proxy",
        maxTokensField = MaxTokensField.MaxTokens,
        systemRoleMode = SystemRoleMode.TopLevelSystem,
        authStyle = AuthStyle.XApiKey,
        promptCacheTtl = PromptCacheTtl.Ephemeral5m,
        promptCacheBlockFallback = true,
        anthropicVersion = "2023-06-01",
        strictClaude202610 = false,
        claudeWebSearchVersion = ClaudeWebSearchVersion.WebSearch20250305,
        transport = StreamTransportKind.HttpSse,
    )
    else -> null
}

private fun sanitizeStoredPatch(patch: ProtocolDialectPatch): ProtocolDialectPatch = patch.copy(
    schemaVersion = patch.schemaVersion?.takeIf { it > 0 },
    thinkingBudgetTokens = patch.thinkingBudgetTokens?.takeIf { it > 0 },
    fallbackMaxTokens = patch.fallbackMaxTokens?.takeIf { it > 0 },
    serverStateMaxAgeDays = patch.serverStateMaxAgeDays?.takeIf { it > 0 },
    retryableHttpStatuses = patch.retryableHttpStatuses
        ?.filter { it in 100..599 }
        ?.takeIf { it.isNotEmpty() },
)

private data class StoredDialectParseResult(
    val patch: ProtocolDialectPatch,
    val unknownKeys: List<String>,
    val skippedKnownKeys: List<String>,
)

private fun parseStoredDialectObject(obj: JsonObject): StoredDialectParseResult {
    val unknowns = obj.keys.filterNot { it in KNOWN_DIALECT_PATCH_KEYS }.sorted()
    val skippedKnown = mutableListOf<String>()
    val decoded = runCatching {
        dialectStoredJson.decodeFromJsonElement(ProtocolDialectPatch.serializer(), obj)
    }.getOrElse {
        val filtered = linkedMapOf<String, kotlinx.serialization.json.JsonElement>()
        for ((k, v) in obj) {
            if (k !in KNOWN_DIALECT_PATCH_KEYS) continue
            val single = JsonObject(mapOf(k to v))
            if (runCatching {
                    dialectStoredJson.decodeFromJsonElement(ProtocolDialectPatch.serializer(), single)
                }.isSuccess
            ) {
                filtered[k] = v
            } else {
                skippedKnown += k
            }
        }
        runCatching {
            dialectStoredJson.decodeFromJsonElement(
                ProtocolDialectPatch.serializer(),
                JsonObject(filtered),
            )
        }.getOrDefault(ProtocolDialectPatch())
    }
    return StoredDialectParseResult(
        patch = sanitizeStoredPatch(decoded),
        unknownKeys = unknowns,
        skippedKnownKeys = skippedKnown.sorted(),
    )
}

private fun logStoredDialectWarnings(result: StoredDialectParseResult) {
    for (key in result.unknownKeys) {
        MineLog.w(DIALECT_LOG_TAG, "protocol_config 存在未识别的未来字段，前向容错跳过: $key")
    }
    for (key in result.skippedKnownKeys) {
        MineLog.w(DIALECT_LOG_TAG, "protocol_config 已知字段 $key 值无法解析（可能来自更高版本枚举），已前向容错跳过")
    }
}

// 纯函数解析存储态 `protocol_config` JSON 并返回未识别的未来字段键列表（便于单测断言与观测）。
fun parseStoredDialectPatchWithUnknowns(raw: String): Pair<ProtocolDialectPatch, List<String>> {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed == "{}") return ProtocolDialectPatch() to emptyList()
    val obj = runCatching { dialectStoredJson.parseToJsonElement(trimmed) }.getOrNull() as? JsonObject
        ?: return ProtocolDialectPatch() to emptyList()
    val result = parseStoredDialectObject(obj)
    return result.patch to result.unknownKeys
}

// 前向容错解析存储态 `protocol_config` JSON：
// - 空白 / `{}` → 默认空补丁；
// - 未知未来字段或无法解析的已知字段高版本枚举值 → `MineLog.w` 记录并跳过；
// - 正整数字段出现 `<= 0` → 清洗为 `null`（绝不 clamp 为 1）。
fun parseStoredDialectPatch(raw: String): ProtocolDialectPatch {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed == "{}") return ProtocolDialectPatch()
    val parsed = runCatching { dialectStoredJson.parseToJsonElement(trimmed) }.getOrElse { err ->
        MineLog.w(DIALECT_LOG_TAG, "protocol_config JSON 解析失败，已前向容错回落为空补丁", err)
        return ProtocolDialectPatch()
    }
    val obj = parsed as? JsonObject ?: run {
        MineLog.w(DIALECT_LOG_TAG, "protocol_config 不是合法 JSON 对象，已前向容错回落为空补丁")
        return ProtocolDialectPatch()
    }
    val result = parseStoredDialectObject(obj)
    logStoredDialectWarnings(result)
    return result.patch
}

internal fun parseModelDialectOverride(modelCapabilityConfig: String): ProtocolDialectPatch? {
    val trimmed = modelCapabilityConfig.trim()
    if (trimmed.isEmpty() || trimmed == "{}") return null
    val parsed = runCatching { dialectStoredJson.parseToJsonElement(trimmed) }.getOrElse { err ->
        MineLog.w("DialectProfile", "capabilityConfig JSON 解析失败，已忽略模型级 dialect 覆盖: ${err.message}")
        return null
    }
    val root = parsed as? JsonObject ?: run {
        MineLog.w("DialectProfile", "capabilityConfig 不是合法 JSON 对象，已忽略模型级 dialect 覆盖")
        return null
    }
    val rawDialect = root["dialect"] ?: return null
    if (rawDialect is JsonNull) return null
    val dialectObj = rawDialect as? JsonObject ?: run {
        MineLog.w("DialectProfile", "capabilityConfig.dialect 不是 JSON 对象，已忽略模型级 dialect 覆盖")
        return null
    }
    val result = parseStoredDialectObject(dialectObj)
    logStoredDialectWarnings(result)
    return result.patch
}

// HTTP 写入边界严格校验（4 件套脏入参全防线）：
// 1. 省略字段或空白 → Success；
// 2. 显式 `null` → Success（解析为 null）；
// 3. 正整数字段传 `<= 0` 或 `""`、空白 `anthropicVersion`、未知 `presetId`、空或越界 `retryableHttpStatuses` → Failure；
// 4. 任意未定义字段或非 JSON 对象 → Failure。
fun validateStrictDialectPatchJson(raw: String): Result<ProtocolDialectPatch> {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return Result.success(ProtocolDialectPatch())

    val element = runCatching { dialectStrictJson.parseToJsonElement(trimmed) }.getOrElse { err ->
        return Result.failure(IllegalArgumentException("protocolConfig JSON 非法: ${err.message}", err))
    }
    if (element !is JsonObject) {
        return Result.failure(IllegalArgumentException("protocolConfig 必须为 JSON 对象"))
    }
    return validateStrictDialectObject(element)
}

// 校验模型 `capabilityConfig` 内的可选 `dialect` 子对象（HTTP 模型写入边界与 AppConfig 写路径共用）：
// - 空白或 `{}` → Success；
// - 省略 `dialect` 或显式 `"dialect": null` → Success；
// - 非法 JSON / 非对象根 / 非对象 `dialect` / 不满足严格方言契约 → Failure。
fun validateStrictModelCapabilityDialect(raw: String): Result<Unit> {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed == "{}") return Result.success(Unit)
    val element = runCatching { dialectStrictJson.parseToJsonElement(trimmed) }.getOrElse { err ->
        return Result.failure(IllegalArgumentException("capabilityConfig JSON 非法: ${err.message}", err))
    }
    if (element !is JsonObject) {
        return Result.failure(IllegalArgumentException("capabilityConfig 必须为 JSON 对象"))
    }
    val dialectElem = element["dialect"]
    if (dialectElem == null || dialectElem is JsonNull) return Result.success(Unit)
    if (dialectElem !is JsonObject) {
        return Result.failure(IllegalArgumentException("capabilityConfig.dialect 必须为 JSON 对象"))
    }
    return validateStrictDialectObject(dialectElem).map { Unit }
}

private fun validateStrictDialectObject(element: JsonObject): Result<ProtocolDialectPatch> {
    val patch = runCatching {
        dialectStrictJson.decodeFromJsonElement(ProtocolDialectPatch.serializer(), element)
    }.getOrElse { err ->
        return Result.failure(IllegalArgumentException("protocolConfig JSON 非法: ${err.message}", err))
    }

    val positiveInts = listOf(
        "schemaVersion" to patch.schemaVersion,
        "thinkingBudgetTokens" to patch.thinkingBudgetTokens,
        "fallbackMaxTokens" to patch.fallbackMaxTokens,
        "serverStateMaxAgeDays" to patch.serverStateMaxAgeDays,
    )
    for ((name, value) in positiveInts) {
        if (value != null && value <= 0) {
            return Result.failure(IllegalArgumentException("protocolConfig 字段 $name 必须为正整数（不能为 $value）"))
        }
    }

    val pid = patch.presetId
    if (pid != null && (pid.trim().isEmpty() || builtinDialectPreset(pid) == null)) {
        return Result.failure(IllegalArgumentException("protocolConfig 包含未知的 presetId: $pid"))
    }

    val anthropicVer = patch.anthropicVersion
    if (anthropicVer != null && anthropicVer.trim().isEmpty()) {
        return Result.failure(IllegalArgumentException("protocolConfig 字段 anthropicVersion 不能为空白字符串"))
    }

    val statuses = patch.retryableHttpStatuses
    if (statuses != null) {
        if (statuses.isEmpty()) {
            return Result.failure(IllegalArgumentException("protocolConfig 字段 retryableHttpStatuses 不能为空数组"))
        }
        val bad = statuses.firstOrNull { it !in 100..599 }
        if (bad != null) {
            return Result.failure(
                IllegalArgumentException("protocolConfig 字段 retryableHttpStatuses 包含非法 HTTP 状态码: $bad"),
            )
        }
    }

    return Result.success(patch)
}
