package com.mine.minechat.core.network.model

import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.domain.repository.RemoteModelRepository
import com.mine.minechat.core.network.http.HttpClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request

/**
 * 远端模型目录实现：按 [ProviderType] 分别走 OpenAI / Claude / Gemini 的 `/models` 接口解析（对齐 MR）。
 * 三种格式都返回 id + 显示名（显示名缺省回退为 id）；非 2xx 抛异常，由调用方 catch 成错误态。
 * [http]：共享 OkHttp（性能债务 #5）——建连/写超时沿用基座，抓包采集由基座上的 NetworkDebugInterceptor 完成。
 * 结果缓存契约见 [RemoteModelRepository.listModels]。
 */
class RemoteModelRepositoryImpl(
    http: HttpClients,
) : RemoteModelRepository {

    // 共享连接池（性能债务 #5）：建连/写超时沿用 HttpClients.base（30s/30s），读超时 30s（与改动前一致）。
    private val client = http.derived(readTimeoutSeconds = 30)

    private val json = Json { ignoreUnknownKeys = true }

    // —— 模型目录结果缓存（2026-09-25，性能债务 #5）——
    // 触发场景：「进入模型页即自动 GET /models」，来回切页面会反复打同一地址（读超时 30s，慢网下就是反复干等）。
    // 模型目录本身极少变动，「5 分钟内复用 + 用户可手动刷新」即可覆盖全部真实需求。
    // 取值与逐条判据（TTL / 封顶 / 键失配）在 [ModelListCache] 里，并有 JVM 单测盯着。
    // 失败不写缓存、也不回退过期值：见接口 KDoc；同一请求并发到达时可能各打一次网络（不做 in-flight 单飞，
    // 入口只有「进页面」一个，收益不值那份复杂度）。
    private val cache = ModelListCache()

    /** 缓存键：提供商 + **配置指纹**（格式/地址/路径/密钥哈希）——改了任一配置即 miss；密钥只留哈希，不存明文。 */
    private fun cacheKey(provider: Provider): String =
        listOf(
            provider.id,
            provider.type.name,
            provider.baseUrlFor(provider.type),
            provider.pathFor(provider.type),
            provider.apiKey.hashCode().toString(),
        ).joinToString("|")

    override suspend fun listModels(provider: Provider, forceRefresh: Boolean): List<ModelInfo> {
        val key = cacheKey(provider)
        if (!forceRefresh) cache.get(key)?.let { return it }
        val models = withContext(Dispatchers.IO) {
            when (provider.type) {
                ProviderType.OpenAI -> openAiModels(provider)
                ProviderType.Claude -> claudeModels(provider)
                ProviderType.Google -> geminiModels(provider)
            }
        }
        cache.put(key, models)
        return models
    }

    /** 执行 GET，非 2xx 抛异常（带状态码 + 响应体）；成功返回响应体文本。 */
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

    /** 解析响应体为 JSON 对象；非 JSON / 非对象时抛友好异常（带 body 前 200 字），不把序列化堆栈甩给 UI。 */
    private fun parseJson(body: String): JsonObject =
        runCatching { json.parseToJsonElement(body).jsonObject }
            .getOrElse { error("模型列表返回非 JSON（地址可能不对）：${body.take(200)}") }

    /** OpenAI 兼容：GET {base}/models → data[].id。 */
    private fun openAiModels(provider: Provider): List<ModelInfo> {
        val body = get(
            url = "${baseUrl(provider)}/models",
            headers = mapOf("Authorization" to "Bearer ${provider.apiKey.trim()}"),
        )
        val data = parseJson(body)["data"]?.jsonArray ?: return emptyList()
        return data.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.content }
            .map { catalogModel(wireId = it, displayName = null, provider = provider) }
    }

    /** Claude：GET {base}/models → data[].id / display_name。 */
    private fun claudeModels(provider: Provider): List<ModelInfo> {
        val body = get(
            url = "${baseUrl(provider)}/models",
            headers = mapOf(
                "x-api-key" to provider.apiKey.trim(),
                "anthropic-version" to "2023-06-01",
            ),
        )
        val data = parseJson(body)["data"]?.jsonArray ?: return emptyList()
        return data.mapNotNull { item ->
            val id = item.jsonObject["id"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val displayName = item.jsonObject["display_name"]?.jsonPrimitive?.content
            catalogModel(wireId = id, displayName = displayName, provider = provider)
        }
    }

    /** Gemini：GET {base}{path}?pageSize=100（path 默认 /models）→ models[].name（取末段）/ displayName，只留可 generateContent 的。 */
    private fun geminiModels(provider: Provider): List<ModelInfo> {
        val body = get(
            url = "${baseUrl(provider)}${path(provider)}?pageSize=100",
            headers = mapOf("x-goog-api-key" to provider.apiKey.trim()),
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

    /**
     * 远端目录条目 → 未落库形态的 [ModelInfo]：id 留空（主键由 ModelRepositoryImpl.upsert 判重后铸 UUID），
     * wireId = 请求用模型名，providerId/providerName 直挂来源提供商；
     * type 按 wire 名启发式自动定型（[inferModelType]，2026-09-29 用户拍板）。
     */
    private fun catalogModel(wireId: String, displayName: String?, provider: Provider) = ModelInfo(
        id = "",
        wireId = wireId,
        name = displayName ?: wireId,
        providerId = provider.id,
        providerName = provider.name,
        type = inferModelType(wireId),
    )

    /** wire 名启发式定型（用户拍板判据，大小写不敏感）：含 embed→嵌入、含 rerank→重排、含 image→生图，其余一律聊天。 */
    private fun inferModelType(wireId: String): ModelType {
        val id = wireId.lowercase()
        return when {
            "embed" in id -> ModelType.EMBEDDING
            "rerank" in id -> ModelType.RERANK
            "image" in id -> ModelType.IMAGE
            else -> ModelType.CHAT
        }
    }

    private fun baseUrl(provider: Provider): String =
        provider.baseUrlFor(provider.type).ifBlank { provider.type.defaultBaseUrl }.trimEnd('/')

    private fun path(provider: Provider): String {
        val p = provider.pathFor(provider.type).ifBlank { provider.type.defaultPath }.trimStart('/')
        return if (p.isEmpty()) "" else "/$p"
    }
}