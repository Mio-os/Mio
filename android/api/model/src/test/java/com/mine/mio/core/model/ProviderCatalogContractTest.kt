package com.mine.mio.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 单源离线目录（ProviderCatalogGenerated）契约单测：
// 覆盖 Day-0 未知模型优雅降级、精确->最长边界前缀匹配、capabilityConfig 覆盖优先级、
// 视频/搜索/非对称嵌入规则与冷启动默认提供商种子 1:1 校验。
class ProviderCatalogContractTest {

    @Test
    fun `Day-0 unknown future models degrade safely to protocol defaults without crashing`() {
        val claude6 = ProviderCatalogGenerated.lookupAdvisoryModelCapability(
            ProviderType.Claude,
            "claude-6-opus",
        )
        assertNull(claude6.matchedPattern)
        assertNull(claude6.geminiGeneration)
        assertNull(claude6.claudeThinkingClass)
        assertFalse(claude6.supportsInMemoryCacheRetention)
        assertEquals("claude_2023_06", claude6.recommendedPresetId)

        val gpt7 = ProviderCatalogGenerated.lookupAdvisoryModelCapability(
            ProviderType.OpenAIResponses,
            "gpt-7-turbo",
        )
        assertNull(gpt7.matchedPattern)
        assertNull(gpt7.geminiGeneration)
        assertNull(gpt7.claudeThinkingClass)
        assertFalse(gpt7.supportsInMemoryCacheRetention)
        assertEquals("openai_responses_default", gpt7.recommendedPresetId)

        val gemini5 = ProviderCatalogGenerated.lookupAdvisoryModelCapability(
            ProviderType.GeminiInteractions,
            "gemini-5-pro",
        )
        assertNull(gemini5.matchedPattern)
        assertNull(gemini5.geminiGeneration)
        assertNull(gemini5.claudeThinkingClass)
        assertFalse(gemini5.supportsInMemoryCacheRetention)
        assertEquals("gemini_interactions_ga", gemini5.recommendedPresetId)

        val blank = ProviderCatalogGenerated.lookupAdvisoryModelCapability(ProviderType.OpenAI, "   ")
        assertNull(blank.matchedPattern)
        assertEquals("openai_chat_default", blank.recommendedPresetId)

        val localized = ProviderCatalogGenerated.lookupAdvisoryModelCapability(
            ProviderType.Claude,
            "未知中文模型-2029",
        )
        assertNull(localized.matchedPattern)
        assertEquals("claude_2023_06", localized.recommendedPresetId)
    }

    @Test
    fun `exact match and boundary-safe longest prefix beat shorter prefixes without false positives`() {
        val nano = ProviderCatalogGenerated.lookupAdvisoryModelCapability(
            ProviderType.OpenAIResponses,
            "gpt-5-nano",
        )
        assertEquals("gpt-5-nano", nano.matchedPattern)
        assertTrue(nano.supportsInMemoryCacheRetention)
        assertEquals("openai_responses_default", nano.recommendedPresetId)

        // gpt-5.5 最长前缀胜过 gpt-5（且关闭 in_memory 缓存保留）
        val gpt5 = ProviderCatalogGenerated.lookupAdvisoryModelCapability(
            ProviderType.OpenAIResponses,
            "gpt-5-2026-01-01",
        )
        assertEquals("gpt-5", gpt5.matchedPattern)
        assertTrue(gpt5.supportsInMemoryCacheRetention)

        val gpt55 = ProviderCatalogGenerated.lookupAdvisoryModelCapability(
            ProviderType.OpenAIResponses,
            "gpt-5.5-2026-06-01",
        )
        assertEquals("gpt-5.5", gpt55.matchedPattern)
        assertFalse(gpt55.supportsInMemoryCacheRetention)

        // 边界前缀安全：gemini-30-pro 不得误命中 gemini-3
        assertEquals(
            "2.5",
            ProviderCatalogGenerated.lookupAdvisoryModelCapability(
                ProviderType.Google,
                "models/gemini-2.5-flash",
            ).geminiGeneration,
        )
        assertEquals(
            "3+",
            ProviderCatalogGenerated.lookupAdvisoryModelCapability(
                ProviderType.Google,
                "gemini-3.8-flash",
            ).geminiGeneration,
        )
        assertNull(
            ProviderCatalogGenerated.lookupAdvisoryModelCapability(
                ProviderType.Google,
                "gemini-30-pro",
            ).geminiGeneration,
        )

        // Claude 思考分级阶梯
        assertEquals(
            "legacy_budget_only",
            ProviderCatalogGenerated.lookupAdvisoryModelCapability(
                ProviderType.Claude,
                "claude-sonnet-4-5-20260101",
            ).claudeThinkingClass,
        )
        assertEquals(
            "adaptive_and_budget",
            ProviderCatalogGenerated.lookupAdvisoryModelCapability(
                ProviderType.Claude,
                "claude-opus-4-6",
            ).claudeThinkingClass,
        )
        assertEquals(
            "adaptive_only",
            ProviderCatalogGenerated.lookupAdvisoryModelCapability(
                ProviderType.Claude,
                "claude-opus-4-7",
            ).claudeThinkingClass,
        )
        assertEquals(
            "claude_2026_10",
            ProviderCatalogGenerated.lookupAdvisoryModelCapability(
                ProviderType.Claude,
                "claude-5-opus",
            ).recommendedPresetId,
        )
    }

    @Test
    fun `model capabilityConfig dialect and chatVideoInput overrides always win over catalog defaults`() {
        // 1. Day-0 未知模型 claude-6-opus 在模型级 capabilityConfig.dialect 显式覆写时，严格胜过协议默认与提供商级设置
        val claudeProvider = Provider(
            id = "p-claude",
            name = "Claude",
            type = ProviderType.Claude,
            protocolConfig = """{"presetId":"claude_2023_06","fallbackMaxTokens":8192}""",
        )
        val claude6Model = ModelInfo(
            id = "m-claude-6",
            wireId = "claude-6-opus",
            name = "Claude 6 Opus",
            providerId = claudeProvider.id,
            capabilityConfig = """
                {
                    "dialect": {
                        "presetId": "claude_2026_10",
                        "fallbackMaxTokens": 32768,
                        "promptCacheTtl": "ephemeral1h"
                    }
                }
            """.trimIndent(),
        )
        val resolved = DialectProfile.resolve(claudeProvider, claude6Model.capabilityConfig)
        assertEquals("claude_2026_10", resolved.presetId)
        assertEquals("2026-10-21", resolved.anthropicVersion)
        assertTrue(resolved.strictClaude202610)
        assertEquals(ThinkingWireMode.Adaptive(ThinkingDisplayMode.Summarized), resolved.thinkingWireMode)
        assertEquals(32768, resolved.fallbackMaxTokens)
        assertEquals(PromptCacheTtl.Ephemeral1h, resolved.promptCacheTtl)

        // 2. 视频输入：模型 capabilityConfig 显式 Enabled 胜过目录 Auto=false（Day-0 未知模型）；
        //    显式 Disabled 胜过目录 Auto=true（官方已列视频模型）；但 api.openai.com 物理禁发仍优先拦截
        val dashScope = Provider(
            id = "p-ds",
            name = "阿里云百炼",
            type = ProviderType.OpenAI,
            baseUrl = ChatChannelPreset.DashScope.baseUrl,
        )
        val unknownModel = ModelInfo("m-day0", "qwen-future-day0", "Future", dashScope.id)
        assertNull(dashScope.resolveVideoInput(unknownModel))
        assertEquals(
            VideoInputFormat.ChatVideoUrl,
            dashScope.resolveVideoInput(unknownModel.withVideoInputMode(dashScope, VideoInputMode.Enabled)),
        )

        val knownVideoModel = ModelInfo("m-vl", "qwen3-vl-plus", "Qwen3 VL", dashScope.id)
        assertEquals(VideoInputFormat.ChatVideoUrl, dashScope.resolveVideoInput(knownVideoModel))
        assertNull(dashScope.resolveVideoInput(knownVideoModel.withVideoInputMode(dashScope, VideoInputMode.Disabled)))

        val openAiOfficial = Provider(id = "p-oai", name = "OpenAI", type = ProviderType.OpenAI)
        assertNull(
            openAiOfficial.resolveVideoInput(
                unknownModel.withVideoInputMode(openAiOfficial, VideoInputMode.Enabled),
            ),
        )
    }

    @Test
    fun `native search, asymmetric embedding, and bootstrap seed catalog helpers match positive and negative guards`() {
        val responses = Provider("p-resp", "OpenAI Responses", ProviderType.OpenAIResponses)
        val gemini = Provider("p-gem", "Google", ProviderType.Google)
        val geminiInteractions = Provider("p-gi", "Gemini GA", ProviderType.GeminiInteractions)
        val claude = Provider("p-cl", "Claude", ProviderType.Claude)

        // 正例
        assertEquals(NativeWebSearch.OPENAI, responses.nativeWebSearch("gpt-5"))
        assertEquals(NativeWebSearch.OPENAI, responses.nativeWebSearch("gpt-6.1-luna-2026-06-01"))
        assertEquals(NativeWebSearch.GEMINI, gemini.nativeWebSearch("models/gemini-2.5-flash-preview-04-17"))
        assertEquals(NativeWebSearch.GEMINI, geminiInteractions.nativeWebSearch("gemini-4-carbon"))
        assertEquals(NativeWebSearch.CLAUDE, claude.nativeWebSearch("claude-sonnet-4-5-20260101"))
        assertTrue(gemini.nativeWebSearchAllowsTools("gemini-3-flash-preview"))
        assertTrue(gemini.nativeWebSearchAllowsTools("gemini-4-hydrogen"))
        assertFalse(gemini.nativeWebSearchAllowsTools("gemini-2.5-flash"))

        // 反例：排除项、越界数字、Day-0 未知模型与非官方代理端点均返回 null
        assertNull(responses.nativeWebSearch("gpt-5-nano"))
        assertNull(responses.nativeWebSearch("gpt-7-turbo"))
        assertNull(responses.nativeWebSearch("gpt-500"))
        assertNull(gemini.nativeWebSearch("gemini-30-pro"))
        assertNull(gemini.nativeWebSearch("gemini-5-pro"))
        assertNull(gemini.nativeWebSearch("gemini-3-pro-image-preview"))
        assertNull(claude.nativeWebSearch("claude-6-opus"))
        assertNull(claude.nativeWebSearch("claude-sonnet-40"))
        assertNull(responses.copy(baseUrl = "https://proxy.example.com/v1").nativeWebSearch("gpt-5"))

        // 非对称嵌入规则（正反例）
        assertTrue(ProviderCatalogGenerated.needsAsymmetricEmbeddingInputType("https://integrate.api.nvidia.com/v1", "custom"))
        assertTrue(ProviderCatalogGenerated.needsAsymmetricEmbeddingInputType("https://api.example.com/v1", "nvidia/nv-embedqa-e5-v5"))
        assertTrue(ProviderCatalogGenerated.needsAsymmetricEmbeddingInputType("https://api.example.com/v1", "llama-nemotron-embed-1b"))
        assertFalse(ProviderCatalogGenerated.needsAsymmetricEmbeddingInputType("https://api.openai.com/v1", "text-embedding-3-large"))

        // 冷启动默认提供商种子 1:1 对齐
        val seeds = ProviderCatalogGenerated.bootstrapSeedProviders()
        assertEquals(listOf("p2", "p1", "p3", "p4"), seeds.map { it.id })
        assertEquals(listOf("Claude", "OpenAI", "Gemini", "DeepSeek"), seeds.map { it.name })
        assertEquals(listOf(true, true, false, true), seeds.map { it.enabled })
        assertEquals("https://api.deepseek.com", seeds[3].baseUrl)
        assertEquals(ProviderType.OpenAI.defaultPath, seeds[3].path)
        assertTrue(seeds.all { it.protocolConfig.isEmpty() })
    }
}
