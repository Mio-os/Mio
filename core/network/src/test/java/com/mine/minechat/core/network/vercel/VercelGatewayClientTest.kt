package com.mine.minechat.core.network.vercel

import com.mine.minechat.core.domain.debug.HttpCaptureGate
import com.mine.minechat.core.domain.repository.ToolSettingsRepository
import com.mine.minechat.core.domain.tool.VercelGatewayResult
import com.mine.minechat.core.domain.tool.VercelGatewayResult.Failure
import com.mine.minechat.core.network.debug.NetworkDebugInterceptor
import com.mine.minechat.core.network.debug.NetworkLogStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class VercelGatewayClientTest {
    @Test
    fun `两项工具固定路由并按调用读取已保存 Key`() = runBlocking {
        val seen = mutableListOf<Request>()
        val settings = Settings()
        val client = VercelGatewayClient(settings, OkHttpClient.Builder().addInterceptor { chain ->
            seen.add(chain.request())
            reply(chain.request(), 200, responseJson("1"))
        }.build())

        assertEquals(Failure.NOT_CONFIGURED, client.search("未配置"))
        settings.setVercelGatewayApiKey("first-token")
        assertEquals(VercelGatewayResult.Success("整理正文"), client.search("查询 新闻"))
        settings.setVercelGatewayApiKey("second-token")
        assertEquals(VercelGatewayResult.Success("整理正文"), client.fetch("https://example.com/page"))

        assertEquals(listOf("Bearer first-token", "Bearer second-token"), seen.map { it.header("Authorization") })
        val search = checkRequest(seen[0], "vercel:deepseek_search")
        assertEquals("查询 新闻", search.getValue("query").jsonPrimitive.content)
        assertEquals("5", search.getValue("count").jsonPrimitive.content)
        val fetch = checkRequest(seen[1], "vercel:deepseek_fetch")
        assertEquals(setOf("url"), fetch.keys)
        assertEquals("https://example.com/page", fetch.getValue("url").jsonPrimitive.content)
    }

    @Test
    fun `有正文但缺工具证据时返回失败`() {
        for (counts in listOf("null", "0", """{"other_tool":1}""")) {
            assertEquals(Failure.UNCONFIRMED_EXECUTION, parseGatewayResponse(responseJson(counts), DeepSeekGatewayTool.SEARCH))
        }
        assertEquals(Failure.INVALID_RESPONSE, parseGatewayResponse("<html>", DeepSeekGatewayTool.FETCH))
        val body = responseJson("""{"deepseek_fetch":1}""", annotations = """, "annotations": [
            {"type":"url_citation","url_citation":{"url":"https://example.com/page"}},
            {"type":"url_citation","url_citation":{"url":"javascript:invalid"}}
        ]""")
        val result = parseGatewayResponse(body, DeepSeekGatewayTool.FETCH)
        assertEquals(VercelGatewayResult.Success("整理正文", listOf("https://example.com/page")), result)
    }

    @Test
    fun `错误回执只保留分类且抓包遮蔽凭据与原始错误`() = runBlocking {
        val settings = Settings("secret-gateway-token")
        val logs = NetworkLogStore()
        val gate = HttpCaptureGate(enabled = true)
        val transport = OkHttpClient.Builder()
            .addInterceptor(NetworkDebugInterceptor(logs, gate))
            .addInterceptor { chain -> reply(chain.request(), 403, "{\"error\":\"secret-gateway-token\"}") }
            .build()
        val client = VercelGatewayClient(settings, transport)
        assertEquals(Failure.ACCESS, client.search("测试"))
        val entry = logs.entries.first().single()
        assertEquals(403, entry.responseCode)
        assertNull(entry.responseBody)
        assertFalse(entry.requestHeaders.values.any { it.contains("secret-gateway-token") })
        assertFalse(logs.openRequestBody(entry.id).bufferedReader().use { it.readText() }.contains("secret-gateway-token"))
    }

    @Test
    fun `取消工具调用会取消在途 HTTP`() = runBlocking {
        val started = CompletableDeferred<Call>()
        val release = CountDownLatch(1)
        val transport = OkHttpClient.Builder().addInterceptor { chain ->
            started.complete(chain.call())
            release.await(5, TimeUnit.SECONDS)
            reply(chain.request(), 200, responseJson("1"))
        }.build()
        val client = VercelGatewayClient(Settings("token"), transport)
        val pending = async { client.fetch("https://example.com/page") }
        try {
            val call = withTimeout(5_000) { started.await() }
            pending.cancelAndJoin()
            assertTrue(call.isCanceled())
        } finally {
            release.countDown()
        }
    }

    private fun checkRequest(request: Request, tool: String): kotlinx.serialization.json.JsonObject {
        assertEquals("https://ai-gateway.vercel.sh/v1/chat/completions", request.url.toString())
        val json = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
        assertFalse(json.contains("token" + "\""))
        val payload = Json.parseToJsonElement(json).jsonObject
        assertEquals("alibaba/qwen3.7-flash", payload.getValue("model").jsonPrimitive.content)
        assertEquals("none", payload.getValue("reasoning").jsonObject.getValue("effort").jsonPrimitive.content)
        assertEquals("required", payload.getValue("tool_choice").jsonPrimitive.content)
        val definition = payload.getValue("tools").jsonArray.single().jsonObject
        assertEquals(tool, definition.getValue("type").jsonPrimitive.content)
        return definition.getValue("config").jsonObject
    }

    private fun reply(request: Request, status: Int, json: String) = Response.Builder()
        .request(request).protocol(Protocol.HTTP_1_1).message("Fixture").code(status)
        .header("Content-Type", "application/json")
        .body(json.toResponseBody("application/json".toMediaType())).build()

    private fun responseJson(counts: String, annotations: String = "") = """
        {"choices":[{"message":{"content":"整理正文",
        "provider_metadata":{"gateway":{"gatewayToolCalls":$counts}}$annotations}}]}
    """.trimIndent()

    private class Settings(key: String = "") : ToolSettingsRepository {
        override val vercelGatewayApiKey = MutableStateFlow(key)
        override suspend fun setVercelGatewayApiKey(apiKey: String) { vercelGatewayApiKey.value = apiKey }
        override val hanimeCookie = MutableStateFlow("")
        override val mcpLongTaskServerIds = MutableStateFlow(emptySet<String>())
        override suspend fun setHanimeCookie(cookie: String) = Unit
        override suspend fun setMcpLongTask(serverId: String, enabled: Boolean) = Unit
    }
}
