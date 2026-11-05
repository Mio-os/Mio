package com.mine.minechat.core.network.imagegen

import com.mine.minechat.core.domain.repository.ImageGenerationRepository
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.network.http.HttpClients
import com.mine.minechat.core.network.transport.Auth
import com.mine.minechat.core.network.transport.Endpoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Base64

// 生图客户端（OpenAI 兼容 POST {base}/images/generations）：最小请求体 + 双形双载体收；url 载体下载为字节
class ImageGenerationRepositoryImpl(
    http: HttpClients,
) : ImageGenerationRepository {

    // 共享连接池派生：建连/写沿用基座，读超时 120s（生图 5~60s 常态）
    private val client = http.derived(readTimeoutSeconds = 120)

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun generate(provider: Provider, modelName: String, prompt: String): ByteArray =
        withContext(Dispatchers.IO) {
            if (provider.type != ProviderType.OpenAI) {
                error("生图仅支持 OpenAI 兼容提供商（当前：${provider.type.name}）")
            }
            val response = post("${Endpoint.baseUrl(provider)}/images/generations", provider, buildImageGenBody(modelName, prompt))
            when (val payload = parseImagePayload(response)) {
                is ImagePayload.B64 -> payload.decoded
                is ImagePayload.Url -> download(payload.url)
            }
        }

    // 执行 POST，非 2xx 抛异常；成功返回解析后的 JSON 对象
    private fun post(url: String, provider: Provider, payload: JsonObject): JsonObject =
        client.newCall(
            Request.Builder()
                .url(url)
                .apply { Auth.headers(provider).forEach { (k, v) -> addHeader(k, v) } }
                .post(json.encodeToString(JsonObject.serializer(), payload).toRequestBody("application/json".toMediaType()))
                .build(),
        ).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) error("生图请求失败 ${response.code}：${text.take(400)}")
            runCatching { json.parseToJsonElement(text).jsonObject }
                .getOrElse { error("生图返回非 JSON（地址可能不对）：${text.take(200)}") }
        }

    // url 载体下载：非 2xx / 空响应体抛可读异常
    private fun download(url: String): ByteArray = client.newCall(Request.Builder().url(url).get().build())
        .execute().use { response ->
            val bytes = response.body?.bytes() ?: ByteArray(0)
            if (!response.isSuccessful) error("生图图片下载失败 ${response.code}：${String(bytes, Charsets.UTF_8).take(200)}")
            if (bytes.isEmpty()) error("生图图片下载失败：响应体为空")
            bytes
        }
}

// 载体解析结果：b64（已解码字节）或 url（待下载）
internal sealed interface ImagePayload {
    data class B64(val decoded: ByteArray) : ImagePayload
    data class Url(val url: String) : ImagePayload
}

// 请求体纯函数：恒两键 {model, prompt}（最小请求契约）
internal fun buildImageGenBody(modelName: String, prompt: String): JsonObject = buildJsonObject {
    put("model", modelName)
    put("prompt", prompt)
}

// 响应→载体纯函数：OpenAI data[].b64_json|url 优先，SiliconFlow images[].url 次之；皆无抛可读异常
internal fun parseImagePayload(response: JsonObject): ImagePayload {
    val dataItem = response["data"]?.jsonArray?.firstOrNull()?.jsonObject
    if (dataItem != null) {
        dataItem["b64_json"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { encoded ->
            val decoded = runCatching { Base64.getDecoder().decode(encoded) }
                .getOrElse { error("生图响应 b64_json 解码失败（内容非合法 Base64）") }
            if (decoded.isEmpty()) error("生图响应 b64_json 解码为空")
            return ImagePayload.B64(decoded)
        }
        dataItem["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { return ImagePayload.Url(it) }
    }
    response["images"]?.jsonArray?.firstOrNull()?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
        ?.takeIf { it.isNotBlank() }?.let { return ImagePayload.Url(it) }
    error("生图响应缺图片字段：${response.toString().take(200)}")
}
