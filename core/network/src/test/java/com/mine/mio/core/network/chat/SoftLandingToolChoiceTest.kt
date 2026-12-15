package com.mine.mio.core.network.chat

import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 软着陆禁调回归：disableToolCalls=true 时四协议均保留原 tools（保 KV-Cache 与 Claude 历史 tool_use 合法性），
// 改由协议下发 tool_choice: none / functionCallingConfig.mode = NONE。
class SoftLandingToolChoiceTest {

    private val sampleTool = ToolDefinition(
        name = "workenv_read_file",
        description = "Read file",
        inputSchema = buildJsonObject { put("type", "object") },
        source = ToolSource.LOCAL,
        group = "workenv",
    )

    private fun parseBody(format: ChatStreamFormat, type: ProviderType, modelId: String): JsonObject {
        val req = ChatStreamRequest(
            messages = listOf(PromptMessage("user", listOf("总结进展"))),
            modelId = modelId,
            provider = Provider(id = "p", name = "P", type = type, apiKey = "sk-test"),
            tools = listOf(sampleTool),
            disableToolCalls = true,
        )
        val raw = format.buildRequest(req).body!!.let { b ->
            val buf = Buffer()
            b.writeTo(buf)
            buf.readUtf8()
        }
        return Json.parseToJsonElement(raw).jsonObject
    }

    @Test
    fun `all four stream formats preserve tools and emit protocol tool_choice none`() {
        val claude = parseBody(ClaudeStreamFormat, ProviderType.Claude, "claude-sonnet-4-5")
        assertTrue(claude["tools"]!!.jsonArray.isNotEmpty())
        assertEquals("none", claude["tool_choice"]!!.jsonObject["type"]!!.jsonPrimitive.content)

        val openai = parseBody(OpenAiStreamFormat, ProviderType.OpenAI, "gpt-4o")
        assertTrue(openai["tools"]!!.jsonArray.isNotEmpty())
        assertEquals("none", openai["tool_choice"]!!.jsonPrimitive.content)

        val responses = parseBody(OpenAiResponsesStreamFormat, ProviderType.OpenAIResponses, "gpt-5")
        assertTrue(responses["tools"]!!.jsonArray.isNotEmpty())
        assertEquals("none", responses["tool_choice"]!!.jsonPrimitive.content)

        val gemini = parseBody(GeminiStreamFormat, ProviderType.Google, "gemini-2.5-pro")
        assertTrue(gemini["tools"]!!.jsonArray.isNotEmpty())
        assertEquals(
            "NONE",
            gemini["toolConfig"]!!.jsonObject["functionCallingConfig"]!!.jsonObject["mode"]!!.jsonPrimitive.content,
        )
    }
}
