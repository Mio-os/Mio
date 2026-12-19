package com.mine.mio.core.network.chat

import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.DialectProfile
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.NativeWebSearch
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.model.chatRequest
import com.mine.mio.core.network.debug.NetworkDebugInterceptor
import com.mine.mio.core.network.debug.NetworkLogStore
import com.mine.mio.core.network.http.HttpClients
import com.mine.mio.core.network.transport.Auth
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Request
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

// GeminiInteractions GA 基线适配器、SSE event:/id: 帧透传与 WebSocket 传输 fail-closed 护栏正反例回归
class GeminiInteractionsStreamFormatTest {

    private fun readRequestBody(req: Request): JsonObject {
        val buf = Buffer()
        req.body!!.writeTo(buf)
        return streamJson.parseToJsonElement(buf.readUtf8()).jsonObject
    }

    private fun withSseServer(
        ssePayload: String,
        block: (baseUrl: String, hits: AtomicInteger) -> Unit,
    ) {
        val hits = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                hits.incrementAndGet()
                it.requestBody.use { body -> body.readBytes() }
                val bytes = ssePayload.toByteArray(Charsets.UTF_8)
                it.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
                it.sendResponseHeaders(200, bytes.size.toLong())
                it.responseBody.write(bytes)
            }
        }
        server.start()
        try {
            block("http://127.0.0.1:${server.address.port}/v1", hits)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `正例：buildRequest 命中 POST interactions 携带 x-goog-api-key、system_input 与 google_search 工具格式`() {
        val provider = Provider(
            id = "p-gi",
            name = "Gemini Interactions",
            type = ProviderType.GeminiInteractions,
            apiKey = "  sk-goog-ga  ",
        )
        val tool = ToolDefinition(
            name = "get_weather",
            description = "Weather lookup",
            inputSchema = buildJsonObject { put("type", "object") },
            source = ToolSource.LOCAL,
        )
        val req = GeminiInteractionsStreamFormat.buildRequest(
            ChatStreamRequest(
                messages = listOf(
                    PromptMessage("system", listOf("Be concise.")),
                    PromptMessage("user", listOf("Hi")),
                ),
                modelId = "models/gemini-2.5-pro",
                provider = provider,
                maxTokens = 1024,
                tools = listOf(tool),
                nativeWebSearch = NativeWebSearch.GEMINI,
            ),
        )

        assertEquals("POST", req.method)
        assertEquals("https://generativelanguage.googleapis.com/v1/interactions", req.url.toString())
        assertEquals("sk-goog-ga", req.header("x-goog-api-key"))
        assertNull(req.header("Authorization"))

        val body = readRequestBody(req)
        assertEquals("gemini-2.5-pro", body["model"]!!.jsonPrimitive.content)
        assertTrue(body["stream"]!!.jsonPrimitive.boolean)
        assertEquals("Be concise.", body["system_input"]!!.jsonPrimitive.content)
        assertFalse(body.containsKey("system_instruction"))
        assertEquals(1024, body["generation_config"]!!.jsonObject["max_output_tokens"]!!.jsonPrimitive.content.toInt())

        val tools = body["tools"]!!.jsonArray
        assertEquals("google_search", tools[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("function", tools[1].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("get_weather", tools[1].jsonObject["name"]!!.jsonPrimitive.content)

        // Beta Preset 切换为 system_instruction
        val betaReq = GeminiInteractionsStreamFormat.buildRequest(
            ChatStreamRequest(
                messages = listOf(PromptMessage("system", listOf("Sys")), PromptMessage("user", listOf("Q"))),
                modelId = "gemini-2.5-flash",
                provider = provider.copy(protocolConfig = """{"presetId":"gemini_interactions_beta"}"""),
            ),
        )
        val betaBody = readRequestBody(betaReq)
        assertEquals("Sys", betaBody["system_instruction"]!!.jsonPrimitive.content)
        assertFalse(betaBody.containsKey("system_input"))

        // Level-4 模型级覆写 authStyle=bearer 与 systemRoleMode=system_instruction 通过 resolvedProfile 生效
        val modelOverride = ModelInfo(
            id = "m-gi",
            wireId = "gemini-2.5-pro",
            name = "GI",
            providerId = provider.id,
            capabilityConfig = """{"dialect":{"authStyle":"bearer","systemRoleMode":"system_instruction"}}""",
        )
        val l4Req = GeminiInteractionsStreamFormat.buildRequest(
            modelOverride.chatRequest(
                provider = provider,
                messages = listOf(PromptMessage("system", listOf("L4 Sys")), PromptMessage("user", listOf("Q"))),
            ),
        )
        assertEquals("Bearer sk-goog-ga", l4Req.header("Authorization"))
        assertNull(l4Req.header("x-goog-api-key"))
        assertEquals("L4 Sys", readRequestBody(l4Req)["system_instruction"]!!.jsonPrimitive.content)

        // Auth.headersForProfile 支持 Claude Bearer + 2026-10-21 版本头
        val claudeProv = Provider(id = "p-c", name = "Claude", type = ProviderType.Claude, apiKey = "  sk-ant  ")
        val claudeHeaders = Auth.headersForProfile(
            claudeProv,
            DialectProfile.resolve(claudeProv.copy(protocolConfig = """{"presetId":"claude_2026_10","authStyle":"bearer"}""")),
        )
        assertEquals("Bearer sk-ant", claudeHeaders["Authorization"])
        assertEquals("2026-10-21", claudeHeaders["anthropic-version"])
        assertNull(claudeHeaders["x-api-key"])
    }

    @Test
    fun `正例：真实本地 HTTP SSE 贯通 interaction created、step delta 与 interaction completed 及用量解析`() {
        val sse = buildString {
            append("event: interaction.created\n")
            append("id: evt_1\n")
            append("""data: {"interaction":{"id":"int_42","status":"in_progress"}}""").append("\n\n")
            append("event: step.delta\n")
            append("id: evt_2\n")
            append("""data: {"index":0,"delta":{"type":"thought","text":"先思考"}}""").append("\n\n")
            append("event: step.delta\n")
            append("id: evt_3\n")
            append("""data: {"index":1,"delta":{"type":"text","text":"你好"}}""").append("\n\n")
            append("event: interaction.completed\n")
            append("id: evt_4\n")
            append("""data: {"interaction":{"id":"int_42","status":"completed","steps":[{"type":"text","text":"你好"}],"usage":{"total_input_tokens":12,"total_output_tokens":7,"total_cached_tokens":3}}}""")
            append("\n\n")
        }
        withSseServer(sse) { baseUrl, hits ->
            val repo = ChatStreamRepositoryImpl(HttpClients(NetworkDebugInterceptor(NetworkLogStore())))
            val events = runBlocking {
                repo.stream(
                    ChatStreamRequest(
                        messages = listOf(PromptMessage("user", listOf("hello"))),
                        modelId = "gemini-2.5-pro",
                        provider = Provider(
                            id = "p-gi",
                            name = "GI",
                            type = ProviderType.GeminiInteractions,
                            baseUrl = baseUrl,
                            apiKey = "k",
                        ),
                    ),
                ).toList()
            }

            assertEquals(1, hits.get())
            assertEquals(listOf("先思考"), events.filterIsInstance<ChatStreamEvent.ThinkingDelta>().map { it.text })
            assertEquals(listOf("你好"), events.filterIsInstance<ChatStreamEvent.TextDelta>().map { it.text })
            val done = events.filterIsInstance<ChatStreamEvent.Done>().single()
            assertEquals(12, done.usage?.promptTokens)
            assertEquals(7, done.usage?.completionTokens)
        }
    }

    @Test
    fun `正例：ChatStreamRepositoryImpl 正确透传 SSE event 与 id 并在空行重置 eventType 保留 lastEventId`() {
        val sse = buildString {
            append("event: custom.first\n")
            append("id: id-100\n")
            append("""data: {"seq":1}""").append("\n\n")
            append("""data: {"seq":2}""").append("\n\n")
            append("event: custom.done\n")
            append("id: id-200\n")
            append("""data: {"seq":3}""").append("\n\n")
        }
        val recorded = mutableListOf<Triple<String?, String?, Int>>()
        val spyFormat = object : ChatStreamFormat {
            override val supportsPreParsedFrame: Boolean get() = true
            override fun buildRequest(request: ChatStreamRequest): Request =
                Request.Builder().url("${request.provider.baseUrl}/interactions").build()
            override fun accumulateToolCalls(payload: String, acc: MutableMap<Int, ToolCallAcc>) = Unit
            override fun parseDelta(payload: String): List<ChatStreamEvent> = emptyList()
            override fun parseUsage(payload: String): TokenUsage? = null
            override fun parseSseFrame(eventType: String?, eventId: String?, frame: JsonObject): List<ChatStreamEvent> {
                val seq = frame["seq"]!!.jsonPrimitive.content.toInt()
                recorded += Triple(eventType, eventId, seq)
                return if (eventType == "custom.done") listOf(ChatStreamEvent.Done()) else emptyList()
            }
        }
        withSseServer(sse) { baseUrl, _ ->
            val registry = ChatProtocolRegistry.withBuiltins().apply {
                register(ProviderType.GeminiInteractions, spyFormat)
            }
            val repo = ChatStreamRepositoryImpl(
                http = HttpClients(NetworkDebugInterceptor(NetworkLogStore())),
                protocols = registry,
            )
            val events = runBlocking {
                repo.stream(
                    ChatStreamRequest(
                        messages = listOf(PromptMessage("user", listOf("ping"))),
                        modelId = "m",
                        provider = Provider("p", "GI", ProviderType.GeminiInteractions, baseUrl = baseUrl),
                    ),
                ).toList()
            }
            assertEquals(1, events.filterIsInstance<ChatStreamEvent.Done>().size)
            assertEquals(
                listOf(
                    Triple("custom.first", "id-100", 1),
                    Triple(null, "id-100", 2),
                    Triple("custom.done", "id-200", 3),
                ),
                recorded,
            )
        }
    }

    @Test
    fun `反例：protocolConfig 配置 transport=web_socket 时 fail-closed 报错且绝不发起 HTTP 请求`() {
        withSseServer("data: [DONE]\n\n") { baseUrl, hits ->
            val repo = ChatStreamRepositoryImpl(HttpClients(NetworkDebugInterceptor(NetworkLogStore())))
            val events = runBlocking {
                repo.stream(
                    ChatStreamRequest(
                        messages = listOf(PromptMessage("user", listOf("hello"))),
                        modelId = "gpt-5",
                        provider = Provider(
                            id = "p-ws",
                            name = "WS",
                            type = ProviderType.OpenAIResponses,
                            baseUrl = baseUrl,
                            apiKey = "k",
                            protocolConfig = """{"transport":"web_socket"}""",
                        ),
                    ),
                ).toList()
            }
            assertEquals(0, hits.get(), "WebSocket 未实现传输绝不得静默回退发 HTTP 请求")
            val failed = events.filterIsInstance<ChatStreamEvent.Failed>().single()
            assertTrue(failed.message.contains("WebSocket"), "got: ${failed.message}")
            assertEquals(false, failed.shouldRetry, "不支持的传输必须显式 shouldRetry=false 防止误重试")
            assertTrue(events.none { it is ChatStreamEvent.Done })
        }
    }

    @Test
    fun `反例：模型级 capabilityConfig dialect 指定 transport=web_socket 经 resolvedProfile fail-closed 且零 HTTP 请求`() {
        withSseServer("data: [DONE]\n\n") { baseUrl, hits ->
            val repo = ChatStreamRepositoryImpl(HttpClients(NetworkDebugInterceptor(NetworkLogStore())))
            val provider = Provider(
                id = "p-http-ok",
                name = "OpenAI Responses",
                type = ProviderType.OpenAIResponses,
                baseUrl = baseUrl,
                apiKey = "k",
                protocolConfig = "",
            )
            val model = ModelInfo(
                id = "m-ws",
                wireId = "gpt-5",
                name = "GPT-5 WS",
                providerId = provider.id,
                capabilityConfig = """{"dialect":{"transport":"web_socket"}}""",
            )
            val req = model.chatRequest(provider, listOf(PromptMessage("user", listOf("hello"))))
            val events = runBlocking { repo.stream(req).toList() }

            assertEquals(0, hits.get(), "模型级 WebSocket 配置绝不得静默回退发起 HTTP 请求")
            val failed = events.filterIsInstance<ChatStreamEvent.Failed>().single()
            assertTrue(failed.message.contains("WebSocket"), "got: ${failed.message}")
            assertEquals(false, failed.shouldRetry)
            assertTrue(events.none { it is ChatStreamEvent.Done })
        }
    }

    @Test
    fun `正反例：standalone steps 解析与 failed、cancelled、error 终态严格返回 Failed`() {
        val standalone = GeminiInteractionsStreamFormat.parseDelta(
            """{"steps":[{"type":"thought","text":"想"},{"type":"text","text":"答"}]}""",
        )
        assertEquals(
            listOf(ChatStreamEvent.ThinkingDelta("想"), ChatStreamEvent.TextDelta("答")),
            standalone,
        )

        val failedEvent = GeminiInteractionsStreamFormat.parseSseFrame(
            eventType = "interaction.completed",
            eventId = "e1",
            payload = """{"interaction":{"status":"failed","error":{"message":"Quota exceeded"}}}""",
        ).single()
        assertTrue(failedEvent is ChatStreamEvent.Failed && failedEvent.message.contains("Quota exceeded"))

        val cancelledEvent = GeminiInteractionsStreamFormat.parseSseFrame(
            eventType = "interaction.completed",
            eventId = "e2",
            payload = """{"interaction":{"status":"cancelled"}}""",
        ).single()
        assertTrue(cancelledEvent is ChatStreamEvent.Failed)

        val errorEvent = GeminiInteractionsStreamFormat.parseSseFrame(
            eventType = "error",
            eventId = "e3",
            payload = """{"error":{"message":"Invalid interaction"}}""",
        ).single()
        assertTrue(errorEvent is ChatStreamEvent.Failed && errorEvent.message.contains("Invalid interaction"))

        // WHATWG 默认事件名 "message" 归一化回落到 frame.type，不丢帧
        val messageNormalized = GeminiInteractionsStreamFormat.parseSseFrame(
            eventType = "message",
            eventId = "e4",
            payload = """{"type":"step.delta","delta":{"type":"text","text":"归一化命中"}}""",
        )
        assertEquals(listOf(ChatStreamEvent.TextDelta("归一化命中")), messageNormalized)

        // interaction.incomplete / interaction.cancelled 与非终态 incomplete 均不得伪造 Done
        val incompleteEv = GeminiInteractionsStreamFormat.parseSseFrame(
            eventType = "interaction.incomplete",
            eventId = "e5",
            payload = """{"interaction":{"incomplete_reason":"max_output_tokens"}}""",
        ).single()
        assertTrue(incompleteEv is ChatStreamEvent.Failed)
        val statusIncomplete = GeminiInteractionsStreamFormat.parseSseFrame(
            eventType = "interaction.status_update",
            eventId = "e6",
            payload = """{"interaction":{"status":"incomplete","incomplete_reason":"safety"}}""",
        ).single()
        assertTrue(statusIncomplete is ChatStreamEvent.Failed)
        val cancelledTop = GeminiInteractionsStreamFormat.parseSseFrame(
            eventType = "interaction.cancelled",
            eventId = "e7",
            payload = """{}""",
        ).single()
        assertTrue(cancelledTop is ChatStreamEvent.Failed)

        // 非 Claude 提供商配 XApiKey 且未设 anthropicVersion 时绝不注入 anthropic-version（对齐 Rust headers.rs）
        val nonClaudeXKey = Provider(
            id = "p-xkey",
            name = "Proxy",
            type = ProviderType.GeminiInteractions,
            apiKey = "k-123",
            protocolConfig = """{"authStyle":"x_api_key"}""",
        )
        val xHeaders = Auth.headersForProfile(nonClaudeXKey, DialectProfile.resolve(nonClaudeXKey))
        assertEquals("k-123", xHeaders["x-api-key"])
        assertTrue("anthropic-version" !in xHeaders)
    }
}
