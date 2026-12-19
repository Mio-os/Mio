package com.mine.mio.core.network.imagegen

import com.mine.mio.core.domain.repository.ImageGenerationRepository
import com.mine.mio.core.domain.attachment.ImageBytes
import java.io.ByteArrayOutputStream
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.network.http.HttpClients
import com.mine.mio.core.network.http.OutboundUrlGuard
import com.mine.mio.core.network.transport.Auth
import com.mine.mio.core.network.transport.Endpoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Base64

// 生图客户端（OpenAI 兼容 POST {base}/images/generations）：最小请求体 + 双形双载体收；url 载体下载为字节
class ImageGenerationRepositoryImpl private constructor(
    private val client: OkHttpClient,
    private val urlValidator: (HttpUrl, HttpUrl?) -> String?,
    @Suppress("UNUSED_PARAMETER") directClient: Unit,
) : ImageGenerationRepository {

    // 共享连接池派生：建连/写沿用基座，读超时 120s（生图 5~60s 常态）
    constructor(http: HttpClients) : this(
        client = http.derived(readTimeoutSeconds = 120) {
            interceptors().clear()
            followRedirects(false)
            followSslRedirects(false)
            retryOnConnectionFailure(false)
        },
        urlValidator = OutboundUrlGuard::checkUrl,
        directClient = Unit,
    )

    override suspend fun generate(provider: Provider, modelName: String, prompt: String): ByteArray =
        consume(provider, modelName, prompt) { media ->
            ByteArrayOutputStream().apply { media.writeTo(this) }.toByteArray()
        }

    override suspend fun <T> consume(
        provider: Provider, modelName: String, prompt: String, deliver: suspend (ImageBytes) -> T,
    ): T = withContext(Dispatchers.IO) {
        check(provider.type == ProviderType.OpenAI) { "生图仅支持 OpenAI 兼容提供商" }
        val baseUrl = Endpoint.baseUrl(provider)
        val providerOrigin = baseUrl.toHttpUrlOrNull()
        val request = Request.Builder()
            .url("$baseUrl/images/generations")
            .apply { Auth.headers(provider).forEach { (k, v) -> addHeader(k, v) } }
            .post(buildImageGenBody(modelName, prompt).toString().toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "生图请求失败（HTTP ${response.code}）" }
            val body = response.body
            consumeGeneratedImage(body.byteStream(), { addr -> remoteImage(addr, providerOrigin) }, deliver)
        }
    }

    private fun remoteImage(address: String, allowedOrigin: HttpUrl?) = ImageBytes { output ->
        val url = address.toHttpUrlOrNull()
            ?.takeIf { it.username.isEmpty() && it.password.isEmpty() && (it.isHttps || OutboundUrlGuard.isSameOrigin(it, allowedOrigin)) }
            ?: error("生图服务返回无效的 HTTPS 图片地址")
        urlValidator(url, allowedOrigin)?.let { error(it) }
        client.newCall(Request.Builder().url(url).get().build()).execute().use { response ->
            check(response.isSuccessful) { "生图图片下载失败（HTTP ${response.code}）" }
            check(response.body.contentLength() <= MaxGeneratedImage) { "生成图片体积超过 20 MiB" }
            val validated = ValidatingImageOutputStream(limitedImageOutput(output))
            val size = response.body.byteStream().copyTo(validated)
            check(size > 0) { "生图图片下载内容为空" }
            validated.finish()
        }
    }

    internal companion object {
        fun withClient(
            client: OkHttpClient,
            urlValidator: (HttpUrl, HttpUrl?) -> String? = OutboundUrlGuard::checkUrl,
        ): ImageGenerationRepositoryImpl = ImageGenerationRepositoryImpl(client, urlValidator, Unit)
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
            requireValidGeneratedImageBytes(decoded)
            return ImagePayload.B64(decoded)
        }
        dataItem["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { return ImagePayload.Url(it) }
    }
    response["images"]?.jsonArray?.firstOrNull()?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
        ?.takeIf { it.isNotBlank() }?.let { return ImagePayload.Url(it) }
    error("生图响应缺图片字段：${response.toString().take(200)}")
}
