package com.mine.minechat.core.network.model

import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.domain.repository.RemoteModelRepository
import com.mine.minechat.core.network.http.HttpClients
import com.mine.minechat.core.network.transport.Auth
import com.mine.minechat.core.network.transport.Endpoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request

// 远端模型目录实现：按 ProviderType 走各协议 /models 接口解析（id + 显示名）；非 2xx 抛异常，结果带 TTL 缓存
class RemoteModelRepositoryImpl(
    http: HttpClients,
) : RemoteModelRepository {

    // 共享连接池派生：建连/写沿用基座，读超时 30s
    private val client = http.derived(readTimeoutSeconds = 30)

    private val json = Json { ignoreUnknownKeys = true }

    // 模型目录结果缓存（TTL/封顶/键失配判据见 ModelListCache）；失败不写缓存、不回退过期值
    private val cache = ModelListCache()

    // 缓存键：提供商 + 配置指纹（格式/地址/路径/密钥哈希），改配置即 miss
    private fun cacheKey(provider: Provider): String =
        listOf(
            provider.id,
            provider.type.name,
            provider.baseUrl,
            provider.path,
            provider.apiKey.hashCode().toString(),
        ).joinToString("|")

    override suspend fun listModels(provider: Provider, forceRefresh: Boolean): List<ModelInfo> {
        val key = cacheKey(provider)
        if (!forceRefresh) cache.get(key)?.let { return it }
        val models = withContext(Dispatchers.IO) {
            when (provider.type) {
                ProviderType.OpenAI -> openAiModels(provider)
                // 两种 OpenAI 端点共用同一个 /models 目录（Responses 只是另一个对话端点）
                ProviderType.OpenAIResponses -> openAiModels(provider)
                ProviderType.Claude -> claudeModels(provider)
                ProviderType.Google -> geminiModels(provider)
            }
        }
        cache.put(key, models)
        return models
    }

    // 执行 GET，非 2xx 抛异常（带状态码 + 响应体）
    private fun get(url: String, headers: Map<String, String>): String =
        client.newCall(
            Request.Builder()
                .url(url)
                .apply { headers.forEach { (k, v) -> addHeader(k, v) } }
                .build(),
        ).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) error("获取模型失败 ${response.code}：${body.take(400)}")
            body
        }

    // 解析响应体为 JSON 对象；非 JSON / 非对象时抛友好异常
    private fun parseJson(body: String): JsonObject =
        runCatching { json.parseToJsonElement(body).jsonObject }
            .getOrElse { error("模型列表返回非 JSON（地址可能不对）：${body.take(200)}") }

    // OpenAI 兼容：GET {base}/models → data[].id
    private fun openAiModels(provider: Provider): List<ModelInfo> {
        val body = get(
            url = "${Endpoint.baseUrl(provider)}/models",
            headers = Auth.headers(provider),
        )
        val data = parseJson(body)["data"]?.jsonArray ?: return emptyList()
        return data.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.content }
            .map { catalogModel(wireId = it, displayName = null, provider = provider) }
    }

    // Claude：GET {base}/models → data[].id / display_name（鉴权走 Auth）
    private fun claudeModels(provider: Provider): List<ModelInfo> {
        val body = get(
            url = "${Endpoint.baseUrl(provider)}/models",
            headers = Auth.headers(provider),
        )
        val data = parseJson(body)["data"]?.jsonArray ?: return emptyList()
        return data.mapNotNull { item ->
            val id = item.jsonObject["id"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val displayName = item.jsonObject["display_name"]?.jsonPrimitive?.content
            catalogModel(wireId = id, displayName = displayName, provider = provider)
        }
    }

    // Gemini：GET {base}{path}?pageSize=100 → models[].name（取末段）/ displayName，只留可 generateContent 的
    private fun geminiModels(provider: Provider): List<ModelInfo> {
        val body = get(
            url = "${Endpoint.baseUrl(provider)}${Endpoint.path(provider)}?pageSize=100",
            headers = Auth.headers(provider),
        )
        val models = parseJson(body)["models"]?.jsonArray ?: return emptyList()
        return models.mapNotNull { item ->
            val it = item.jsonObject
            val methods = it["supportedGenerationMethods"]?.jsonArray?.mapNotNull { m -> m.jsonPrimitive.content }
            if (!methods.orEmpty().contains("generateContent")) return@mapNotNull null
            val id = it["name"]?.jsonPrimitive?.content?.substringAfter("/") ?: return@mapNotNull null
            val displayName = it["displayName"]?.jsonPrimitive?.content
            catalogModel(wireId = id, displayName = displayName, provider = provider)
        }
    }

    // 远端目录条目 → 未落库形态的 ModelInfo（id 留空由 upsert 铸主键；type 按 wire 名启发式定型）
    private fun catalogModel(wireId: String, displayName: String?, provider: Provider) = ModelInfo(
        id = "",
        wireId = wireId,
        name = displayName ?: wireId,
        providerId = provider.id,
        providerName = provider.name,
        type = inferModelType(wireId),
    )

    // wire 名启发式定型（大小写不敏感）：embed→嵌入、rerank→重排、image→生图，其余聊天
    private fun inferModelType(wireId: String): ModelType {
        val id = wireId.lowercase()
        return when {
            "embed" in id -> ModelType.EMBEDDING
            "rerank" in id -> ModelType.RERANK
            "image" in id -> ModelType.IMAGE
            else -> ModelType.CHAT
        }
    }
}