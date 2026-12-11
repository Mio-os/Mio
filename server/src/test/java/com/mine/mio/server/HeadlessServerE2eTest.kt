package com.mine.mio.server

import com.mine.mio.core.domain.tool.WORKENV_TOOL_ID
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.DEFAULT_ASSISTANT_ID
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.SessionTimeline
import com.mine.mio.core.server.api.NewChatDto
import com.mine.mio.core.server.api.RunViewDto
import com.mine.mio.core.server.api.SendChatDto
import com.mine.mio.core.server.api.SendChatResponseDto
import com.mine.mio.core.server.api.ServerInfoResponse
import com.mine.mio.core.server.api.ServerProtocol
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.jupiter.api.io.TempDir

class HeadlessServerE2eTest {

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    @Test
    fun `cli persists generated identity and parses flags`(@TempDir tempDir: File) {
        val opts = ServerCli.parse(arrayOf("--data-dir", tempDir.absolutePath, "--port", "9999", "--name", "MyBox"))
        assertEquals(9999, opts.port)
        assertEquals("MyBox", opts.explicitName)

        val first = ServerCli.resolveIdentity(opts)
        assertTrue(first.generatedNow)
        assertTrue(first.state.token.length >= 32)
        assertTrue(first.stateFile.isFile)

        val second = ServerCli.resolveIdentity(opts)
        assertEquals(first.state.nodeId, second.state.nodeId)
        assertEquals(first.state.token, second.state.token)
    }

    @Test
    fun `live headless server executes workenv tool and persists across cold restart`(@TempDir tempDir: File) = runBlocking {
        val llmTurns = AtomicInteger(0)
        var secondTurnBody = ""
        val mockLlm = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        mockLlm.createContext("/v1/chat/completions") { exchange ->
            val requestBody = exchange.requestBody.readBytes().decodeToString()
            val turn = llmTurns.incrementAndGet()
            val sseBody = if (turn == 1) {
                val argsJson = """{\"path\":\"hello.txt\",\"content\":\"Hello from headless Mio server!\"}"""
                buildString {
                    append("""data: {"id":"c1","choices":[{"index":0,"delta":{"role":"assistant","tool_calls":[{"index":0,"id":"call_1","type":"function","function":{"name":"workenv_write_file","arguments":"$argsJson"}}]},"finish_reason":null}]}""")
                    append("\n\n")
                    append("""data: {"id":"c1","choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}""")
                    append("\n\n")
                    append("data: [DONE]\n\n")
                }
            } else {
                secondTurnBody = requestBody
                buildString {
                    append("""data: {"id":"c2","choices":[{"index":0,"delta":{"role":"assistant","content":"Done! File written."},"finish_reason":null}]}""")
                    append("\n\n")
                    append("""data: {"id":"c2","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}""")
                    append("\n\n")
                    append("data: [DONE]\n\n")
                }
            }
            val bytes = sseBody.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        mockLlm.start()

        val token = "e2e-secret-token"
        val options = ServerLaunchOptions(
            dataDir = tempDir,
            host = "127.0.0.1",
            port = 0,
            explicitToken = token,
            explicitName = "WindowsTestNode",
        )

        var createdSessionId = ""
        try {
            HeadlessMioServer.start(options).use { server ->
                // Smoke-resolve core DI graph roots upfront so any missing binding surfaces clearly.
                server.koin.get<com.mine.mio.core.domain.tool.ToolCatalog>()
                server.koin.get<com.mine.mio.core.domain.tool.PluginHostApi>()
                val base = "http://127.0.0.1:${server.actualPort()}/api/v1"
                fun req(path: String) = Request.Builder().url("$base$path").header("Authorization", "Bearer $token")

                val info = http.newCall(req("/info").get().build()).execute().use { resp ->
                    assertEquals(200, resp.code)
                    ServerProtocol.json.decodeFromString<ServerInfoResponse>(resp.body.string())
                }
                assertEquals("WindowsTestNode", info.name)
                assertTrue(info.capabilities.contains("workenv"))

                val provider = Provider(
                    id = "p-mock",
                    name = "MockOpenAI",
                    type = ProviderType.OpenAI,
                    baseUrl = "http://127.0.0.1:${mockLlm.address.port}/v1",
                    apiKey = "sk-mock-secret",
                    path = "/chat/completions",
                )
                http.newCall(
                    req("/providers/p-mock").put(ServerProtocol.json.encodeToString(provider).toRequestBody(jsonMedia)).build(),
                ).execute().use { assertEquals(200, it.code) }

                val model = ModelInfo(
                    id = "m-mock",
                    wireId = "mock-gpt",
                    name = "Mock GPT",
                    providerId = "p-mock",
                    type = ModelType.CHAT,
                )
                http.newCall(
                    req("/models/m-mock").put(ServerProtocol.json.encodeToString(model).toRequestBody(jsonMedia)).build(),
                ).execute().use { assertEquals(200, it.code) }

                val assistant = Assistant(
                    id = DEFAULT_ASSISTANT_ID,
                    name = "Headless Assistant",
                    avatar = "",
                )
                http.newCall(
                    req("/assistants/$DEFAULT_ASSISTANT_ID").put(
                        ServerProtocol.json.encodeToString(assistant).toRequestBody(jsonMedia),
                    ).build(),
                ).execute().use { assertEquals(200, it.code) }

                // 二层配置直通（GLOBAL -> SESSION）：在全局配置启用 workenv 工具组，供新建会话自动继承。
                val globalConfig = com.mine.mio.core.model.SessionConfig(
                    localTools = listOf(com.mine.mio.core.domain.tool.WORKENV_TOOL_ID),
                )
                http.newCall(
                    req("/config").put(
                        ServerProtocol.json.encodeToString(globalConfig).toRequestBody(jsonMedia),
                    ).build(),
                ).execute().use { assertEquals(200, it.code) }

                val sendResp = http.newCall(
                    req("/sessions/send").post(
                        ServerProtocol.json.encodeToString(
                            SendChatDto(
                                sessionId = null,
                                newChat = NewChatDto(assistantId = DEFAULT_ASSISTANT_ID, modelId = "m-mock"),
                                parts = listOf(ChatMessagePart.Text("Write hello.txt")),
                                requestId = "e2e-req-1",
                            ),
                        ).toRequestBody(jsonMedia),
                    ).build(),
                ).execute().use { resp ->
                    assertEquals(200, resp.code)
                    ServerProtocol.json.decodeFromString<SendChatResponseDto>(resp.body.string())
                }
                assertTrue(sendResp.accepted)
                createdSessionId = sendResp.sessionId

                var finalRun: RunViewDto? = null
                repeat(100) {
                    val run = http.newCall(req("/runs/${sendResp.runId}").get().build()).execute().use { resp ->
                        assertEquals(200, resp.code)
                        ServerProtocol.json.decodeFromString<RunViewDto>(resp.body.string())
                    }
                    finalRun = run
                    if (run.state in setOf("COMPLETED", "FAILED", "CANCELLED")) return@repeat
                    delay(100)
                }
                assertEquals(
                    "COMPLETED",
                    finalRun?.state,
                    "Expected run to complete, got=$finalRun, llmTurns=${llmTurns.get()}",
                )
                assertEquals(2, llmTurns.get(), "Expected 2 LLM rounds (tool call + final reply)")
                assertTrue(secondTurnBody.contains("hello.txt"), "Expected tool result in second turn request: $secondTurnBody")

                val timeline = http.newCall(req("/sessions/$createdSessionId/messages").get().build()).execute().use { resp ->
                    assertEquals(200, resp.code)
                    ServerProtocol.json.decodeFromString<SessionTimeline>(resp.body.string())
                }
                val assistantTexts = timeline.messages.flatMap { it.parts }.filterIsInstance<ChatMessagePart.Text>().map { it.content }
                assertTrue(assistantTexts.any { it.contains("Done! File written.") }, "Expected final reply in timeline: $assistantTexts")

                val writtenFile = tempDir.walkTopDown().firstOrNull { it.isFile && it.name == "hello.txt" }
                assertTrue(writtenFile != null, "Expected write_file tool to create hello.txt inside dataDir")
                assertEquals("Hello from headless Mio server!", writtenFile.readText())
            }

            // Cold restart on the exact same dataDir: verify provider, session, and messages persist!
            HeadlessMioServer.start(options).use { restarted ->
                val base = "http://127.0.0.1:${restarted.actualPort()}/api/v1"
                fun req(path: String) = Request.Builder().url("$base$path").header("Authorization", "Bearer $token")

                val restoredProvider = http.newCall(req("/providers/p-mock").get().build()).execute().use { resp ->
                    assertEquals(200, resp.code)
                    ServerProtocol.json.decodeFromString<Provider>(resp.body.string())
                }
                assertEquals("sk-mock-secret", restoredProvider.apiKey)

                val restoredTimeline = http.newCall(req("/sessions/$createdSessionId/messages").get().build()).execute().use { resp ->
                    assertEquals(200, resp.code)
                    ServerProtocol.json.decodeFromString<SessionTimeline>(resp.body.string())
                }
                assertTrue(
                    restoredTimeline.messages.flatMap { it.parts }.filterIsInstance<ChatMessagePart.Text>().any {
                        it.content.contains("Done! File written.")
                    },
                    "Expected persisted assistant message after cold restart",
                )
            }
        } finally {
            mockLlm.stop(0)
        }
    }
}
