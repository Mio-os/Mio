package com.mine.minechat.core.network.chat

import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.NativeWebSearch
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolSource
import com.mine.minechat.core.model.nativeWebSearch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import okio.Buffer
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class NativeWebSearchTest {
    @Test
    fun `官方三协议分别声明且 Gemini 独占`() {
        val openAi = Provider("a", "OpenAI", ProviderType.OpenAIResponses)
        val gemini = Provider("g", "Google", ProviderType.Google)
        val claude = Provider("c", "Claude", ProviderType.Claude)
        val local = ToolDefinition("get_weather", "local", buildJsonObject {}, ToolSource.LOCAL)
        fun request(p: Provider, model: String) = ChatStreamRequest(
            emptyList(), model, p, tools = listOf(local), nativeWebSearch = p.nativeWebSearch(model),
        )
        val o = request(openAi, "gpt-5")
        assertEquals(NativeWebSearch.OPENAI, o.nativeWebSearch)
        assertEquals(listOf("web_search", "function"), body(OpenAiResponsesStreamFormat.buildRequest(o)).getValue("tools")
            .jsonArray.map { it.jsonObject.getValue("type").jsonPrimitive.content })
        val g = request(gemini, "gemini-2.5-flash")
        assertEquals(NativeWebSearch.GEMINI, g.nativeWebSearch)
        assertEquals(setOf("google_search"), body(GeminiStreamFormat.buildRequest(g)).getValue("tools").jsonArray.single().jsonObject.keys)
        val c = request(claude, "claude-sonnet-4-6")
        assertEquals(NativeWebSearch.CLAUDE, c.nativeWebSearch)
        val claudeTools = body(ClaudeStreamFormat.buildRequest(c)).getValue("tools").jsonArray
        assertEquals("web_search_20250305", claudeTools[0].jsonObject.getValue("type").jsonPrimitive.content)
        assertEquals("get_weather", claudeTools[1].jsonObject.getValue("name").jsonPrimitive.content)
        assertNull(openAi.copy(baseUrl = "https://api.openai.com.example/v1").nativeWebSearch("gpt-5"))
        assertNull(openAi.copy(path = "/chat/completions").nativeWebSearch("gpt-5"))
        assertNull(gemini.nativeWebSearch("gemini-3-pro-image-preview"))
    }

    @Test
    fun `Responses 和 Gemini 引用保留片段并去重`() {
        val openAi = NativeSearchStream(NativeWebSearch.OPENAI)
        val item = """{"type":"message","content":[{"text":"中🙂文","annotations":[{"type":"url_citation","url":"https://example.com/a","title":"source","start_index":1,"end_index":2}]}]}"""
        openAi.accept("""{"type":"response.web_search_call.in_progress"}""")
        openAi.accept("""{"type":"response.output_item.done","item":$item}""")
        openAi.accept("""{"type":"response.completed","response":{"output":[$item]}}""")
        assertEquals("🙂", openAi.report().citations.single().quote)
        assertTrue(openAi.report().used)
        val gemini = NativeSearchStream(NativeWebSearch.GEMINI)
        gemini.accept("""{"candidates":[{"groundingMetadata":{"searchEntryPoint":{"renderedContent":"<div/>"},"groundingChunks":[{"web":{"uri":"https://example.com","title":"Search"}}],"groundingSupports":[{"segment":{"text":"出处","startIndex":0,"endIndex":6},"groundingChunkIndices":[0]}]}}]}""")
        assertEquals("<div/>", gemini.report().suggestionsHtml)
        assertEquals("出处", gemini.report().citations.single().quote)
    }

    @Test
    fun `Claude 暂停保留服务端原始块并排除本地调度`() {
        val stream = NativeSearchStream(NativeWebSearch.CLAUDE)
        val calls = mutableMapOf<Int, ToolCallAcc>()
        val frames = listOf(
            """{"type":"content_block_start","index":0,"content_block":{"type":"server_tool_use","id":"srv","name":"web_search","input":{}}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"{\"query\":\"weather\"}"}}""",
            """{"type":"content_block_stop","index":0}""",
            """{"type":"content_block_start","index":1,"content_block":{"type":"web_search_tool_result","tool_use_id":"srv","content":{"type":"web_search_tool_result_error","error_code":"too_many_requests"}}}""",
            """{"type":"content_block_stop","index":1}""",
            """{"type":"message_delta","delta":{"stop_reason":"pause_turn"}}""",
        )
        frames.forEach {
            stream.accept(it)
            ClaudeStreamFormat.accumulateToolCalls(it, calls)
        }
        assertTrue(stream.paused)
        assertTrue(calls.values.none { it.name != null })
        assertTrue(stream.report().error!!.contains("too_many_requests"))
        val raw = stream.nativeBlocks()
        val wire = claudeAssistantContent(PromptMessage("assistant", emptyList(), nativeBlocks = raw))
        assertEquals(raw.map { it.payload }, wire.toList())
        assertEquals("weather", wire[0].jsonObject.getValue("input").jsonObject.getValue("query").jsonPrimitive.content)
    }

    private fun body(request: Request) =
        streamJson.parseToJsonElement(Buffer().also { request.body!!.writeTo(it) }.readUtf8()).jsonObject
}
