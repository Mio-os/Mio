package com.mine.mio.core.server

import com.mine.mio.core.domain.repository.WebSearchRepository
import com.mine.mio.core.domain.repository.WebSearchSettingsRepository
import com.mine.mio.core.model.WebSearchConnection
import com.mine.mio.core.model.WebSearchEngine
import com.mine.mio.core.model.WebSearchQueryResult
import com.mine.mio.core.model.WebSearchService
import com.mine.mio.core.model.WebSearchSettings
import com.mine.mio.core.server.api.ApiError
import com.mine.mio.core.server.api.ServerProtocol
import com.mine.mio.core.server.api.WebSearchExecuteDto
import com.mine.mio.core.server.api.WebSearchSaveDto
import java.lang.reflect.Proxy
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class WebSearchRoutesTest {

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    @Test
    fun `web search routes reject malformed URLs with 400 and accept trimmed valid boundaries`() = runBlocking {
        val fakeSettings = InMemoryWebSearchSettingsRepo()
        val searchCalls = mutableListOf<WebSearchConnection>()
        val fakeSearch = WebSearchRepository { conn, query, _ ->
            searchCalls += conn
            WebSearchQueryResult(query = query)
        }
        val services = MioServerServices(
            providers = noopProxy(),
            models = noopProxy(),
            assistants = noopProxy(),
            sessions = noopProxy(),
            messages = noopProxy(),
            config = noopProxy(),
            selection = noopProxy(),
            webSearchSettings = fakeSettings,
            webSearch = fakeSearch,
        )
        val server = MioHttpServer(
            config = ServerConfig(host = "127.0.0.1", port = 0, token = "ws-tok"),
            services = services,
        ).start()

        try {
            val base = "http://127.0.0.1:${server.actualPort()}${ServerProtocol.API_PREFIX}"

            // 反例：SEARXNG 非法 URL 与非 SEARXNG 非法自定义 URL 均返 HTTP 400（绝不 500）且不落盘
            val badCases = listOf(
                Triple(WebSearchEngine.SEARXNG, "", "请填写 SearXNG 实例地址"),
                Triple(WebSearchEngine.SEARXNG, "   ", "请填写 SearXNG 实例地址"),
                Triple(WebSearchEngine.SEARXNG, "invalid-url", "SearXNG 实例地址 格式无效：必须是以 http:// 或 https:// 开头的完整地址"),
                Triple(WebSearchEngine.SEARXNG, "ftp://searx.example.com", "SearXNG 实例地址 格式无效：仅支持 http:// 或 https:// 协议（当前为 ftp://）"),
                Triple(WebSearchEngine.SEARXNG, "https://a b.com", "SearXNG 实例地址 格式无效：不能包含空格或换行"),
                Triple(WebSearchEngine.ZHIPU, "invalid-url", "搜索引擎实例地址 格式无效：必须是以 http:// 或 https:// 开头的完整地址"),
            )
            for ((idx, case) in badCases.withIndex()) {
                val (engine, badUrl, expectedMsg) = case
                val payload = ServerProtocol.json.encodeToString(
                    WebSearchSaveDto.serializer(),
                    WebSearchSaveDto(
                        service = WebSearchService(
                            id = "bad-$idx",
                            toolName = "ws_bad_$idx",
                            displayName = "Bad",
                            connection = WebSearchConnection(engine = engine, instanceUrl = badUrl),
                        ),
                        creating = true,
                    ),
                )
                http.newCall(
                    Request.Builder()
                        .url("$base/web-search/services")
                        .header("Authorization", "Bearer ws-tok")
                        .put(payload.toRequestBody(jsonMedia))
                        .build(),
                ).execute().use { resp ->
                    assertEquals(400, resp.code, "engine=$engine url=$badUrl")
                    val err = ServerProtocol.json.decodeFromString(ApiError.serializer(), resp.body.string())
                    assertEquals(expectedMsg, err.message)
                    assertFalse(err.message.contains("INVALID_WEB_SEARCH:"))
                }
            }
            assertTrue(fakeSettings.settings.value.services.isEmpty())

            // 反例：/web-search/query 非法 URL 返 HTTP 200 + results=[] + 清晰中文错误且不调下游 repo
            for ((engine, badUrl, expectedFrag) in listOf(
                Triple(WebSearchEngine.SEARXNG, "", "请填写 SearXNG 实例地址"),
                Triple(WebSearchEngine.SEARXNG, "invalid-url", "SearXNG 实例地址 格式无效"),
                Triple(WebSearchEngine.ZHIPU, "invalid-url", "搜索引擎实例地址 格式无效"),
            )) {
                val payload = ServerProtocol.json.encodeToString(
                    WebSearchExecuteDto.serializer(),
                    WebSearchExecuteDto(
                        connection = WebSearchConnection(engine = engine, instanceUrl = badUrl),
                        query = "mio",
                        limit = 5,
                    ),
                )
                http.newCall(
                    Request.Builder()
                        .url("$base/web-search/query")
                        .header("Authorization", "Bearer ws-tok")
                        .post(payload.toRequestBody(jsonMedia))
                        .build(),
                ).execute().use { resp ->
                    assertEquals(200, resp.code)
                    val res = ServerProtocol.json.decodeFromString(WebSearchQueryResult.serializer(), resp.body.string())
                    assertTrue(res.results.isEmpty())
                    assertTrue(res.error!!.contains(expectedFrag), "got ${res.error}")
                    assertFalse(res.error!!.contains("builder error"))
                }
            }
            assertTrue(searchCalls.isEmpty())

            // 正例：带首尾空白的 SEARXNG 与空 instanceUrl 的 ZHIPU 均返 HTTP 200 并裁剪落盘
            for (svc in listOf(
                WebSearchService("ok-searx", "searx_ok", "测试SearXNG", WebSearchConnection(WebSearchEngine.SEARXNG, instanceUrl = "  https://searx.example.com  ")),
                WebSearchService("ok-zhipu", "zhipu_ok", "智谱", WebSearchConnection(WebSearchEngine.ZHIPU, apiKey = "k", instanceUrl = "")),
            )) {
                val payload = ServerProtocol.json.encodeToString(
                    WebSearchSaveDto.serializer(),
                    WebSearchSaveDto(service = svc, creating = true),
                )
                http.newCall(
                    Request.Builder()
                        .url("$base/web-search/services")
                        .header("Authorization", "Bearer ws-tok")
                        .put(payload.toRequestBody(jsonMedia))
                        .build(),
                ).execute().use { resp ->
                    assertEquals(200, resp.code)
                }
            }
            val stored = fakeSettings.settings.value.services
            assertEquals(2, stored.size)
            assertEquals("https://searx.example.com", stored.first { it.id == "ok-searx" }.connection.instanceUrl)
            assertEquals("", stored.first { it.id == "ok-zhipu" }.connection.instanceUrl)
        } finally {
            server.stop()
        }
    }

    private class InMemoryWebSearchSettingsRepo : WebSearchSettingsRepository {
        override val settings = MutableStateFlow(WebSearchSettings())

        override suspend fun save(service: WebSearchService, creating: Boolean) {
            settings.value = settings.value.copy(
                services = settings.value.services.filterNot { it.id == service.id } + service,
            )
        }

        override suspend fun setServiceEnabled(id: String, enabled: Boolean) {
            settings.value = settings.value.copy(
                services = settings.value.services.map { if (it.id == id) it.copy(enabled = enabled) else it },
            )
        }

        override suspend fun remove(id: String) {
            settings.value = settings.value.copy(
                services = settings.value.services.filterNot { it.id == id },
            )
        }
    }

    private inline fun <reified T> noopProxy(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, _, _ ->
            error("Unexpected call to ${T::class.java.simpleName}")
        } as T
}
