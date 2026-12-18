package com.mine.mio.core.network.embedding

import com.mine.mio.core.domain.repository.RerankRepository
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.RerankHit
import com.mine.mio.core.network.http.HttpClients
import com.mine.mio.core.network.http.readUtf8Bounded
import com.mine.mio.core.network.transport.Auth
import com.mine.mio.core.network.transport.Endpoint
import com.mine.mio.core.network.transport.HttpFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

// 排序（精排）客户端：POST {base}/rerank（Jina / SiliconFlow 同款格式）；失败抛异常，调用方降级纯向量结果
class RerankRepositoryImpl private constructor(
    private val client: OkHttpClient,
    @Suppress("UNUSED_PARAMETER") directClient: Unit,
) : RerankRepository {

    // 共享连接池派生：建连/写沿用基座，读超时同嵌入侧放宽到 60s
    constructor(http: HttpClients) : this(http.derived(readTimeoutSeconds = 60), Unit)

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun rerank(
        provider: Provider,
        modelName: String,
        query: String,
        documents: List<String>,
        topN: Int,
    ): List<RerankHit> = withContext(Dispatchers.IO) {
        require(documents.isNotEmpty()) { "排序文档为空" }
        if (provider.type != ProviderType.OpenAI) error("排序仅支持 OpenAI 兼容提供商（当前：${provider.type.name}）")
        val body = buildJsonObject {
            put("model", modelName)
            put("query", query)
            put("documents", buildJsonArray { documents.forEach { add(it) } })
            put("top_n", topN)
        }
        val response = post("${Endpoint.baseUrl(provider)}/rerank", provider, body, label = "排序")
        val results = response["results"]?.jsonArray ?: error(
            HttpFailure.extractErrorDetail(response.toString())?.let { "排序响应异常：$it" }
                ?: "排序响应缺少 results 字段",
        )
        results.mapNotNull { item ->
            val obj = item.jsonObject
            val index = obj["index"]?.jsonPrimitive?.int ?: return@mapNotNull null
            val score = obj["relevance_score"]?.jsonPrimitive?.content?.toFloat() ?: return@mapNotNull null
            RerankHit(index = index, relevanceScore = score)
        }.sortedByDescending { it.relevanceScore }
    }

    // 执行 POST，非 2xx 抛异常；[label] 只影响错误文案前缀，业务字段解析留在本能力内
    private fun post(url: String, provider: Provider, payload: JsonObject, label: String): JsonObject =
        client.newCall(
            Request.Builder()
                .url(url)
                .apply { Auth.headers(provider).forEach { (k, v) -> addHeader(k, v) } }
                .post(json.encodeToString(JsonObject.serializer(), payload).toRequestBody("application/json".toMediaType()))
                .build(),
        ).execute().use { response ->
            if (!response.isSuccessful) {
                val errBody = runCatching { response.peekBody(ERROR_BODY_CAP_BYTES).string() }.getOrDefault("")
                error("$label：${HttpFailure.format(response.code, errBody)}")
            }
            val text = response.body.readUtf8Bounded(MAX_RESPONSE_BODY_BYTES, label)
            runCatching { json.parseToJsonElement(text).jsonObject }
                .getOrElse { error("$label 返回内容格式异常（非有效 JSON，请检查基础地址）") }
        }

    internal companion object {
        const val ERROR_BODY_CAP_BYTES = 64L * 1024L
        const val MAX_RESPONSE_BODY_BYTES = 8L * 1024 * 1024
        fun withClient(client: OkHttpClient): RerankRepositoryImpl =
            RerankRepositoryImpl(client, Unit)
    }
}
