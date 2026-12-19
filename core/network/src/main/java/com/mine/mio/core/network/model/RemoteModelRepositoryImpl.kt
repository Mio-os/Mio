package com.mine.mio.core.network.model

import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderKind
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.validateOptionalHttpUrl
import com.mine.mio.core.domain.repository.RemoteModelRepository
import com.mine.mio.core.network.http.HttpClients
import com.mine.mio.core.network.http.readUtf8Bounded
import com.mine.mio.core.network.transport.Auth
import com.mine.mio.core.network.transport.Endpoint
import com.mine.mio.core.network.transport.HttpFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request

// 远端模型目录实现：按 ProviderType 走各协议 /models 接口解析（id + 显示名）；非 2xx 抛中文可读异常，结果带 TTL 缓存
class RemoteModelRepositoryImpl private constructor(
    private val client: OkHttpClient,
    @Suppress("UNUSED_PARAMETER") directClient: Unit,
) : RemoteModelRepository {

    // 共享连接池派生：建连/写沿用基座，读超时 30s
    constructor(http: HttpClients) : this(http.derived(readTimeoutSeconds = 30), Unit)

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
        validateOptionalHttpUrl(provider.baseUrl, "Base URL")?.let { throw IllegalArgumentException(it) }
        val key = cacheKey(provider)
        if (!forceRefresh) cache.get(key)?.let { return it }
        val models = withContext(Dispatchers.IO) {
            when (provider.type) {
                ProviderType.OpenAI -> openAiModels(provider)
                // 两种 OpenAI 端点共用同一个 /models 目录（Responses 只是另一个对话端点）
                ProviderType.OpenAIResponses -> openAiModels(provider)
                ProviderType.Claude -> claudeModels(provider)
                ProviderType.Google,
                ProviderType.GeminiInteractions,
                -> geminiModels(provider)
            }
        }
        cache.put(key, models)
        return models
    }

    // 执行 GET，非 2xx 抛异常（统一经 HttpFailure.format 格式化中文错误，封顶 64 KiB 响应体，绝不裸露原始 JSON/HTML）
    private fun get(url: String, headers: Map<String, String>): String =
        client.newCall(
            Request.Builder()
                .url(url)
                .apply { headers.forEach { (k, v) -> addHeader(k, v) } }
                .build(),
        ).execute().use { response ->
            if (!response.isSuccessful) {
                val errBody = runCatching { response.peekBody(ERROR_BODY_CAP_BYTES).string() }.getOrDefault("")
                error(HttpFailure.format(response.code, errBody))
            }
            response.body.readUtf8Bounded(MAX_RESPONSE_BODY_BYTES, "模型列表")
        }

    // 解析响应体为 JSON 对象；非 JSON / 非对象时抛友好异常（绝不回显原始响应体）
    private fun parseJson(body: String): JsonObject =
        runCatching { json.parseToJsonElement(body).jsonObject }
            .getOrElse { error("模型列表返回内容格式异常（非有效 JSON，请检查基础地址）") }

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

    // Gemini：GET {base}{modelsPath}?pageSize=100 → models[].name（取末段）/ displayName，只留可 generateContent 的
    // Interactions 协议默认聊天路径是 /interactions，拉取模型目录必须显式走 /models。
    private fun geminiModels(provider: Provider): List<ModelInfo> {
        val modelsPath = if (provider.type == ProviderType.GeminiInteractions) "/models" else Endpoint.path(provider)
        val body = get(
            url = "${Endpoint.baseUrl(provider)}$modelsPath?pageSize=100",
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

    // 远端目录条目 → 未落库形态的 ModelInfo（id 留空由 upsert 铸主键；type 按 wire 名启发式定型并严守 ProviderKind::allows）
    private fun catalogModel(wireId: String, displayName: String?, provider: Provider) = ModelInfo(
        id = "",
        wireId = wireId,
        name = displayName ?: wireId,
        providerId = provider.id,
        providerName = provider.name,
        type = inferModelType(wireId, provider.kind),
    )

    // wire 名启发式定型（与 Rust ProviderKind::infer_model_type 1:1 对齐，大小写不敏感且严守 kind.allows 边界）
    private fun inferModelType(wireId: String, kind: ProviderKind): ModelType {
        val id = wireId.trim().lowercase()
        val candidate = when {
            "embed" in id -> ModelType.EMBEDDING
            "rerank" in id -> ModelType.RERANK
            "tts" in id -> ModelType.TTS
            "whisper" in id || "transcribe" in id || "asr" in id -> ModelType.ASR
            "image" in id || "dall-e" in id || "imagen" in id || "flux" in id -> ModelType.IMAGE
            else -> ModelType.CHAT
        }
        return if (kind.allows(candidate)) {
            candidate
        } else {
            when (kind) {
                ProviderKind.MODEL -> ModelType.CHAT
                ProviderKind.VOICE -> ModelType.TTS
            }
        }
    }

    internal companion object {
        const val ERROR_BODY_CAP_BYTES = 64L * 1024L
        const val MAX_RESPONSE_BODY_BYTES = 8L * 1024 * 1024
        fun withClient(client: OkHttpClient): RemoteModelRepositoryImpl =
            RemoteModelRepositoryImpl(client, Unit)
    }
}