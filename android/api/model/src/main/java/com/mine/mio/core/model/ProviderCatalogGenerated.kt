// AUTO-GENERATED FROM `docs/specs/provider_catalog.json` — DO NOT EDIT MANUALLY.
// Regenerate with: `python tools/codegen/generate_provider_catalog.py`
package com.mine.mio.core.model

import java.util.Locale

data class ProtocolMetaSpec(
    val type: ProviderType,
    val label: String,
    val defaultBaseUrl: String,
    val defaultPath: String,
    val defaultPresetId: String,
)

data class DialectPresetSpec(
    val id: String,
    val label: String,
    val description: String,
    val protocol: ProviderType,
    val patch: ProtocolDialectPatch,
)

data class ProviderTemplateSpec(
    val id: String,
    val label: String,
    val name: String,
    val type: ProviderType,
    val baseUrl: String,
    val path: String,
    val iconName: String,
    val presetId: String,
    val videoChannel: String? = null,
    val bootstrapSeed: Boolean = false,
)

data class BootstrapSeedSpec(
    val id: String,
    val name: String,
    val type: ProviderType,
    val templateId: String,
    val enabled: Boolean,
)

data class AdvisoryModelCapability(
    val matchedPattern: String?,
    val geminiGeneration: String?,
    val claudeThinkingClass: String?,
    val supportsInMemoryCacheRetention: Boolean,
    val recommendedPresetId: String,
)

private data class VideoModelRule(
    val exact: Set<String>,
    val prefixes: List<String>,
    val excludeContains: List<String>,
)

private data class GeminiFamilyRule(
    val prefix: String,
    val variants: Set<String>,
    val allowOptionalPreviewSuffix: Boolean,
)

private data class AdvisoryCapabilityRule(
    val isExact: Boolean,
    val pattern: String,
    val protocols: Set<ProviderType>,
    val geminiGeneration: String?,
    val claudeThinkingClass: String?,
    val supportsInMemoryCacheRetention: Boolean,
    val recommendedPresetId: String?,
)

object ProviderCatalogGenerated {
    const val SCHEMA_VERSION: Int = 1

    val protocolMeta: Map<ProviderType, ProtocolMetaSpec> = linkedMapOf(
        ProviderType.OpenAI to ProtocolMetaSpec(ProviderType.OpenAI, "OpenAI Chat Completions", "https://api.openai.com/v1", "/chat/completions", "openai_chat_default"),
        ProviderType.OpenAIResponses to ProtocolMetaSpec(ProviderType.OpenAIResponses, "OpenAI Responses", "https://api.openai.com/v1", "/responses", "openai_responses_default"),
        ProviderType.Google to ProtocolMetaSpec(ProviderType.Google, "Google Gemini", "https://generativelanguage.googleapis.com/v1beta", "/models", "gemini_generate_default"),
        ProviderType.GeminiInteractions to ProtocolMetaSpec(ProviderType.GeminiInteractions, "Google Gemini (Interactions)", "https://generativelanguage.googleapis.com/v1", "/interactions", "gemini_interactions_ga"),
        ProviderType.Claude to ProtocolMetaSpec(ProviderType.Claude, "Anthropic Claude", "https://api.anthropic.com/v1", "/messages", "claude_2023_06"),
    )

    val dialectPresets: List<DialectPresetSpec> = listOf(
        DialectPresetSpec("openai_chat_default", "OpenAI Chat 默认", "现代 OpenAI Chat Completions（max_completion_tokens + stream_options）", ProviderType.OpenAI, ProtocolDialectPatch(presetId = "openai_chat_default", maxTokensField = MaxTokensField.MaxCompletionTokens, systemRoleMode = SystemRoleMode.System, authStyle = AuthStyle.Bearer, sendStreamOptions = true, transport = StreamTransportKind.HttpSse)),
        DialectPresetSpec("openai_chat_legacy_compat", "OpenAI 兼容旧代理", "兼容不支持 stream_options 或推理参数的老旧 OpenAI 兼容网关", ProviderType.OpenAI, ProtocolDialectPatch(presetId = "openai_chat_legacy_compat", maxTokensField = MaxTokensField.MaxTokens, systemRoleMode = SystemRoleMode.System, authStyle = AuthStyle.Bearer, thinkingWireMode = ThinkingWireMode.Omit, sendStreamOptions = false, transport = StreamTransportKind.HttpSse)),
        DialectPresetSpec("openai_chat_modern", "OpenAI Chat 现代", "现代 OpenAI Chat（max_completion_tokens + developer + reasoning_effort）", ProviderType.OpenAI, ProtocolDialectPatch(presetId = "openai_chat_modern", maxTokensField = MaxTokensField.MaxCompletionTokens, systemRoleMode = SystemRoleMode.Developer, authStyle = AuthStyle.Bearer, thinkingWireMode = ThinkingWireMode.OpenAiEffort, sendStreamOptions = true, transport = StreamTransportKind.HttpSse)),
        DialectPresetSpec("deepseek_chat", "DeepSeek Chat", "DeepSeek Chat/Reasoner（max_completion_tokens + 透传 reasoning_content）", ProviderType.OpenAI, ProtocolDialectPatch(presetId = "deepseek_chat", maxTokensField = MaxTokensField.MaxCompletionTokens, systemRoleMode = SystemRoleMode.System, authStyle = AuthStyle.Bearer, thinkingWireMode = ThinkingWireMode.DeepSeekReasoningContent, sendStreamOptions = true, transport = StreamTransportKind.HttpSse)),
        DialectPresetSpec("openai_responses_default", "OpenAI Responses 默认", "OpenAI Responses API（max_output_tokens + developer + 加密推理回传）", ProviderType.OpenAIResponses, ProtocolDialectPatch(presetId = "openai_responses_default", maxTokensField = MaxTokensField.MaxOutputTokens, systemRoleMode = SystemRoleMode.Developer, authStyle = AuthStyle.Bearer, thinkingWireMode = ThinkingWireMode.OpenAiEffort, includeEncryptedReasoning = true, promptCacheRetention = PromptCacheRetention.Default, truncationMode = TruncationMode.Disabled, serverStateMode = ServerStateMode.Stateless, supportsServerState = true, serverStateMaxAgeDays = 29, transport = StreamTransportKind.HttpSse)),
        DialectPresetSpec("gemini_generate_default", "Gemini GenerateContent 默认", "Google Gemini v1beta generateContent（x-goog-api-key + system_instruction）", ProviderType.Google, ProtocolDialectPatch(presetId = "gemini_generate_default", maxTokensField = MaxTokensField.MaxOutputTokens, systemRoleMode = SystemRoleMode.SystemInstruction, authStyle = AuthStyle.GoogApiKey, thinkingWireMode = ThinkingWireMode.Omit, thinkingSummaries = ThinkingSummariesMode.Auto, transport = StreamTransportKind.HttpSse)),
        DialectPresetSpec("gemini_interactions_ga", "Gemini Interactions GA", "Google Gemini v1 Interactions GA（可续传 SSE + system_input）", ProviderType.GeminiInteractions, ProtocolDialectPatch(presetId = "gemini_interactions_ga", maxTokensField = MaxTokensField.MaxOutputTokens, systemRoleMode = SystemRoleMode.InteractionsSystemInput, authStyle = AuthStyle.GoogApiKey, thinkingWireMode = ThinkingWireMode.Omit, thinkingSummaries = ThinkingSummariesMode.Auto, serverStateMode = ServerStateMode.Stateless, supportsServerState = true, serverStateMaxAgeDays = 6, transport = StreamTransportKind.HttpSseResumable)),
        DialectPresetSpec("gemini_interactions_beta", "Gemini Interactions Beta", "Google Gemini v1beta Interactions 预览方言（system_instruction）", ProviderType.GeminiInteractions, ProtocolDialectPatch(presetId = "gemini_interactions_beta", maxTokensField = MaxTokensField.MaxOutputTokens, systemRoleMode = SystemRoleMode.SystemInstruction, authStyle = AuthStyle.GoogApiKey, thinkingWireMode = ThinkingWireMode.Omit, thinkingSummaries = ThinkingSummariesMode.Auto, serverStateMode = ServerStateMode.Stateless, supportsServerState = true, serverStateMaxAgeDays = 6, transport = StreamTransportKind.HttpSseResumable)),
        DialectPresetSpec("claude_2023_06", "Claude 2023-06-01", "Anthropic Messages 经典 2023-06-01 协议与 5m 缓存", ProviderType.Claude, ProtocolDialectPatch(presetId = "claude_2023_06", maxTokensField = MaxTokensField.MaxTokens, systemRoleMode = SystemRoleMode.TopLevelSystem, authStyle = AuthStyle.XApiKey, promptCacheTtl = PromptCacheTtl.Ephemeral5m, promptCacheBlockFallback = false, anthropicVersion = "2023-06-01", strictClaude202610 = false, claudeWebSearchVersion = ClaudeWebSearchVersion.WebSearch20250305, transport = StreamTransportKind.HttpSse)),
        DialectPresetSpec("claude_2026_10", "Claude 2026-10-21", "Anthropic Messages 2026-10-21 严格模式（Adaptive 思考 + web_search_20260318）", ProviderType.Claude, ProtocolDialectPatch(presetId = "claude_2026_10", maxTokensField = MaxTokensField.MaxTokens, systemRoleMode = SystemRoleMode.TopLevelSystem, authStyle = AuthStyle.XApiKey, thinkingWireMode = ThinkingWireMode.Adaptive(ThinkingDisplayMode.Summarized), promptCacheTtl = PromptCacheTtl.Ephemeral5m, promptCacheBlockFallback = false, anthropicVersion = "2026-10-21", strictClaude202610 = true, claudeWebSearchVersion = ClaudeWebSearchVersion.WebSearch20260318, transport = StreamTransportKind.HttpSse)),
        DialectPresetSpec("claude_bedrock_proxy", "Claude Bedrock / 代理兼容", "面向 Bedrock 与转发代理启用块级 cache_control 回退", ProviderType.Claude, ProtocolDialectPatch(presetId = "claude_bedrock_proxy", maxTokensField = MaxTokensField.MaxTokens, systemRoleMode = SystemRoleMode.TopLevelSystem, authStyle = AuthStyle.XApiKey, promptCacheTtl = PromptCacheTtl.Ephemeral5m, promptCacheBlockFallback = true, anthropicVersion = "2023-06-01", strictClaude202610 = false, claudeWebSearchVersion = ClaudeWebSearchVersion.WebSearch20250305, transport = StreamTransportKind.HttpSse)),
    )
    val dialectPresetsById: Map<String, DialectPresetSpec> = dialectPresets.associateBy { it.id }

    val providerTemplates: List<ProviderTemplateSpec> = listOf(
        ProviderTemplateSpec("dashscope", "阿里云百炼", "阿里云百炼", ProviderType.OpenAI, "https://dashscope.aliyuncs.com/compatible-mode/v1", "", "alibabacloud", "openai_chat_default", "dashscope", false),
        ProviderTemplateSpec("volcengine", "火山方舟", "火山方舟", ProviderType.OpenAI, "https://ark.cn-beijing.volces.com/api/v3", "", "doubao", "openai_chat_default", "ark", false),
        ProviderTemplateSpec("deepseek", "DeepSeek", "DeepSeek", ProviderType.OpenAI, "https://api.deepseek.com", "", "deepseek", "deepseek_chat", null, true),
        ProviderTemplateSpec("openai_chat", "OpenAI Chat", "OpenAI", ProviderType.OpenAI, "https://api.openai.com/v1", "", "openai", "openai_chat_modern", null, true),
        ProviderTemplateSpec("openai_responses", "OpenAI Responses", "OpenAI Responses", ProviderType.OpenAIResponses, "https://api.openai.com/v1", "", "openai", "openai_responses_default", null, false),
        ProviderTemplateSpec("google", "Gemini", "Google Gemini", ProviderType.Google, "https://generativelanguage.googleapis.com/v1beta", "", "gemini", "gemini_generate_default", null, true),
        ProviderTemplateSpec("gemini_interactions", "Gemini Interactions", "Google Gemini Interactions", ProviderType.GeminiInteractions, "https://generativelanguage.googleapis.com/v1", "", "gemini", "gemini_interactions_ga", null, false),
        ProviderTemplateSpec("claude", "Anthropic", "Anthropic Claude", ProviderType.Claude, "https://api.anthropic.com/v1", "", "anthropic", "claude_2023_06", null, true),
        ProviderTemplateSpec("claude_2026_10", "Claude 2026-10", "Anthropic Claude (2026-10)", ProviderType.Claude, "https://api.anthropic.com/v1", "", "anthropic", "claude_2026_10", null, false),
    )
    val providerTemplatesById: Map<String, ProviderTemplateSpec> = providerTemplates.associateBy { it.id }

    val bootstrapSeeds: List<BootstrapSeedSpec> = listOf(
        BootstrapSeedSpec("p2", "Claude", ProviderType.Claude, "claude", true),
        BootstrapSeedSpec("p1", "OpenAI", ProviderType.OpenAI, "openai_chat", true),
        BootstrapSeedSpec("p3", "Gemini", ProviderType.Google, "google", false),
        BootstrapSeedSpec("p4", "DeepSeek", ProviderType.OpenAI, "deepseek", true),
    )

    val dashScopeTitle: String = "阿里云"
    val dashScopeBaseUrl: String = "https://dashscope.aliyuncs.com/compatible-mode/v1"
    val dashScopeChatCompletionsPath: String = "/compatible-mode/v1/chat/completions"
    val dashScopeHosts: Set<String> = setOf("dashscope.aliyuncs.com", "dashscope-intl.aliyuncs.com", "dashscope-us.aliyuncs.com", "cn-hongkong.dashscope.aliyuncs.com")
    val dashScopeWorkspaceHostSuffixes: List<String> = listOf(".cn-beijing.maas.aliyuncs.com", ".cn-hongkong.maas.aliyuncs.com", ".ap-southeast-1.maas.aliyuncs.com", ".us-east-1.maas.aliyuncs.com", ".ap-northeast-1.maas.aliyuncs.com")
    val arkTitle: String = "火山方舟"
    val arkBaseUrl: String = "https://ark.cn-beijing.volces.com/api/v3"
    val arkChatCompletionsPath: String = "/api/v3/chat/completions"
    val arkHosts: Set<String> = setOf("ark.cn-beijing.volces.com")
    val openAiVideoExcludedHosts: Set<String> = setOf("api.openai.com")

    private val videoRules: Map<String, VideoModelRule> = mapOf(
        "dashscope" to VideoModelRule(setOf("qwen3.8-max", "qwen3-vl-plus"), listOf("qwen-vl-", "qwen2.5-vl-", "qwen3-vl-"), emptyList()),
        "ark" to VideoModelRule(setOf("doubao-seed-2-1-pro-260915"), emptyList(), emptyList()),
        "gemini" to VideoModelRule(setOf("gemini-3.8-flash", "gemini-2.5-flash", "gemini-2.5-pro"), listOf("gemini-1.5-", "gemini-2.", "gemini-3.", "gemini-3-", "gemini-4.", "gemini-4-"), listOf("-image", "embedding", "imagen")),
    )

    private val openAiSearchExact: Set<String> = setOf("o3", "o3-pro")
    private val openAiSearchExcludeExact: Set<String> = setOf("gpt-5-nano")
    private val openAiSearchCodenamePrefixes: List<String> = listOf("gpt-5.6-", "gpt-6-", "gpt-6.1-")
    private val openAiSearchCodenames: Set<String> = setOf("astra", "sol", "terra", "luna")
    private val openAiSearchVersionedPrefix: String = "gpt-"
    private val openAiSearchExactVersions: Set<String> = setOf("4.1", "5")
    private val openAiSearchMinorPrefixes: List<String> = listOf("5.")
    private val openAiSearchTierSuffixes: List<String> = listOf("-mini", "-nano", "-pro")
    private val geminiStripPrefix: String = "models/"
    private val geminiSearchFixedFamilies: List<GeminiFamilyRule> = listOf(
        GeminiFamilyRule("gemini-2.5-", setOf("pro", "flash", "flash-lite"), false),
        GeminiFamilyRule("gemini-4-", setOf("carbon", "argon", "hydrogen"), false),
    )
    private val geminiSearchMinorFamilies: List<GeminiFamilyRule> = listOf(
        GeminiFamilyRule("gemini-3", setOf("pro", "flash", "flash-lite"), true),
    )
    private val geminiSearchAllowsToolsPrefixes: List<String> = listOf("gemini-3.", "gemini-3-", "gemini-4.", "gemini-4-")
    private val claudeSearchExact: Set<String> = setOf("claude-3-7-sonnet", "claude-3-5-haiku")
    private val claudeSearchFamilyPrefix: String = "claude-"
    private val claudeSearchFamilies: List<String> = listOf("opus-", "sonnet-", "haiku-")
    private val claudeSearchMajorVersions: List<String> = listOf("4", "5")
    private val embedAsymHostContains: List<String> = listOf("nvidia.com")
    private val embedAsymModelPrefixes: List<String> = listOf("nvidia/")
    private val embedAsymModelContains: List<String> = listOf("nv-embed", "nemotron")

    private val advisoryCapabilityRules: List<AdvisoryCapabilityRule> = listOf(
        AdvisoryCapabilityRule(true, "gpt-5-nano", setOf(ProviderType.OpenAIResponses), null, null, true, "openai_responses_default"),
        AdvisoryCapabilityRule(false, "gpt-5", setOf(ProviderType.OpenAI), null, null, true, "openai_chat_modern"),
        AdvisoryCapabilityRule(false, "gpt-5", setOf(ProviderType.OpenAIResponses), null, null, true, "openai_responses_default"),
        AdvisoryCapabilityRule(false, "gpt-5.5", setOf(ProviderType.OpenAI), null, null, false, "openai_chat_modern"),
        AdvisoryCapabilityRule(false, "gpt-5.5", setOf(ProviderType.OpenAIResponses), null, null, false, "openai_responses_default"),
        AdvisoryCapabilityRule(false, "gpt-5.6", setOf(ProviderType.OpenAI), null, null, false, "openai_chat_modern"),
        AdvisoryCapabilityRule(false, "gpt-5.6", setOf(ProviderType.OpenAIResponses), null, null, false, "openai_responses_default"),
        AdvisoryCapabilityRule(false, "gpt-6", setOf(ProviderType.OpenAI), null, null, false, "openai_chat_modern"),
        AdvisoryCapabilityRule(false, "gpt-6", setOf(ProviderType.OpenAIResponses), null, null, false, "openai_responses_default"),
        AdvisoryCapabilityRule(false, "o3", setOf(ProviderType.OpenAI), null, null, true, "openai_chat_modern"),
        AdvisoryCapabilityRule(false, "o3", setOf(ProviderType.OpenAIResponses), null, null, true, "openai_responses_default"),
        AdvisoryCapabilityRule(false, "o4-mini", setOf(ProviderType.OpenAI), null, null, true, "openai_chat_modern"),
        AdvisoryCapabilityRule(false, "o4-mini", setOf(ProviderType.OpenAIResponses), null, null, true, "openai_responses_default"),
        AdvisoryCapabilityRule(false, "deepseek-reasoner", setOf(ProviderType.OpenAI), null, null, false, "deepseek_chat"),
        AdvisoryCapabilityRule(false, "deepseek-chat", setOf(ProviderType.OpenAI), null, null, false, "deepseek_chat"),
        AdvisoryCapabilityRule(false, "gemini-2.5", setOf(ProviderType.Google, ProviderType.GeminiInteractions), "2.5", null, false, null),
        AdvisoryCapabilityRule(false, "gemini-3", setOf(ProviderType.Google, ProviderType.GeminiInteractions), "3+", null, false, null),
        AdvisoryCapabilityRule(false, "gemini-4", setOf(ProviderType.Google, ProviderType.GeminiInteractions), "3+", null, false, null),
        AdvisoryCapabilityRule(false, "claude-3-7", setOf(ProviderType.Claude), null, "legacy_budget_only", false, "claude_2023_06"),
        AdvisoryCapabilityRule(false, "claude-opus-4", setOf(ProviderType.Claude), null, "legacy_budget_only", false, "claude_2023_06"),
        AdvisoryCapabilityRule(false, "claude-sonnet-4", setOf(ProviderType.Claude), null, "legacy_budget_only", false, "claude_2023_06"),
        AdvisoryCapabilityRule(false, "claude-haiku-4-5", setOf(ProviderType.Claude), null, "legacy_budget_only", false, "claude_2023_06"),
        AdvisoryCapabilityRule(false, "claude-sonnet-4-5", setOf(ProviderType.Claude), null, "legacy_budget_only", false, "claude_2023_06"),
        AdvisoryCapabilityRule(false, "claude-opus-4-5", setOf(ProviderType.Claude), null, "legacy_budget_only", false, "claude_2023_06"),
        AdvisoryCapabilityRule(false, "claude-sonnet-4-6", setOf(ProviderType.Claude), null, "adaptive_and_budget", false, "claude_2023_06"),
        AdvisoryCapabilityRule(false, "claude-opus-4-6", setOf(ProviderType.Claude), null, "adaptive_and_budget", false, "claude_2023_06"),
        AdvisoryCapabilityRule(false, "claude-sonnet-4-7", setOf(ProviderType.Claude), null, "adaptive_only", false, "claude_2026_10"),
        AdvisoryCapabilityRule(false, "claude-opus-4-7", setOf(ProviderType.Claude), null, "adaptive_only", false, "claude_2026_10"),
        AdvisoryCapabilityRule(false, "claude-5", setOf(ProviderType.Claude), null, "adaptive_only", false, "claude_2026_10"),
        AdvisoryCapabilityRule(false, "claude-sonnet-5", setOf(ProviderType.Claude), null, "adaptive_only", false, "claude_2026_10"),
        AdvisoryCapabilityRule(false, "claude-opus-5", setOf(ProviderType.Claude), null, "adaptive_only", false, "claude_2026_10"),
        AdvisoryCapabilityRule(false, "claude-haiku-5", setOf(ProviderType.Claude), null, "adaptive_only", false, "claude_2026_10"),
    )

    fun protocolMeta(type: ProviderType): ProtocolMetaSpec = protocolMeta.getValue(type)

    fun dialectPresetPatch(presetId: String): ProtocolDialectPatch? = dialectPresetsById[presetId]?.patch

    fun bootstrapSeedProviders(): List<Provider> = bootstrapSeeds.map { seed ->
        val tpl = providerTemplatesById.getValue(seed.templateId)
        val meta = protocolMeta(seed.type)
        Provider(
            id = seed.id,
            name = seed.name,
            type = seed.type,
            baseUrl = tpl.baseUrl,
            path = meta.defaultPath,
            enabled = seed.enabled,
        )
    }

    fun isDashScopeHost(host: String): Boolean = host.lowercase(Locale.ROOT) in dashScopeHosts

    fun isDashScopeWorkspaceHost(host: String): Boolean {
        val lower = host.lowercase(Locale.ROOT)
        return dashScopeWorkspaceHostSuffixes.any { suffix ->
            if (!lower.endsWith(suffix)) return@any false
            val prefix = lower.removeSuffix(suffix)
            prefix.isNotEmpty() && isAsciiLowerAlnum(prefix[0]) && prefix.all { isAsciiLowerAlnum(it) || it == '-' }
        }
    }

    fun isArkHost(host: String): Boolean = host.lowercase(Locale.ROOT) in arkHosts

    fun isOpenAiVideoExcludedHost(host: String): Boolean = host.lowercase(Locale.ROOT) in openAiVideoExcludedHosts

    fun matchesVideoModel(channel: String, modelWireId: String): Boolean {
        val key = channel.lowercase(Locale.ROOT)
        val rule = videoRules[key] ?: return false
        val trimmedLower = modelWireId.trim().lowercase(Locale.ROOT)
        val lower = if (key == "gemini") trimmedLower.removePrefix(geminiStripPrefix) else trimmedLower
        if (lower.isEmpty() || rule.excludeContains.any { it in lower }) return false
        return lower in rule.exact || rule.prefixes.any { lower.startsWith(it) }
    }

    fun matchesNativeSearchModel(type: ProviderType, modelWireId: String): Boolean {
        val cleanId = modelWireId.removePrefix(geminiStripPrefix)
        return when (type) {
            ProviderType.OpenAIResponses -> cleanId !in openAiSearchExcludeExact && isOpenAiSearchModel(cleanId)
            ProviderType.Google, ProviderType.GeminiInteractions -> isGeminiSearchModel(cleanId)
            ProviderType.Claude -> isClaudeSearchModel(cleanId)
            ProviderType.OpenAI -> false
        }
    }

    fun geminiSearchAllowsTools(modelWireId: String): Boolean {
        val lower = modelWireId.removePrefix(geminiStripPrefix).lowercase(Locale.ROOT)
        return geminiSearchAllowsToolsPrefixes.any { lower.startsWith(it) }
    }

    fun lookupAdvisoryModelCapability(protocol: ProviderType, modelWireId: String): AdvisoryModelCapability {
        val norm = normalizeModelId(modelWireId)
        val defaultPreset = protocolMeta(protocol).defaultPresetId
        if (norm.isEmpty()) return AdvisoryModelCapability(null, null, null, false, defaultPreset)
        val exact = advisoryCapabilityRules.firstOrNull {
            it.isExact && protocol in it.protocols && it.pattern == norm
        }
        val matched = exact ?: advisoryCapabilityRules
            .filter { !it.isExact && protocol in it.protocols && matchesBoundaryPrefix(norm, it.pattern) }
            .maxByOrNull { it.pattern.length }
        if (matched == null) return AdvisoryModelCapability(null, null, null, false, defaultPreset)
        return AdvisoryModelCapability(
            matchedPattern = matched.pattern,
            geminiGeneration = matched.geminiGeneration,
            claudeThinkingClass = matched.claudeThinkingClass,
            supportsInMemoryCacheRetention = matched.supportsInMemoryCacheRetention,
            recommendedPresetId = matched.recommendedPresetId ?: defaultPreset,
        )
    }

    fun needsAsymmetricEmbeddingInputType(baseUrl: String, modelWireId: String): Boolean {
        val urlLower = baseUrl.lowercase(Locale.ROOT)
        val modelLower = modelWireId.lowercase(Locale.ROOT)
        return embedAsymHostContains.any { it in urlLower } ||
            embedAsymModelPrefixes.any { modelLower.startsWith(it) } ||
            embedAsymModelContains.any { it in modelLower }
    }

    private fun isAsciiLowerAlnum(ch: Char): Boolean = (ch in 'a'..'z') || (ch in '0'..'9')

    private fun isAsciiDigits(s: String): Boolean = s.isNotEmpty() && s.all { it in '0'..'9' }

    private fun normalizeModelId(raw: String): String {
        val lower = raw.trim().lowercase(Locale.ROOT)
        return lower.removePrefix(geminiStripPrefix)
    }

    private fun matchesBoundaryPrefix(model: String, prefix: String): Boolean {
        if (!model.startsWith(prefix)) return false
        if (model.length == prefix.length) return true
        return model[prefix.length] in charArrayOf('-', '.', '_', '/', ':')
    }

    private fun stripIsoDateSuffix(s: String): String {
        val n = s.length
        val ok = n > 11 && s[n - 11] == '-' && s.substring(n - 10, n - 8) == "20" &&
            isAsciiDigits(s.substring(n - 8, n - 6)) && s[n - 6] == '-' &&
            isAsciiDigits(s.substring(n - 5, n - 3)) && s[n - 3] == '-' &&
            isAsciiDigits(s.substring(n - 2))
        return if (ok) s.substring(0, n - 11) else s
    }

    private fun stripClaudeVersionSuffix(s: String): String {
        if (s.endsWith("-latest")) return s.removeSuffix("-latest")
        val n = s.length
        val ok = n > 9 && s[n - 9] == '-' && s.substring(n - 8, n - 6) == "20" && isAsciiDigits(s.substring(n - 6))
        return if (ok) s.substring(0, n - 9) else s
    }

    private fun stripGeminiPreviewDateSuffix(s: String): String {
        val n = s.length
        val ok = n > 14 && s.substring(n - 14, n - 5) == "-preview-" &&
            isAsciiDigits(s.substring(n - 5, n - 3)) && s[n - 3] == '-' && isAsciiDigits(s.substring(n - 2))
        return if (ok) s.substring(0, n - 14) else s
    }

    private fun isOpenAiSearchModel(id: String): Boolean {
        val base = stripIsoDateSuffix(id)
        if (base in openAiSearchExact) return true
        if (!base.startsWith(openAiSearchVersionedPrefix)) return false
        if (openAiSearchCodenamePrefixes.any { p -> base.startsWith(p) && base.removePrefix(p) in openAiSearchCodenames }) {
            return true
        }
        val rest = base.removePrefix(openAiSearchVersionedPrefix)
        val tier = openAiSearchTierSuffixes.firstOrNull { rest.endsWith(it) }
        val ver = if (tier != null) rest.removeSuffix(tier) else rest
        return ver in openAiSearchExactVersions ||
            openAiSearchMinorPrefixes.any { p -> ver.startsWith(p) && isAsciiDigits(ver.removePrefix(p)) }
    }

    private fun isGeminiSearchModel(id: String): Boolean {
        val base = stripGeminiPreviewDateSuffix(id)
        for (fam in geminiSearchFixedFamilies) {
            if (!base.startsWith(fam.prefix)) continue
            val raw = base.removePrefix(fam.prefix)
            val variant = if (fam.allowOptionalPreviewSuffix) raw.removeSuffix("-preview") else raw
            if (variant in fam.variants) return true
        }
        for (fam in geminiSearchMinorFamilies) {
            if (!base.startsWith(fam.prefix)) continue
            val tail = extractMinorTail(base.removePrefix(fam.prefix)) ?: continue
            val variant = if (fam.allowOptionalPreviewSuffix) tail.removeSuffix("-preview") else tail
            if (variant in fam.variants) return true
        }
        return false
    }

    private fun extractMinorTail(afterMajor: String): String? {
        if (afterMajor.startsWith('-')) return afterMajor.substring(1)
        if (!afterMajor.startsWith('.')) return null
        val dashIdx = afterMajor.indexOf('-', startIndex = 1)
        if (dashIdx <= 1) return null
        val minor = afterMajor.substring(1, dashIdx)
        return if (isAsciiDigits(minor)) afterMajor.substring(dashIdx + 1) else null
    }

    private fun isClaudeSearchModel(id: String): Boolean {
        val base = stripClaudeVersionSuffix(id)
        if (base in claudeSearchExact) return true
        if (!base.startsWith(claudeSearchFamilyPrefix)) return false
        val rest = base.removePrefix(claudeSearchFamilyPrefix)
        val fam = claudeSearchFamilies.firstOrNull { rest.startsWith(it) } ?: return false
        val ver = rest.removePrefix(fam)
        return claudeSearchMajorVersions.any { major ->
            ver == major || (ver.startsWith("$major-") && isAsciiDigits(ver.removePrefix("$major-")))
        }
    }
}
