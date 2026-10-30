package com.mine.minechat.core.network.embedding

import com.mine.minechat.core.domain.repository.EmbeddingRepository
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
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

/**
 * 文本嵌入客户端实现：OpenAI 兼容 POST {base}/embeddings（拍板 5：一期仅此格式）。
 * 请求体 {model, input: [...], dimensions?}——[dimensions] 为 null 不写键（库配置「向量维度」默认空）。
 * 响应 data[].embedding 按 index 排序取回，保证与入参文本顺序一致；非 2xx / 非 JSON 抛友好异常
 * （调用方 runCatching 转文档 FAILED + failReason），套路对齐 RemoteModelRepositoryImpl。
 */
class EmbeddingRepositoryImpl(
    http: HttpClients,
) : EmbeddingRepository {

    // 共享连接池（性能债务 #5）：建连/写超时沿用 HttpClients.base（30s/30s）。
    // 批量嵌入（≤64 条/批）比单请求慢，读超时放宽到 60s——与基座兜底同值也显式写出，免得日后兜底值变动把它捎带改掉。
    private val client = http.derived(readTimeoutSeconds = 60)

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun embed(
        provider: Provider,
        modelName: String,
        texts: List<String>,
        dimensions: Int?,
    ): List<FloatArray> = withContext(Dispatchers.IO) {
        require(texts.isNotEmpty()) { "嵌入文本为空" }
        if (provider.type != ProviderType.OpenAI) error("嵌入仅支持 OpenAI 兼容提供商（当前：${provider.type.name}）")
        val body = buildJsonObject {
            put("model", modelName)
            put("input", buildJsonArray { texts.forEach { add(it) } })
            if (dimensions != null) put("dimensions", dimensions)
        }
        val response = post("${Endpoint.baseUrl(provider)}/embeddings", provider, body, label = "嵌入")
        val data = response["data"]?.jsonArray ?: error("嵌入响应缺 data：${response.toString().take(200)}")
        data.sortedBy { it.jsonObject["index"]?.jsonPrimitive?.int ?: 0 }
            .map { item ->
                item.jsonObject["embedding"]?.jsonArray?.map { it.jsonPrimitive.content.toFloat() }?.toFloatArray()
                    ?: error("嵌入响应缺 embedding 向量")
            }
    }

    /**
     * 执行 POST，非 2xx 抛异常（带状态码 + 响应体前 400 字）；成功返回解析后的 JSON 对象。
     *
     * [label] 只影响错误文案前缀（嵌入/排序/生图各用自己的词），**响应解析留在各自能力内**——
     * 本件只做「发请求 + 判错 + 解 JSON 外壳」，不认识 `data[].embedding` 这类业务字段。
     */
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
