package com.mine.mio.core.network.chat

import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.ClaudeWebSearchVersion
import com.mine.mio.core.model.DialectProfile
import com.mine.mio.core.model.MaxTokensField
import com.mine.mio.core.model.NativeWebSearch
import com.mine.mio.core.model.PromptCacheRetention
import com.mine.mio.core.model.PromptCacheTtl
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.ReasoningSummaryMode
import com.mine.mio.core.model.ServerStateMode
import com.mine.mio.core.model.ServerStateResume
import com.mine.mio.core.model.SystemRoleMode
import com.mine.mio.core.model.ThinkingDisplayMode
import com.mine.mio.core.model.ThinkingWireMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class Wave5ProtocolModernizationTest {

    private fun bodyJson(req: okhttp3.Request): JsonObject {
        val buf = Buffer()
        req.body!!.writeTo(buf)
        return Json.parseToJsonElement(buf.readUtf8()).jsonObject
    }

    private fun provider(type: ProviderType) = Provider(
        id = "p-${type.name}",
        name = type.name,
        type = type,
        apiKey = "test-key",
    )

    @Test
    fun openAiChatHonorsStreamFalseMaxCompletionTokensDeveloperAndReasoningUsage() {
        val profile = DialectProfile.defaultFor(ProviderType.OpenAI).copy(
            maxTokensField = MaxTokensField.MaxCompletionTokens,
            systemRoleMode = SystemRoleMode.Developer,
            sendStreamOptions = true,
        )
        val req = ChatStreamRequest(
            messages = listOf(PromptMessage("system", listOf("Rule")), PromptMessage("user", listOf("Hi"))),
            modelId = "gpt-5.4",
            provider = provider(ProviderType.OpenAI),
            maxTokens = 2048,
            stream = false,
            resolvedProfile = profile,
        )
        val body = bodyJson(OpenAiStreamFormat.buildRequest(req))
        assertNull(body["stream_options"])
        assertEquals("2048", body["max_completion_tokens"]?.jsonPrimitive?.contentOrNull)
        assertNull(body["max_tokens"])
        assertEquals("developer", body["messages"]!!.jsonArray[0].jsonObject["role"]?.jsonPrimitive?.contentOrNull)

        val usage = OpenAiStreamFormat.parseUsage(
            """{"usage":{"prompt_tokens":10,"completion_tokens_details":{"reasoning_tokens":19}}}""",
        )!!
        assertEquals(19, usage.completionTokens)
    }

    @Test
    fun openAiResponsesSupportsOrthogonalReasoningInMemoryCompactWsFrameRefusalAndChain() {
        val profile = DialectProfile.defaultFor(ProviderType.OpenAIResponses).copy(
            includeEncryptedReasoning = true,
            reasoningSummary = ReasoningSummaryMode.Detailed,
            promptCacheRetention = PromptCacheRetention.Default,
            enableServerCompaction = true,
        )
        val extra = buildJsonObject { put("reasoning", buildJsonObject { put("effort", "high") }) }
        val req = ChatStreamRequest(
            messages = listOf(PromptMessage("system", listOf("Sys")), PromptMessage("user", listOf("Hi"))),
            modelId = "gpt-5.5",
            provider = provider(ProviderType.OpenAIResponses),
            extraBody = extra,
            resolvedProfile = profile,
        )
        val body = bodyJson(OpenAiResponsesStreamFormat.buildRequest(req))
        assertEquals("false", body["store"]?.jsonPrimitive?.contentOrNull)
        assertEquals("disabled", body["truncation"]?.jsonPrimitive?.contentOrNull)
        assertNull(body["prompt_cache_retention"])
        assertEquals("high", body["reasoning"]?.jsonObject?.get("effort")?.jsonPrimitive?.contentOrNull)
        assertEquals("detailed", body["reasoning"]?.jsonObject?.get("summary")?.jsonPrimitive?.contentOrNull)
        assertEquals("compaction", body["context_management"]?.jsonArray?.get(0)?.jsonObject?.get("type")?.jsonPrimitive?.contentOrNull)

        val wsFrame = OpenAiResponsesStreamFormat.buildWsResponseCreateFrame(req)
        assertEquals("response.create", wsFrame["type"]?.jsonPrimitive?.contentOrNull)
        assertNull(wsFrame["stream"])
        assertNull(wsFrame["background"])

        val compact = OpenAiResponsesStreamFormat.buildCompactRequest(req.provider, "gpt-5.4", emptyList(), "sys")
        assertTrue(compact.url.toString().endsWith("/responses/compact"))

        val chainReq = req.copy(
            messages = listOf(
                PromptMessage("system", listOf("Resend me")),
                PromptMessage("user", listOf("t1")),
                PromptMessage("assistant", listOf("a1")),
                PromptMessage("user", listOf("t2")),
            ),
            resolvedProfile = profile.copy(serverStateMode = ServerStateMode.ChainedIfEligible),
            serverStateResume = ServerStateResume("resp_9", "hash"),
        )
        val chainBody = bodyJson(OpenAiResponsesStreamFormat.buildRequest(chainReq))
        assertEquals("resp_9", chainBody["previous_response_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("Resend me", chainBody["instructions"]?.jsonPrimitive?.contentOrNull)
        assertEquals(1, chainBody["input"]!!.jsonArray.size)

        assertEquals(
            listOf(ChatStreamEvent.TextDelta("No")),
            OpenAiResponsesStreamFormat.parseDelta("""{"type":"response.refusal.delta","delta":"No"}"""),
        )
        assertTrue(
            OpenAiResponsesStreamFormat.parseDelta("""{"type":"response.cancelled"}""")
                .any { it is ChatStreamEvent.Failed },
        )
    }

    @Test
    fun geminiAndInteractionsEnforceXorToolsAndResumeCancel() {
        val extra = buildJsonObject {
            put("generationConfig", buildJsonObject {
                put("thinkingConfig", buildJsonObject {
                    put("thinkingBudget", 2048)
                    put("thinkingLevel", "xhigh")
                    put("includeThoughts", true)
                })
            })
        }
        val gProfile = DialectProfile.defaultFor(ProviderType.Google).copy(
            thinkingWireMode = ThinkingWireMode.Level,
            enableUrlContext = true,
            enableCodeExecution = true,
        )
        val gReq = ChatStreamRequest(
            messages = listOf(PromptMessage("user", listOf("hi"))),
            modelId = "gemini-3-pro",
            provider = provider(ProviderType.Google),
            extraBody = extra,
            nativeWebSearch = NativeWebSearch.GEMINI,
            resolvedProfile = gProfile,
        )
        val gBody = bodyJson(GeminiStreamFormat.buildRequest(gReq))
        val tc = gBody["generationConfig"]!!.jsonObject["thinkingConfig"]!!.jsonObject
        assertEquals("xhigh", tc["thinkingLevel"]?.jsonPrimitive?.contentOrNull)
        assertNull(tc["thinkingBudget"])
        assertEquals(3, gBody["tools"]!!.jsonArray.size)

        val giProfile = DialectProfile.defaultFor(ProviderType.GeminiInteractions).copy(
            enableUrlContext = true,
            enableCodeExecution = true,
        )
        val giProvider = provider(ProviderType.GeminiInteractions)
        val resume = GeminiInteractionsStreamFormat.buildResumeStreamRequest(giProvider, giProfile, "int_1", "ev_9")
        assertTrue(resume.url.toString().endsWith("/interactions/int_1?stream=true&last_event_id=ev_9"))
        val cancel = GeminiInteractionsStreamFormat.buildCancelRequest(giProvider, giProfile, "int_1")
        assertTrue(cancel.url.toString().endsWith("/interactions/int_1/cancel"))
    }

    @Test
    fun claude202610EnforcesStrictStrippingMatrixTtlWebSearchAndStopReasons() {
        val profile = DialectProfile.defaultFor(ProviderType.Claude).copy(
            strictClaude202610 = true,
            anthropicVersion = "2026-10-21",
            promptCacheTtl = PromptCacheTtl.Ephemeral1h,
            claudeWebSearchVersion = ClaudeWebSearchVersion.WebSearch20260318,
            enableServerCompaction = true,
            thinkingWireMode = ThinkingWireMode.Adaptive(ThinkingDisplayMode.Omitted),
        )
        val req = ChatStreamRequest(
            messages = listOf(PromptMessage("user", listOf("hi"))),
            modelId = "claude-opus-4-7",
            provider = provider(ProviderType.Claude),
            temperature = 0.6f,
            topP = 0.9f,
            nativeWebSearch = NativeWebSearch.CLAUDE,
            resolvedProfile = profile,
        )
        val http = ClaudeStreamFormat.buildRequest(req)
        val body = bodyJson(http)
        assertNull(body["temperature"])
        assertNull(body["top_p"])
        assertEquals("1h", body["cache_control"]?.jsonObject?.get("ttl")?.jsonPrimitive?.contentOrNull)
        assertEquals("web_search_20260318", body["tools"]?.jsonArray?.get(0)?.jsonObject?.get("type")?.jsonPrimitive?.contentOrNull)
        assertEquals("adaptive", body["thinking"]?.jsonObject?.get("type")?.jsonPrimitive?.contentOrNull)
        assertTrue(http.header("anthropic-beta")?.contains("compact-2026-01-12") == true)

        val body45 = bodyJson(ClaudeStreamFormat.buildRequest(req.copy(modelId = "claude-sonnet-4-5")))
        assertEquals("enabled", body45["thinking"]?.jsonObject?.get("type")?.jsonPrimitive?.contentOrNull)

        assertTrue(
            ClaudeStreamFormat.parseDelta("""{"type":"message_delta","delta":{"stop_reason":"model_context_window_exceeded"}}""")
                .any { it is ChatStreamEvent.Failed && it.message.contains("model_context_window_exceeded") },
        )
    }
}
