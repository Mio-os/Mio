package com.mine.mio.core.network.chat

import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.NativeWebSearch
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.model.nativeWebSearch
import kotlinx.serialization.json.boolean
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
    fun `官方三协议分别声明且 Gemini 3_4 支持搜索与工具混用而 2_5 维持独占`() {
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

        val g25 = request(gemini, "gemini-2.5-flash")
        assertEquals(NativeWebSearch.GEMINI, g25.nativeWebSearch)
        val g25Body = body(GeminiStreamFormat.buildRequest(g25))
        assertEquals(setOf("google_search"), g25Body.getValue("tools").jsonArray.single().jsonObject.keys)
        assertFalse(g25Body.containsKey("toolConfig"))

        val g3 = request(gemini, "gemini-3-flash-preview")
        assertEquals(NativeWebSearch.GEMINI, g3.nativeWebSearch)
        val g3Body = body(GeminiStreamFormat.buildRequest(g3))
        val g3Tools = g3Body.getValue("tools").jsonArray
        assertEquals(listOf(setOf("google_search"), setOf("functionDeclarations")), g3Tools.map { it.jsonObject.keys })
        assertTrue(g3Body.getValue("toolConfig").jsonObject.getValue("includeServerSideToolInvocations").jsonPrimitive.boolean)

        val g4 = request(gemini, "gemini-4-hydrogen")
        val g4Body = body(GeminiStreamFormat.buildRequest(g4))
        assertEquals(2, g4Body.getValue("tools").jsonArray.size)
        assertTrue(g4Body.getValue("toolConfig").jsonObject.getValue("includeServerSideToolInvocations").jsonPrimitive.boolean)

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

    @Test
    fun `Gemini 混用保留服务端 toolCall 与 toolResponse 且只调度客户端 functionCall`() {
        val stream = NativeSearchStream(NativeWebSearch.GEMINI)
        val calls = mutableMapOf<Int, ToolCallAcc>()
        val frames = listOf(
            """{"candidates":[{"content":{"role":"model","parts":[{"thought":true,"text":"先搜索再查天气"}]}}]}""",
            """{"candidates":[{"content":{"role":"model","parts":[{"toolCall":{"toolType":"GOOGLE_SEARCH_WEB","id":"srv_1","args":{"queries":["northernmost US city"]}},"thoughtSignature":"SIG_SRV"}]}}]}""",
            """{"candidates":[{"content":{"role":"model","parts":[{"toolResponse":{"toolType":"GOOGLE_SEARCH_WEB","id":"srv_1","response":{"output":"Utqiagvik, Alaska"}},"thoughtSignature":"SIG_RES"}]}}]}""",
            """{"candidates":[{"content":{"role":"model","parts":[{"text":"我查到城市了，"},{"text":"再查天气。"}]}}]}""",
            """{"candidates":[{"content":{"role":"model","parts":[{"functionCall":{"id":"fc_42","name":"get_weather","args":{"city":"Utqiagvik"}},"thoughtSignature":"SIG_FC"}]}}]}""",
        )
        frames.forEach {
            stream.accept(it)
            GeminiStreamFormat.accumulateToolCalls(it, calls)
        }
        assertTrue(stream.hasSearchActivity)
        assertTrue(stream.report().used)
        // 服务端 toolCall 绝不进本地调用槽，只保留客户端 functionCall 及原样 id/签名
        assertEquals(1, calls.size)
        val fc = calls.values.single()
        assertEquals("fc_42", fc.id)
        assertEquals("get_weather", fc.name)
        assertEquals("SIG_FC", fc.thoughtSignature)

        // 原生块按序保留 toolCall → toolResponse → 合并后的 text → functionCall，并过滤无签名思考
        val raw = stream.nativeBlocks()
        assertEquals(4, raw.size)
        assertTrue(raw[0].payload.containsKey("toolCall"))
        assertTrue(raw[1].payload.containsKey("toolResponse"))
        assertEquals("我查到城市了，再查天气。", raw[2].payload.getValue("text").jsonPrimitive.content)
        assertTrue(raw[3].payload.containsKey("functionCall"))

        // 下一轮请求体：model 轮按原序回传服务端+客户端 parts，user 轮用配对 id 回填 functionResponse
        val gemini = Provider("g", "Google", ProviderType.Google)
        val local = ToolDefinition("get_weather", "local", buildJsonObject {}, ToolSource.LOCAL)
        val nextReq = ChatStreamRequest(
            messages = listOf(
                PromptMessage("user", listOf("美国最北城市今天天气？")),
                PromptMessage("assistant", listOf("我查到城市了，再查天气。"), nativeBlocks = raw),
                PromptMessage("tool", listOf("-5C"), toolCallId = "fc_42", toolName = "get_weather"),
            ),
            modelId = "gemini-3-flash-preview",
            provider = gemini,
            tools = listOf(local),
            nativeWebSearch = NativeWebSearch.GEMINI,
        )
        val contents = body(GeminiStreamFormat.buildRequest(nextReq)).getValue("contents").jsonArray
        assertEquals(3, contents.size)
        val modelParts = contents[1].jsonObject.getValue("parts").jsonArray
        assertEquals(raw.map { it.payload }, modelParts.toList())
        val fr = contents[2].jsonObject.getValue("parts").jsonArray.single().jsonObject.getValue("functionResponse").jsonObject
        assertEquals("fc_42", fr.getValue("id").jsonPrimitive.content)
        assertEquals("get_weather", fr.getValue("name").jsonPrimitive.content)
        assertEquals("-5C", fr.getValue("response").jsonObject.getValue("result").jsonPrimitive.content)
    }

    @Test
    fun `ClaudeSearchBlocks 多片 signature_delta 必须拼接且忽略空片`() {
        val blocks = ClaudeSearchBlocks()
        val frames = listOf(
            """{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":""}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"第一步"}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"，第二步"}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"SIG_PART_1_"}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"SIG_PART_2_"}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":""}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"SIG_PART_3"}}""",
            """{"type":"content_block_stop","index":0}""",
        )
        frames.forEach { blocks.accept(streamJson.parseToJsonElement(it).jsonObject) }
        val completed = blocks.completed()
        assertEquals(1, completed.size)
        assertEquals("第一步，第二步", completed[0].getValue("thinking").jsonPrimitive.content)
        assertEquals("SIG_PART_1_SIG_PART_2_SIG_PART_3", completed[0].getValue("signature").jsonPrimitive.content)
    }

    @Test
    fun `ClaudeSearchBlocks 仅收到空 signature_delta 时不伪造空字符串签名`() {
        val blocks = ClaudeSearchBlocks()
        val frames = listOf(
            """{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":""}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":""}}""",
            """{"type":"content_block_stop","index":0}""",
        )
        frames.forEach { blocks.accept(streamJson.parseToJsonElement(it).jsonObject) }
        val completed = blocks.completed().single()
        assertFalse(completed.containsKey("signature"))
    }

    private fun body(request: Request) =
        streamJson.parseToJsonElement(Buffer().also { request.body!!.writeTo(it) }.readUtf8()).jsonObject
}
