package com.mine.mio.core.model

import com.mine.mio.core.model.log.MineLog
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// DialectProfile / ProtocolDialectPatch 1:1 契约单测（对齐 Rust `mio-model/src/dialect.rs`）：
// 覆盖键集一致、HTTP 4 件套严格校验、SQLite 前向容错+告警、精确线缆序列化、4 级合并优先级与全部 11 项 Preset。
class DialectProfileTest {

    private fun fullPatch(): ProtocolDialectPatch = ProtocolDialectPatch(
        schemaVersion = 1,
        presetId = "claude_2026_10",
        maxTokensField = MaxTokensField.MaxCompletionTokens,
        systemRoleMode = SystemRoleMode.Developer,
        authStyle = AuthStyle.Bearer,
        thinkingWireMode = ThinkingWireMode.Adaptive(ThinkingDisplayMode.Summarized),
        includeEncryptedReasoning = true,
        thinkingSummaries = ThinkingSummariesMode.Auto,
        thinkingBudgetTokens = 4096,
        fallbackMaxTokens = 16384,
        sendStreamOptions = true,
        promptCacheTtl = PromptCacheTtl.Ephemeral1h,
        promptCacheBlockFallback = true,
        promptCacheRetention = PromptCacheRetention.InMemory,
        promptCacheKey = "cache-key-1",
        truncationMode = TruncationMode.Auto,
        serverStateMode = ServerStateMode.ChainedIfEligible,
        supportsServerState = true,
        serverStateMaxAgeDays = 29,
        reasoningSummary = ReasoningSummaryMode.Concise,
        anthropicVersion = "2026-10-21",
        strictClaude202610 = true,
        claudeWebSearchVersion = ClaudeWebSearchVersion.WebSearch20260318,
        enableServerCompaction = true,
        enableUrlContext = true,
        enableCodeExecution = true,
        transport = StreamTransportKind.HttpSseResumable,
        retryableHttpStatuses = listOf(408, 429, 529),
    )

    @Test
    fun `key parity holds across ProtocolDialectPatch, DialectProfile, and KNOWN_DIALECT_PATCH_KEYS`() {
        val patch = fullPatch()
        val patchObj = dialectStrictJson.encodeToJsonElement(ProtocolDialectPatch.serializer(), patch).jsonObject
        val profile = DialectProfile.defaultFor(ProviderType.OpenAI).applyPatch(patch)
        val profileObj = dialectStrictJson.encodeToJsonElement(DialectProfile.serializer(), profile).jsonObject

        assertEquals(28, KNOWN_DIALECT_PATCH_KEYS.size)
        assertEquals(KNOWN_DIALECT_PATCH_KEYS, patchObj.keys)
        assertEquals(KNOWN_DIALECT_PATCH_KEYS, profileObj.keys)
    }

    @Test
    fun `strict HTTP validation enforces four-case dirty input rules`() {
        // Case 1: 空白与省略字段 -> Success
        assertEquals(ProtocolDialectPatch(), validateStrictDialectPatchJson("").getOrThrow())
        assertEquals(ProtocolDialectPatch(), validateStrictDialectPatchJson("   ").getOrThrow())
        assertEquals(ProtocolDialectPatch(), validateStrictDialectPatchJson("{}").getOrThrow())

        val valid = validateStrictDialectPatchJson(
            """{"presetId":"claude_2026_10","fallbackMaxTokens":8192,"retryableHttpStatuses":[408,429,529]}""",
        ).getOrThrow()
        assertEquals("claude_2026_10", valid.presetId)
        assertEquals(8192, valid.fallbackMaxTokens)
        assertEquals(listOf(408, 429, 529), valid.retryableHttpStatuses)

        // Case 2: 显式 null -> Success (解析为 null)
        val nullPatch = validateStrictDialectPatchJson(
            """{"schemaVersion":null,"presetId":null,"thinkingBudgetTokens":null,"fallbackMaxTokens":null,"serverStateMaxAgeDays":null,"anthropicVersion":null,"retryableHttpStatuses":null}""",
        ).getOrThrow()
        assertEquals(ProtocolDialectPatch(), nullPatch)

        // Case 3: 正整数字段传 0 / 负数 / "" -> Failure（绝不静默 clamp 为 1）
        val badInts = listOf(
            """{"schemaVersion":0}""",
            """{"schemaVersion":-1}""",
            """{"schemaVersion":""}""",
            """{"thinkingBudgetTokens":0}""",
            """{"thinkingBudgetTokens":""}""",
            """{"fallbackMaxTokens":0}""",
            """{"fallbackMaxTokens":""}""",
            """{"serverStateMaxAgeDays":0}""",
            """{"serverStateMaxAgeDays":""}""",
        )
        for (raw in badInts) {
            assertTrue(validateStrictDialectPatchJson(raw).isFailure, "expected rejection for $raw")
        }

        // Case 3b: 空白 anthropicVersion、未知/含空白 presetId、空或越界 retryableHttpStatuses、非对象根 -> Failure
        val badValues = listOf(
            """{"anthropicVersion":""}""",
            """{"anthropicVersion":"   "}""",
            """{"presetId":""}""",
            """{"presetId":"unknown_preset_2099"}""",
            """{"presetId":" openai_chat_default "}""",
            """{"retryableHttpStatuses":[]}""",
            """{"retryableHttpStatuses":[99]}""",
            """{"retryableHttpStatuses":[429,600]}""",
            "null",
            "[]",
        )
        for (raw in badValues) {
            assertTrue(validateStrictDialectPatchJson(raw).isFailure, "expected rejection for $raw")
        }

        // Case 4: 未知幻觉字段（顶层与嵌套）-> Failure
        assertTrue(validateStrictDialectPatchJson("""{"hallucinatedFlag":true}""").isFailure)
        assertTrue(validateStrictDialectPatchJson("""{"sendStreamOptions":false,"futureFlag2027":1}""").isFailure)
        assertTrue(
            validateStrictDialectPatchJson(
                """{"thinkingWireMode":{"mode":"adaptive","display":"omitted","bogus":1}}""",
            ).isFailure,
        )
    }

    @Test
    fun `forward-compatible SQLite read logs unknown keys and drops zero positive ints`() {
        val raw = """{"futureFlag2027":true,"sendStreamOptions":false,"fallbackMaxTokens":0,"thinkingBudgetTokens":0}"""
        val (patch, unknowns) = parseStoredDialectPatchWithUnknowns(raw)
        assertEquals(listOf("futureFlag2027"), unknowns)
        assertEquals(false, patch.sendStreamOptions)
        assertNull(patch.fallbackMaxTokens)
        assertNull(patch.thinkingBudgetTokens)

        // 主入口同步记录 MineLog.w，不抛异常
        val warnings = mutableListOf<String>()
        MineLog.install { level, tag, message, _ ->
            if (level == MineLog.Level.W && tag == "DialectProfile") warnings += message
        }
        try {
            val viaMain = parseStoredDialectPatch(raw)
            assertEquals(patch, viaMain)
        } finally {
            MineLog.reset()
        }
        assertTrue(warnings.any { it.contains("futureFlag2027") }, "expected MineLog.w for futureFlag2027, got $warnings")

        // 未来枚举变体不破坏同对象其他合法已知字段，且主入口必须记录 MineLog.w 告警而非静默吞掉
        val futureEnum = """{"transport":"quic_v9","sendStreamOptions":false,"futureKey":123}"""
        val (p2, u2) = parseStoredDialectPatchWithUnknowns(futureEnum)
        assertEquals(listOf("futureKey"), u2)
        assertEquals(false, p2.sendStreamOptions)
        assertNull(p2.transport)

        val enumWarnings = mutableListOf<String>()
        MineLog.install { level, tag, message, _ ->
            if (level == MineLog.Level.W && tag == "DialectProfile") enumWarnings += message
        }
        try {
            val viaMain = parseStoredDialectPatch(futureEnum)
            assertEquals(p2, viaMain)
            val resolved = DialectProfile.resolve(
                Provider(id = "p-warn", name = "OpenAI", type = ProviderType.OpenAI),
                """{"dialect":{"transport":"quic_v9","fallbackMaxTokens":2048}}""",
            )
            assertEquals(StreamTransportKind.HttpSse, resolved.transport)
            assertEquals(2048, resolved.fallbackMaxTokens)
        } finally {
            MineLog.reset()
        }
        assertTrue(enumWarnings.any { it.contains("futureKey") }, "expected warning for futureKey, got $enumWarnings")
        assertTrue(
            enumWarnings.count { it.contains("已知字段 transport 值无法解析") } >= 2,
            "expected warnings for skipped known key transport on both provider and model reads, got $enumWarnings",
        )

        // 空白/坏 JSON 兜底空补丁不抛异常
        assertEquals(ProtocolDialectPatch(), parseStoredDialectPatch(""))
        assertEquals(ProtocolDialectPatch(), parseStoredDialectPatch("{}"))
        assertEquals(ProtocolDialectPatch(), parseStoredDialectPatch("{broken"))
        assertEquals(ProtocolDialectPatch(), parseStoredDialectPatch("[]"))
    }

    @Test
    fun `strict model capabilityConfig dialect validation and ModelInfo chatRequest Level-4 wiring`() {
        // 正例：空白 / 空对象 / 无 dialect / 显式 null dialect / 合法 dialect 子对象
        val okCases = listOf(
            "",
            "   ",
            "{}",
            """{"nativeWebSearch":true}""",
            """{"nativeWebSearch":true,"dialect":null}""",
            """{"nativeWebSearch":true,"dialect":{"presetId":"openai_chat_modern","fallbackMaxTokens":4096}}""",
        )
        for (raw in okCases) {
            assertTrue(validateStrictModelCapabilityDialect(raw).isSuccess, "expected success for $raw")
        }

        // 反例：非法 JSON / 非对象根 / 非对象 dialect / 未知键 / 零正整数 / 未知 presetId
        val badCases = listOf(
            "{broken",
            "[1,2]",
            "null",
            """{"dialect":"bad"}""",
            """{"dialect":[]}""",
            """{"dialect":{"hallucinatedFlag":true}}""",
            """{"dialect":{"fallbackMaxTokens":0}}""",
            """{"dialect":{"presetId":"unknown_preset_2099"}}""",
        )
        for (raw in badCases) {
            assertTrue(validateStrictModelCapabilityDialect(raw).isFailure, "expected failure for $raw")
        }

        // Level-4 贯通：ModelInfo.chatRequest 自动解析 capabilityConfig.dialect 到 resolvedProfile，effectiveProfile 优先取之
        val provider = Provider(id = "p-l4", name = "OpenAI", type = ProviderType.OpenAI)
        val model = ModelInfo(
            id = "m-l4",
            wireId = "gpt-5",
            name = "GPT-5",
            providerId = "p-l4",
            capabilityConfig = """{"dialect":{"transport":"web_socket","fallbackMaxTokens":4096}}""",
        )
        val req = model.chatRequest(provider, listOf(PromptMessage("user", listOf("hi"))))
        assertNotNull(req.resolvedProfile)
        assertEquals(StreamTransportKind.WebSocket, req.effectiveProfile().transport)
        assertEquals(4096, req.effectiveProfile().fallbackMaxTokens)
        assertTrue(req.stream)

        val fallbackReq = ChatStreamRequest(
            messages = listOf(PromptMessage("user", listOf("hi"))),
            modelId = "gpt-5",
            provider = provider,
        )
        assertEquals(StreamTransportKind.HttpSse, fallbackReq.effectiveProfile().transport)
    }

    @Test
    fun `wire serialization matches exact vendor strings`() {
        assertEquals(
            """"in_memory"""",
            dialectStrictJson.encodeToString(PromptCacheRetention.serializer(), PromptCacheRetention.InMemory),
        )
        assertEquals(
            """"24h"""",
            dialectStrictJson.encodeToString(PromptCacheRetention.serializer(), PromptCacheRetention.Extended24h),
        )
        assertEquals(
            """"default"""",
            dialectStrictJson.encodeToString(PromptCacheRetention.serializer(), PromptCacheRetention.Default),
        )
        assertEquals(
            """{"mode":"adaptive","display":"omitted"}""",
            dialectStrictJson.encodeToString(
                ThinkingWireMode.serializer(),
                ThinkingWireMode.Adaptive(ThinkingDisplayMode.Omitted),
            ),
        )
        assertEquals(
            """{"mode":"open_ai_effort"}""",
            dialectStrictJson.encodeToString(ThinkingWireMode.serializer(), ThinkingWireMode.OpenAiEffort),
        )
        assertEquals(
            """{"mode":"deep_seek_reasoning_content"}""",
            dialectStrictJson.encodeToString(ThinkingWireMode.serializer(), ThinkingWireMode.DeepSeekReasoningContent),
        )
        assertEquals("web_search_20250305", ClaudeWebSearchVersion.WebSearch20250305.wireToolType())
        assertEquals("web_search_20260209", ClaudeWebSearchVersion.WebSearch20260209.wireToolType())
        assertEquals("web_search_20260318", ClaudeWebSearchVersion.WebSearch20260318.wireToolType())
    }

    @Test
    fun `four-level merge precedence applies default, preset, provider, and model in order`() {
        val provider = Provider(
            id = "p1",
            name = "OpenAI",
            type = ProviderType.OpenAI,
            protocolConfig = """
                {
                    "presetId": "openai_chat_modern",
                    "sendStreamOptions": false,
                    "fallbackMaxTokens": 12000
                }
            """.trimIndent(),
        )
        val modelCap = """
            {
                "nativeWebSearch": true,
                "dialect": {
                    "fallbackMaxTokens": 4096,
                    "promptCacheKey": "model-k"
                }
            }
        """.trimIndent()

        val resolved = DialectProfile.resolve(provider, modelCap)
        assertEquals("openai_chat_modern", resolved.presetId)
        // L2 胜过 L1
        assertEquals(MaxTokensField.MaxCompletionTokens, resolved.maxTokensField)
        assertEquals(SystemRoleMode.Developer, resolved.systemRoleMode)
        assertEquals(ThinkingWireMode.OpenAiEffort, resolved.thinkingWireMode)
        // L3 胜过 L2
        assertFalse(resolved.sendStreamOptions)
        // L4 胜过 L3
        assertEquals(4096, resolved.fallbackMaxTokens)
        assertEquals("model-k", resolved.promptCacheKey)
        // L1 未覆写项保持默认
        assertEquals(DEFAULT_RETRYABLE_HTTP_STATUSES, resolved.retryableHttpStatuses)

        // 显式空串 promptCacheKey 清除继承值
        val cleared = resolved.applyPatch(ProtocolDialectPatch(promptCacheKey = ""))
        assertNull(cleared.promptCacheKey)
    }

    @Test
    fun `protocol defaults, all 11 builtin presets, and GeminiInteractions helpers align 1 to 1`() {
        val openai = DialectProfile.defaultFor(ProviderType.OpenAI)
        assertEquals(MaxTokensField.MaxCompletionTokens, openai.maxTokensField)
        assertEquals(SystemRoleMode.System, openai.systemRoleMode)

        val resp = DialectProfile.defaultFor(ProviderType.OpenAIResponses)
        assertEquals(MaxTokensField.MaxOutputTokens, resp.maxTokensField)
        assertEquals(SystemRoleMode.Developer, resp.systemRoleMode)
        assertEquals(ThinkingWireMode.OpenAiEffort, resp.thinkingWireMode)
        assertTrue(resp.includeEncryptedReasoning)
        assertTrue(resp.supportsServerState)
        assertEquals(29, resp.serverStateMaxAgeDays)
        assertEquals(PromptCacheRetention.Default, resp.promptCacheRetention)

        val gi = DialectProfile.defaultFor(ProviderType.GeminiInteractions)
        assertEquals(SystemRoleMode.InteractionsSystemInput, gi.systemRoleMode)
        assertEquals(AuthStyle.GoogApiKey, gi.authStyle)
        assertEquals(ThinkingSummariesMode.Auto, gi.thinkingSummaries)
        assertTrue(gi.supportsServerState)
        assertEquals(6, gi.serverStateMaxAgeDays)
        assertEquals(StreamTransportKind.HttpSseResumable, gi.transport)

        val claude = DialectProfile.defaultFor(ProviderType.Claude)
        assertEquals("2023-06-01", claude.anthropicVersion)
        assertFalse(claude.strictClaude202610)
        assertEquals(PromptCacheTtl.Ephemeral5m, claude.promptCacheTtl)

        assertEquals(11, BUILTIN_DIALECT_PRESET_IDS.size)
        assertEquals(BUILTIN_DIALECT_PRESET_IDS, ProviderCatalogGenerated.dialectPresets.map { it.id })
        for (id in BUILTIN_DIALECT_PRESET_IDS) {
            val preset = builtinDialectPreset(id)
            assertNotNull(preset, "missing builtin preset: $id")
            assertEquals(ProviderCatalogGenerated.dialectPresetPatch(id), preset)
            assertEquals(id, preset!!.presetId)
            val json = dialectStrictJson.encodeToString(ProtocolDialectPatch.serializer(), preset)
            val validated = validateStrictDialectPatchJson(json).getOrThrow()
            assertEquals(preset, validated)
        }
        assertNull(builtinDialectPreset("nonexistent_preset"))
        assertNull(ProviderCatalogGenerated.dialectPresetPatch("nonexistent_preset"))

        for (type in ProviderType.entries) {
            val meta = ProviderCatalogGenerated.protocolMeta(type)
            assertEquals(type.defaultBaseUrl, meta.defaultBaseUrl)
            assertEquals(type.defaultPath, meta.defaultPath)
            assertNotNull(builtinDialectPreset(meta.defaultPresetId))
        }

        // GeminiInteractions 协议常量、解析与视频/搜索分支
        assertEquals(ProviderType.GeminiInteractions, ProviderType.parseOrDefault("GeminiInteractions"))
        assertEquals(ProviderType.OpenAI, ProviderType.parseOrDefault("UnknownProto"))
        val giProvider = Provider(id = "p_gi", name = "Gemini GA", type = ProviderType.GeminiInteractions)
        assertEquals("https://generativelanguage.googleapis.com/v1/interactions", giProvider.requestEndpoint())
        assertEquals("", giProvider.protocolConfig)
        assertEquals(VideoInputFormat.GeminiInline, giProvider.availableVideoInputFormat())
        assertEquals(NativeWebSearch.GEMINI, giProvider.nativeWebSearch("gemini-3-pro"))
    }
}
