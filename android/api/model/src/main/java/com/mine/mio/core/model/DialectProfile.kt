package com.mine.mio.core.model

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator

// 零泛型声明式协议方言（DialectProfile / ProtocolDialectPatch）与 4 级合并模型（1:1 对齐 Rust `mio-model/src/dialect.rs`）。

// 全协议默认可重试 HTTP 状态码集合（含 Anthropic / 上游过载 529）。
val DEFAULT_RETRYABLE_HTTP_STATUSES: List<Int> = listOf(408, 429, 500, 502, 503, 504, 529)

// 内置声明式方言 Preset 标识表（与 `builtinDialectPreset` 1:1 对齐）。
val BUILTIN_DIALECT_PRESET_IDS: List<String> = listOf(
    "openai_chat_default",
    "openai_chat_legacy_compat",
    "openai_chat_modern",
    "deepseek_chat",
    "openai_responses_default",
    "gemini_generate_default",
    "gemini_interactions_ga",
    "gemini_interactions_beta",
    "claude_2023_06",
    "claude_2026_10",
    "claude_bedrock_proxy",
)

// `ProtocolDialectPatch` 全部合法 camelCase 线缆键集合（与 Rust `KNOWN_DIALECT_PATCH_KEYS` 1:1 锁死）。
val KNOWN_DIALECT_PATCH_KEYS: Set<String> = linkedSetOf(
    "schemaVersion",
    "presetId",
    "maxTokensField",
    "systemRoleMode",
    "authStyle",
    "thinkingWireMode",
    "includeEncryptedReasoning",
    "thinkingSummaries",
    "thinkingBudgetTokens",
    "fallbackMaxTokens",
    "sendStreamOptions",
    "promptCacheTtl",
    "promptCacheBlockFallback",
    "promptCacheRetention",
    "promptCacheKey",
    "truncationMode",
    "serverStateMode",
    "supportsServerState",
    "serverStateMaxAgeDays",
    "reasoningSummary",
    "anthropicVersion",
    "strictClaude202610",
    "claudeWebSearchVersion",
    "enableServerCompaction",
    "enableUrlContext",
    "enableCodeExecution",
    "transport",
    "retryableHttpStatuses",
)

@Serializable
enum class MaxTokensField {
    @SerialName("max_tokens")
    MaxTokens,

    @SerialName("max_completion_tokens")
    MaxCompletionTokens,

    @SerialName("max_output_tokens")
    MaxOutputTokens,
}

@Serializable
enum class SystemRoleMode {
    @SerialName("system")
    System,

    @SerialName("developer")
    Developer,

    @SerialName("top_level_system")
    TopLevelSystem,

    @SerialName("system_instruction")
    SystemInstruction,

    @SerialName("interactions_system_input")
    InteractionsSystemInput,
}

@Serializable
enum class AuthStyle {
    @SerialName("bearer")
    Bearer,

    @SerialName("x_api_key")
    XApiKey,

    @SerialName("goog_api_key")
    GoogApiKey,
}

@Serializable
enum class ThinkingDisplayMode {
    @SerialName("summarized")
    Summarized,

    @SerialName("omitted")
    Omitted,
}

@Serializable
enum class ThinkingSummariesMode {
    @SerialName("auto")
    Auto,

    @SerialName("none")
    None,
}

@Serializable
enum class PromptCacheTtl {
    @SerialName("disabled")
    Disabled,

    @SerialName("ephemeral5m")
    Ephemeral5m,

    @SerialName("ephemeral1h")
    Ephemeral1h,
}

@Serializable
enum class PromptCacheRetention {
    @SerialName("default")
    Default,

    @SerialName("disabled")
    Disabled,

    @SerialName("in_memory")
    InMemory,

    @SerialName("24h")
    Extended24h,
}

@Serializable
enum class TruncationMode {
    @SerialName("disabled")
    Disabled,

    @SerialName("auto")
    Auto,
}

@Serializable
enum class ServerStateMode {
    @SerialName("stateless")
    Stateless,

    @SerialName("chained_if_eligible")
    ChainedIfEligible,
}

@Serializable
enum class ReasoningSummaryMode {
    @SerialName("omit")
    Omit,

    @SerialName("auto")
    Auto,

    @SerialName("concise")
    Concise,

    @SerialName("detailed")
    Detailed,
}

@Serializable
enum class ClaudeWebSearchVersion {
    @SerialName("web_search20250305")
    WebSearch20250305,

    @SerialName("web_search20260209")
    WebSearch20260209,

    @SerialName("web_search20260318")
    WebSearch20260318;

    // 返回 Anthropic 官方原生联网搜索工具 `type` 字符串。
    fun wireToolType(): String = when (this) {
        WebSearch20250305 -> "web_search_20250305"
        WebSearch20260209 -> "web_search_20260209"
        WebSearch20260318 -> "web_search_20260318"
    }
}

@Serializable
enum class StreamTransportKind {
    @SerialName("http_sse")
    HttpSse,

    @SerialName("http_sse_resumable")
    HttpSseResumable,

    @SerialName("web_socket")
    WebSocket,
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("mode")
sealed interface ThinkingWireMode {
    @Serializable
    @SerialName("omit")
    data object Omit : ThinkingWireMode

    @Serializable
    @SerialName("explicit_disabled")
    data object ExplicitDisabled : ThinkingWireMode

    @Serializable
    @SerialName("legacy_budget")
    data object LegacyBudget : ThinkingWireMode

    @Serializable
    @SerialName("adaptive")
    data class Adaptive(val display: ThinkingDisplayMode) : ThinkingWireMode

    @Serializable
    @SerialName("level")
    data object Level : ThinkingWireMode

    @Serializable
    @SerialName("open_ai_effort")
    data object OpenAiEffort : ThinkingWireMode

    @Serializable
    @SerialName("deep_seek_reasoning_content")
    data object DeepSeekReasoningContent : ThinkingWireMode
}

// 稀疏协议方言补丁（SQLite 落库与 Preset/Model 覆写共享；全可空无泛型，与 Rust `ProtocolDialectPatch` 1:1 键集对齐）。
@Serializable
data class ProtocolDialectPatch(
    val schemaVersion: Int? = null,
    val presetId: String? = null,
    val maxTokensField: MaxTokensField? = null,
    val systemRoleMode: SystemRoleMode? = null,
    val authStyle: AuthStyle? = null,
    val thinkingWireMode: ThinkingWireMode? = null,
    val includeEncryptedReasoning: Boolean? = null,
    val thinkingSummaries: ThinkingSummariesMode? = null,
    val thinkingBudgetTokens: Int? = null,
    val fallbackMaxTokens: Int? = null,
    val sendStreamOptions: Boolean? = null,
    val promptCacheTtl: PromptCacheTtl? = null,
    val promptCacheBlockFallback: Boolean? = null,
    val promptCacheRetention: PromptCacheRetention? = null,
    val promptCacheKey: String? = null,
    val truncationMode: TruncationMode? = null,
    val serverStateMode: ServerStateMode? = null,
    val supportsServerState: Boolean? = null,
    val serverStateMaxAgeDays: Int? = null,
    val reasoningSummary: ReasoningSummaryMode? = null,
    val anthropicVersion: String? = null,
    val strictClaude202610: Boolean? = null,
    val claudeWebSearchVersion: ClaudeWebSearchVersion? = null,
    val enableServerCompaction: Boolean? = null,
    val enableUrlContext: Boolean? = null,
    val enableCodeExecution: Boolean? = null,
    val transport: StreamTransportKind? = null,
    val retryableHttpStatuses: List<Int>? = null,
)

// 解析完成后的具体协议方言配置（4 级合并最终产物）。
@Serializable
data class DialectProfile(
    val schemaVersion: Int = 1,
    val presetId: String? = null,
    val maxTokensField: MaxTokensField = MaxTokensField.MaxTokens,
    val systemRoleMode: SystemRoleMode = SystemRoleMode.System,
    val authStyle: AuthStyle = AuthStyle.Bearer,
    val thinkingWireMode: ThinkingWireMode = ThinkingWireMode.Omit,
    val includeEncryptedReasoning: Boolean = false,
    val thinkingSummaries: ThinkingSummariesMode = ThinkingSummariesMode.None,
    val thinkingBudgetTokens: Int? = null,
    val fallbackMaxTokens: Int? = null,
    val sendStreamOptions: Boolean = false,
    val promptCacheTtl: PromptCacheTtl = PromptCacheTtl.Disabled,
    val promptCacheBlockFallback: Boolean = false,
    val promptCacheRetention: PromptCacheRetention = PromptCacheRetention.Default,
    val promptCacheKey: String? = null,
    val truncationMode: TruncationMode = TruncationMode.Disabled,
    val serverStateMode: ServerStateMode = ServerStateMode.Stateless,
    val supportsServerState: Boolean = false,
    val serverStateMaxAgeDays: Int = 0,
    val reasoningSummary: ReasoningSummaryMode = ReasoningSummaryMode.Omit,
    val anthropicVersion: String? = null,
    val strictClaude202610: Boolean = false,
    val claudeWebSearchVersion: ClaudeWebSearchVersion = ClaudeWebSearchVersion.WebSearch20250305,
    val enableServerCompaction: Boolean = false,
    val enableUrlContext: Boolean = false,
    val enableCodeExecution: Boolean = false,
    val transport: StreamTransportKind = StreamTransportKind.HttpSse,
    val retryableHttpStatuses: List<Int> = DEFAULT_RETRYABLE_HTTP_STATUSES,
) {
    // 叠加稀疏补丁：若 `patch.presetId` 命中内置 Preset，先展开 Preset 基底再叠加显式字段，显式覆写恒胜出。
    fun applyPatch(patch: ProtocolDialectPatch): DialectProfile {
        val afterPreset = patch.presetId
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let(::builtinDialectPreset)
            ?.let(::applyPatchFields)
            ?: this
        return afterPreset.applyPatchFields(patch)
    }

    private fun applyPatchFields(patch: ProtocolDialectPatch): DialectProfile {
        val nextCacheKey = if (patch.promptCacheKey != null) {
            patch.promptCacheKey.trim().ifEmpty { null }
        } else {
            promptCacheKey
        }
        val nextRetryable = patch.retryableHttpStatuses
            ?.filter { it in 100..599 }
            ?.takeIf { it.isNotEmpty() }
            ?: retryableHttpStatuses
        return copy(
            schemaVersion = patch.schemaVersion?.takeIf { it > 0 } ?: schemaVersion,
            presetId = patch.presetId?.trim()?.takeIf { it.isNotEmpty() } ?: presetId,
            maxTokensField = patch.maxTokensField ?: maxTokensField,
            systemRoleMode = patch.systemRoleMode ?: systemRoleMode,
            authStyle = patch.authStyle ?: authStyle,
            thinkingWireMode = patch.thinkingWireMode ?: thinkingWireMode,
            includeEncryptedReasoning = patch.includeEncryptedReasoning ?: includeEncryptedReasoning,
            thinkingSummaries = patch.thinkingSummaries ?: thinkingSummaries,
            thinkingBudgetTokens = patch.thinkingBudgetTokens?.takeIf { it > 0 } ?: thinkingBudgetTokens,
            fallbackMaxTokens = patch.fallbackMaxTokens?.takeIf { it > 0 } ?: fallbackMaxTokens,
            sendStreamOptions = patch.sendStreamOptions ?: sendStreamOptions,
            promptCacheTtl = patch.promptCacheTtl ?: promptCacheTtl,
            promptCacheBlockFallback = patch.promptCacheBlockFallback ?: promptCacheBlockFallback,
            promptCacheRetention = patch.promptCacheRetention ?: promptCacheRetention,
            promptCacheKey = nextCacheKey,
            truncationMode = patch.truncationMode ?: truncationMode,
            serverStateMode = patch.serverStateMode ?: serverStateMode,
            supportsServerState = patch.supportsServerState ?: supportsServerState,
            serverStateMaxAgeDays = patch.serverStateMaxAgeDays?.takeIf { it > 0 } ?: serverStateMaxAgeDays,
            reasoningSummary = patch.reasoningSummary ?: reasoningSummary,
            anthropicVersion = patch.anthropicVersion?.trim()?.takeIf { it.isNotEmpty() } ?: anthropicVersion,
            strictClaude202610 = patch.strictClaude202610 ?: strictClaude202610,
            claudeWebSearchVersion = patch.claudeWebSearchVersion ?: claudeWebSearchVersion,
            enableServerCompaction = patch.enableServerCompaction ?: enableServerCompaction,
            enableUrlContext = patch.enableUrlContext ?: enableUrlContext,
            enableCodeExecution = patch.enableCodeExecution ?: enableCodeExecution,
            transport = patch.transport ?: transport,
            retryableHttpStatuses = nextRetryable,
        )
    }

    companion object {
        // 返回指定原生协议的默认方言配置（4 级合并第 1 级基底）。
        fun defaultFor(type: ProviderType): DialectProfile {
            val base = DialectProfile()
            return when (type) {
                ProviderType.OpenAI -> base.copy(
                    maxTokensField = MaxTokensField.MaxCompletionTokens,
                    sendStreamOptions = true,
                )
                ProviderType.OpenAIResponses -> base.copy(
                    maxTokensField = MaxTokensField.MaxOutputTokens,
                    systemRoleMode = SystemRoleMode.Developer,
                    thinkingWireMode = ThinkingWireMode.OpenAiEffort,
                    includeEncryptedReasoning = true,
                    supportsServerState = true,
                    serverStateMaxAgeDays = 29,
                )
                ProviderType.Google -> base.copy(
                    maxTokensField = MaxTokensField.MaxOutputTokens,
                    systemRoleMode = SystemRoleMode.SystemInstruction,
                    authStyle = AuthStyle.GoogApiKey,
                    thinkingSummaries = ThinkingSummariesMode.Auto,
                )
                ProviderType.GeminiInteractions -> base.copy(
                    maxTokensField = MaxTokensField.MaxOutputTokens,
                    systemRoleMode = SystemRoleMode.InteractionsSystemInput,
                    authStyle = AuthStyle.GoogApiKey,
                    thinkingSummaries = ThinkingSummariesMode.Auto,
                    supportsServerState = true,
                    serverStateMaxAgeDays = 6,
                    transport = StreamTransportKind.HttpSseResumable,
                )
                ProviderType.Claude -> base.copy(
                    systemRoleMode = SystemRoleMode.TopLevelSystem,
                    authStyle = AuthStyle.XApiKey,
                    promptCacheTtl = PromptCacheTtl.Ephemeral5m,
                    anthropicVersion = "2023-06-01",
                )
            }
        }

        // 4 级方言合并：`defaultFor(provider.type) <- preset <- provider.protocolConfig <- model.capabilityConfig.dialect`。
        fun resolve(provider: Provider, modelCapabilityConfig: String = ""): DialectProfile {
            var profile = defaultFor(provider.type)
            val providerPatch = parseStoredDialectPatch(provider.protocolConfig)
            profile = profile.applyPatch(providerPatch)
            val modelPatch = parseModelDialectOverride(modelCapabilityConfig)
            if (modelPatch != null) {
                profile = profile.applyPatch(modelPatch)
            }
            return profile
        }
    }
}
