package com.mine.minechat.core.network.search

import com.mine.minechat.core.model.WebSearchConnection
import com.mine.minechat.core.model.WebSearchEngine
import com.mine.minechat.core.model.WebSearchEngine.BRAVE
import com.mine.minechat.core.model.WebSearchEngine.DEEPSEEK
import com.mine.minechat.core.model.WebSearchEngine.EXA
import com.mine.minechat.core.model.WebSearchEngine.SEARXNG
import com.mine.minechat.core.model.WebSearchEngine.ZHIPU
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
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

    private data class Post(
        val engine: WebSearchEngine, val host: String, val path: String, val header: String,
        val credential: String, val query: String, val count: String,
    )
}
