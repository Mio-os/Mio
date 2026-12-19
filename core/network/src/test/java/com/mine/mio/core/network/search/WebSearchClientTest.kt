package com.mine.mio.core.network.search

import com.mine.mio.core.model.WebSearchConnection
import com.mine.mio.core.model.WebSearchEngine
import com.mine.mio.core.model.WebSearchEngine.BRAVE
import com.mine.mio.core.model.WebSearchEngine.DEEPSEEK
import com.mine.mio.core.model.WebSearchEngine.EXA
import com.mine.mio.core.model.WebSearchEngine.SEARXNG
import com.mine.mio.core.model.WebSearchEngine.ZHIPU
import com.mine.mio.core.network.debug.NetworkDebugInterceptor
import com.mine.mio.core.network.debug.NetworkLogStore
import com.mine.mio.core.network.http.HttpClients
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WebSearchClientTest {
    @Test
    fun `五渠请求只发查询参数和自身凭据`() {
        val query = "网页 a & b"
        val brave = searchRequest(WebSearchConnection(BRAVE, "key"), query, 3)!!
        assertEquals("GET", brave.method)
        assertEquals("api.search.brave.com", brave.url.host)
        assertEquals(query, brave.url.queryParameter("q"))
        assertEquals("3", brave.url.queryParameter("count"))
        assertEquals("key", brave.header("X-Subscription-Token"))
        val searx = searchRequest(WebSearchConnection(SEARXNG, "unused", "https://example.com/meta/"), query, 3)!!
        assertEquals("/meta/search", searx.url.encodedPath)
        assertEquals(query, searx.url.queryParameter("q"))
        assertEquals("json", searx.url.queryParameter("format"))
        assertNull(searx.header("Authorization"))
        val rows = listOf(
            Post(ZHIPU, "open.bigmodel.cn", "/api/paas/v4/web_search", "Authorization", "Bearer key", "search_query", "count"),
            Post(EXA, "api.exa.ai", "/search", "x-api-key", "key", "query", "numResults"),
            Post(DEEPSEEK, "api.deepseek.com", "/v1/tools/search", "Authorization", "Bearer key", "query", "count"),
        )
        rows.forEach { row ->
            val request = searchRequest(WebSearchConnection(row.engine, "key"), query, 3)!!
            val payload = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            val body = Json.parseToJsonElement(payload).jsonObject
            assertEquals("POST", request.method)
            assertEquals(row.host, request.url.host)
            assertEquals(row.path, request.url.encodedPath)
            assertEquals(row.credential, request.header(row.header))
            assertEquals(query, body.getValue(row.query).jsonPrimitive.content)
            assertEquals("3", body.getValue(row.count).jsonPrimitive.content)
        }
        assertNull(searchRequest(WebSearchConnection(SEARXNG, instanceUrl = "https://user:pass@example.com"), query, 3))
    }

    @Test
    fun `五渠结果映射保留来源并拒绝未知合同`() {
        val fixtures = mapOf(
            ZHIPU to """{"search_result":[{"title":"t","link":"https://example.com/a","content":"s","publish_date":"2026"}]}""",
            BRAVE to """{"web":{"results":[{"title":"t","url":"https://example.com/a","description":"s"}]}}""",
            EXA to """{"results":[{"title":"t","url":"https://example.com/a","highlights":["s"]}]}""",
            DEEPSEEK to """{"results":[{"title":"t","url":"https://example.com/a","snippet":"s"}]}""",
            SEARXNG to """{"results":[{"title":"t","url":"https://example.com/a","content":"s"}]}""",
        )
        fixtures.forEach { (engine, fixture) ->
            val result = parseSearchHits(engine, fixture, 1)!!.single()
            assertEquals("t", result.title)
            assertEquals("s", result.snippet)
            assertEquals("https://example.com/a", result.url)
            assertNull(parseSearchHits(engine, """{"error":{"message":"payment required"}}""", 1))
        }
        val filtered = parseSearchHits(SEARXNG, """{"results":[{"url":"javascript:alert(1)"},{"url":"https://example.com#x"},{"url":"https://example.com#y"}]}""", 3)
        assertEquals(listOf("https://example.com/"), filtered!!.map { it.url })
    }

    @Test
    fun `非法实例地址在发请求前即拦截返回清晰中文错误`() = runBlocking {
        val client = WebSearchClient(HttpClients(NetworkDebugInterceptor(NetworkLogStore())))
        val cases = listOf(
            WebSearchConnection(SEARXNG, instanceUrl = "") to "请填写 SearXNG 实例地址",
            WebSearchConnection(SEARXNG, instanceUrl = "invalid-url") to "SearXNG 实例地址 格式无效：必须是以 http:// 或 https:// 开头的完整地址",
            WebSearchConnection(SEARXNG, instanceUrl = "ftp://searx.example.com") to "SearXNG 实例地址 格式无效：仅支持 http:// 或 https:// 协议（当前为 ftp://）",
            WebSearchConnection(ZHIPU, apiKey = "k", instanceUrl = "invalid-url") to "搜索引擎实例地址 格式无效：必须是以 http:// 或 https:// 开头的完整地址",
        )
        for ((conn, expected) in cases) {
            val res = client.search(conn, "mio", 3)
            assertTrue(res.results.isEmpty())
            assertEquals(expected, res.error)
            assertFalse(res.error!!.contains("builder error"))
        }
    }

    @Test
    fun `协程取消时不得被 IOException 吞成假网络错误，必须传播 CancellationException`() = runBlocking {
        val accepted = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        ServerSocket(0).use { server ->
            val worker = thread(isDaemon = true) {
                runCatching {
                    server.accept().use {
                        accepted.complete(Unit)
                        release.await(10, TimeUnit.SECONDS)
                    }
                }
            }
            val client = WebSearchClient(HttpClients(NetworkDebugInterceptor(NetworkLogStore())))
            val conn = WebSearchConnection(SEARXNG, instanceUrl = "http://127.0.0.1:${server.localPort}")
            var caught: Throwable? = null
            val job = launch(Dispatchers.IO) {
                try {
                    client.search(conn, "cancel-probe", 3)
                } catch (t: Throwable) {
                    caught = t
                    throw t
                }
            }
            try {
                withTimeout(5_000) { accepted.await() }
                job.cancel()
                withTimeout(5_000) { job.join() }
                assertTrue(caught is CancellationException, "取消必须抛出 CancellationException，实际：$caught")
            } finally {
                release.countDown()
                worker.join(2_000)
            }
        }
    }

    @Test
    fun `真实网络断开仍映射为友好中文网络错误`() = runBlocking {
        ServerSocket(0).use { server ->
            val worker = thread(isDaemon = true) {
                runCatching { server.accept().close() }
            }
            val client = WebSearchClient(HttpClients(NetworkDebugInterceptor(NetworkLogStore())))
            val conn = WebSearchConnection(SEARXNG, instanceUrl = "http://127.0.0.1:${server.localPort}")
            val res = client.search(conn, "io-fail", 3)
            worker.join(2_000)
            assertTrue(res.results.isEmpty())
            assertEquals("搜索网络连接失败或超时", res.error)
        }
    }

    private data class Post(
        val engine: WebSearchEngine, val host: String, val path: String, val header: String,
        val credential: String, val query: String, val count: String,
    )
}
