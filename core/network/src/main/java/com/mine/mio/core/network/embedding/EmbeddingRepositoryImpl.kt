package com.mine.mio.core.network.embedding

import com.mine.mio.core.domain.repository.EmbeddingInputType
import com.mine.mio.core.domain.repository.EmbeddingRepository
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.network.http.HttpClients
import com.mine.mio.core.network.transport.Auth
import com.mine.mio.core.network.transport.Endpoint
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

// 文本嵌入客户端：OpenAI 兼容 POST {base}/embeddings；响应按 index 排序取回，非 2xx/非 JSON 抛友好异常
class EmbeddingRepositoryImpl(
    http: HttpClients,
) : EmbeddingRepository {

    // 共享连接池派生：建连/写沿用基座，批量嵌入读超时放宽到 60s
    private val client = http.derived(readTimeoutSeconds = 60)

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun embed(
        provider: Provider,
        modelName: String,
        texts: List<String>,
        dimensions: Int?,
    ): List<FloatArray> = embed(provider, modelName, texts, dimensions, inputType = null)

    override suspend fun embed(
        provider: Provider,
        modelName: String,
        texts: List<String>,
        dimensions: Int?,
        inputType: EmbeddingInputType?,
    ): List<FloatArray> = withContext(Dispatchers.IO) {
        require(texts.isNotEmpty()) { "嵌入文本为空" }
        if (provider.type != ProviderType.OpenAI) error("嵌入仅支持 OpenAI 兼容提供商（当前：${provider.type.name}）")
        val url = "${Endpoint.baseUrl(provider)}/embeddings"
        val proactiveAsymmetric = needsAsymmetricInputType(provider.baseUrl, modelName)
        val effectiveRole = inputType ?: EmbeddingInputType.PASSAGE
        val body = buildEmbeddingPayload(modelName, texts, dimensions, effectiveRole.takeIf { proactiveAsymmetric }, truncateEnd = proactiveAsymmetric)
        val response = try {
            post(url, provider, body, label = "嵌入")
        } catch (err: Exception) {
            val msg = err.message.orEmpty().lowercase()
            if (!proactiveAsymmetric && msg.contains("400") && msg.contains("input_type")) {
                post(url, provider, buildEmbeddingPayload(modelName, texts, dimensions, effectiveRole, truncateEnd = false), label = "嵌入")
            } else {
                throw err
            }
        }
        val data = response["data"]?.jsonArray ?: error("嵌入响应缺 data：${response.toString().take(200)}")
        data.sortedBy { it.jsonObject["index"]?.jsonPrimitive?.int ?: 0 }
            .map { item ->
                item.jsonObject["embedding"]?.jsonArray?.map { it.jsonPrimitive.content.toFloat() }?.toFloatArray()
                    ?: error("嵌入响应缺 embedding 向量")
            }
    }

    private fun buildEmbeddingPayload(
        modelName: String,
        texts: List<String>,
        dimensions: Int?,
        inputType: EmbeddingInputType?,
        truncateEnd: Boolean,
    ): JsonObject = buildJsonObject {
        put("model", modelName)
        put("input", buildJsonArray { texts.forEach { add(it) } })
        if (dimensions != null) put("dimensions", dimensions)
        if (inputType != null) put("input_type", inputType.wireValue)
        if (truncateEnd) put("truncate", "END")
    }

    private fun needsAsymmetricInputType(baseUrl: String, modelName: String): Boolean {
        val url = baseUrl.lowercase()
        val model = modelName.lowercase()
        return "nvidia.com" in url || model.startsWith("nvidia/") || "nv-embed" in model || "nemotron" in model
    }

    // 执行 POST，非 2xx 抛异常；[label] 只影响错误文案前缀，业务字段解析留在各能力内
    private fun post(url: String, provider: Provider, payload: JsonObject, label: String): JsonObject =
        client.newCall(
            Request.Builder()
                .url(url)
                .apply { Auth.headers(provider).forEach { (k, v) -> addHeader(k, v) } }
                .post(json.encodeToString(JsonObject.serializer(), payload).toRequestBody("application/json".toMediaType()))
                .build(),
        ).execute().use { response ->
            val text = response.body.string()
            if (!response.isSuccessful) error("$label 请求失败 ${response.code}：${text.take(400)}")
            runCatching { json.parseToJsonElement(text).jsonObject }
                .getOrElse { error("$label 返回非 JSON（地址可能不对）：${text.take(200)}") }
        }
}
