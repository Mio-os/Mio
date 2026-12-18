package com.mine.mio.core.network.embedding

import com.mine.mio.core.domain.repository.EmbeddingInputType
import com.mine.mio.core.domain.repository.EmbeddingRepository
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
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

// 文本嵌入客户端：OpenAI 兼容 POST {base}/embeddings；响应按 index 排序取回，非 2xx/非 JSON 抛友好异常
class EmbeddingRepositoryImpl private constructor(
    private val client: OkHttpClient,
    @Suppress("UNUSED_PARAMETER") directClient: Unit,
) : EmbeddingRepository {

    // 共享连接池派生：建连/写沿用基座，批量嵌入读超时放宽到 60s
    constructor(http: HttpClients) : this(http.derived(readTimeoutSeconds = 60), Unit)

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
        val data = response["data"]?.jsonArray ?: error(
            HttpFailure.extractErrorDetail(response.toString())?.let { "嵌入响应异常：$it" }
                ?: "嵌入响应缺少 data 字段",
        )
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
        const val MAX_RESPONSE_BODY_BYTES = 32L * 1024 * 1024
        fun withClient(client: OkHttpClient): EmbeddingRepositoryImpl =
            EmbeddingRepositoryImpl(client, Unit)
    }
}
