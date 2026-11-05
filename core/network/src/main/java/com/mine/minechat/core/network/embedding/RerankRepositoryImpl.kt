package com.mine.minechat.core.network.embedding

import com.mine.minechat.core.domain.repository.RerankRepository
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.RerankHit
import com.mine.minechat.core.network.http.HttpClients
import com.mine.minechat.core.network.transport.Auth
import com.mine.minechat.core.network.transport.Endpoint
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
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

// 排序（精排）客户端：POST {base}/rerank（Jina / SiliconFlow 同款格式）；失败抛异常，调用方降级纯向量结果
class RerankRepositoryImpl(
    http: HttpClients,
) : RerankRepository {

    // 共享连接池派生：建连/写沿用基座，读超时同嵌入侧放宽到 60s
    private val client = http.derived(readTimeoutSeconds = 60)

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
        val results = response["results"]?.jsonArray ?: error("排序响应缺 results：${response.toString().take(200)}")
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
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) error("$label 请求失败 ${response.code}：${text.take(400)}")
            runCatching { json.parseToJsonElement(text).jsonObject }
                .getOrElse { error("$label 返回非 JSON（地址可能不对）：${text.take(200)}") }
        }
}
