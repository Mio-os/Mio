package com.mine.mio.core.network.search

import com.mine.mio.core.domain.repository.WebSearchRepository
import com.mine.mio.core.model.WebSearchConnection
import com.mine.mio.core.model.WebSearchEngine
import com.mine.mio.core.model.WebSearchHit
import com.mine.mio.core.model.WebSearchQueryResult
import com.mine.mio.core.model.validateWebSearchInstanceUrl
import com.mine.mio.core.network.http.HttpClients
import com.mine.mio.core.network.util.jsonObjectOrNull
import com.mine.mio.core.network.util.jsonPrimitiveOrNull
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

internal class WebSearchClient(http: HttpClients) : WebSearchRepository {
    private val client = http.derived(15) {
        callTimeout(20, TimeUnit.SECONDS)
        retryOnConnectionFailure(false)
        followRedirects(false)
    }

    override suspend fun search(connection: WebSearchConnection, query: String, limit: Int): WebSearchQueryResult =
        withContext(Dispatchers.IO) {
            val urlError = validateWebSearchInstanceUrl(connection.engine, connection.instanceUrl)
            if (urlError != null) {
                return@withContext WebSearchQueryResult(query, error = urlError)
            }
            val cleanConn = connection.copy(instanceUrl = connection.instanceUrl.trim())
            val request = searchRequest(cleanConn, query, limit)
                ?: return@withContext WebSearchQueryResult(query, error = "搜索服务配置无效")
            val call = client.newCall(request)
            coroutineScope {
                val watchdog = launch(start = CoroutineStart.UNDISPATCHED) {
                    try { awaitCancellation() } finally { call.cancel() }
                }
                try {
                    call.execute().use { response ->
                        if (!response.isSuccessful) {
                            return@use WebSearchQueryResult(query, error = searchHttpError(response.code))
                        }
                        val source = response.body?.source()
                        if (source == null || source.request(MAX_RESPONSE_BYTES + 1)) {
                            return@use WebSearchQueryResult(query, error = "搜索响应为空或超过大小限制")
                        }
                        val hits = parseSearchHits(connection.engine, source.readUtf8(), limit)
                        WebSearchQueryResult(query, hits.orEmpty(), if (hits == null) "搜索响应格式错误" else null)
                    }
                } catch (_: IOException) {
                    currentCoroutineContext().ensureActive()
                    WebSearchQueryResult(query, error = "搜索网络连接失败或超时")
                } finally {
                    watchdog.cancel()
                }
            }
        }

    private companion object {
        const val MAX_RESPONSE_BYTES = 512L * 1024
    }
}

internal fun searchRequest(connection: WebSearchConnection, query: String, limit: Int): Request? {
    if (!connection.configured) return null
    val request = Request.Builder().header("Accept", "application/json")
    val key = connection.apiKey.trim()
    return when (connection.engine) {
        WebSearchEngine.BRAVE -> request
            .url("https://api.search.brave.com/res/v1/web/search".toHttpUrl().newBuilder()
                .addQueryParameter("q", query).addQueryParameter("count", limit.toString()).build())
            .header("X-Subscription-Token", key).build()
        WebSearchEngine.SEARXNG -> {
            val base = connection.instanceUrl.trim().toHttpUrlOrNull() ?: return null
            if (base.username.isNotEmpty() || base.password.isNotEmpty() || base.query != null || base.fragment != null) return null
            request.url(base.newBuilder()
                .encodedPath(base.encodedPath.trimEnd('/') + "/search")
                .addQueryParameter("q", query).addQueryParameter("format", "json").build()).build()
        }
        WebSearchEngine.ZHIPU -> request.jsonPost(
            "https://open.bigmodel.cn/api/paas/v4/web_search", "Authorization", "Bearer $key",
            buildJsonObject { put("search_engine", connection.zhipuEngine.trim()); put("search_query", query); put("count", limit) },
        )
        WebSearchEngine.EXA -> request.jsonPost(
            "https://api.exa.ai/search", "x-api-key", key,
            buildJsonObject {
                put("query", query)
                put("numResults", limit)
                put("contents", buildJsonObject {
                    put("highlights", buildJsonObject { put("maxCharacters", 350) })
                })
            },
        )
        WebSearchEngine.DEEPSEEK -> request.jsonPost(
            "https://api.deepseek.com/v1/tools/search", "Authorization", "Bearer $key",
            buildJsonObject { put("query", query); put("count", limit) },
        )
    }
}

private fun Request.Builder.jsonPost(url: String, header: String, value: String, body: JsonObject): Request =
    url(url).header(header, value).post(body.toString().toRequestBody("application/json".toMediaType())).build()

internal fun parseSearchHits(engine: WebSearchEngine, payload: String, limit: Int): List<WebSearchHit>? {
    val obj = runCatching { Json.parseToJsonElement(payload).jsonObjectOrNull }.getOrNull() ?: return null
    if (obj["error"] != null) return null
    val rows = when (engine) {
        WebSearchEngine.BRAVE -> {
            val web = obj["web"] ?: return if (obj.field("type") == "search") emptyList() else null
            web.jsonObjectOrNull?.get("results")
        }
        WebSearchEngine.ZHIPU -> obj["search_result"]
        else -> obj["results"]
    } as? JsonArray ?: return null
    return rows.asSequence().mapNotNull { it.jsonObjectOrNull }
        .mapNotNull { row -> searchHit(engine, row) }.distinctBy(WebSearchHit::url).take(limit).toList()
}

private fun searchHit(engine: WebSearchEngine, row: JsonObject): WebSearchHit? {
    val url = row.field(if (engine == WebSearchEngine.ZHIPU) "link" else "url")?.toHttpUrlOrNull() ?: return null
    if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.toString().length > 850) return null
    val snippet = when (engine) {
        WebSearchEngine.BRAVE -> row.field("description")
        WebSearchEngine.ZHIPU, WebSearchEngine.SEARXNG -> row.field("content")
        WebSearchEngine.DEEPSEEK -> row.field("snippet")
        WebSearchEngine.EXA -> (row["highlights"] as? JsonArray)?.firstOrNull()?.jsonPrimitiveOrNull?.contentOrNull
    }.orEmpty()
    val date = when (engine) {
        WebSearchEngine.DEEPSEEK -> row.field("date")
        WebSearchEngine.ZHIPU -> row.field("publish_date")
        WebSearchEngine.BRAVE -> row.field("page_age")
        else -> row.field("publishedDate")
    }
    return WebSearchHit(
        row.field("title").orEmpty().take(140), url.newBuilder().fragment(null).build().toString(),
        snippet.take(360), date?.take(40),
    )
}

private fun JsonObject.field(name: String): String? = this[name]?.jsonPrimitiveOrNull?.contentOrNull

private fun searchHttpError(code: Int): String = when (code) {
    401, 403 -> "搜索服务拒绝请求（HTTP $code），请检查凭据或实例权限"
    402 -> "搜索服务余额不足（HTTP 402）"
    429 -> "搜索服务已限流（HTTP 429）"
    else -> "搜索服务请求失败（HTTP $code）"
}
