package com.mine.minechat.core.network.media

import java.io.InputStream
import java.io.FilterOutputStream
import java.io.OutputStream
import com.mine.minechat.core.domain.attachment.ImageBytes
import okio.BufferedSink
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File

class MediaGatewayClient {
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(120, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()
    private val publicImages by lazy { client.newBuilder().followRedirects(true).followSslRedirects(false).build() }

    fun endpoint(input: String): String {
        val url = requireNotNull(input.trim().toHttpUrlOrNull()) { "网关地址无效" }
        require(url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
            url.query == null && url.fragment == null) { "请输入不含凭据的 HTTPS 网关地址" }
        return url.toString().trimEnd('/')
    }

    fun pair(gateway: String, code: String) = json(gateway, "/v1/pair", null,
        buildJsonObject { put("code", code) }.body())

    fun capabilities(gateway: String, token: String) = json(gateway, "/v1/capabilities", token)

    fun reserve(gateway: String, token: String, nonce: String, hash: String?, size: Long?, purpose: String) =
        json(gateway, "/v1/uploads", token, buildJsonObject {
            hash?.let { put("sha256", it) }
            size?.let { put("size", it) }
            put("purpose", purpose)
        }.body(), headers = mapOf("Idempotency-Key" to nonce))

    fun upload(gateway: String, token: String, id: String, image: ImageBytes) =
        json(gateway, "/v1/uploads/${id.pathId()}", token, object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) = image.writeTo(sink.outputStream())
        }, "PUT")

    fun upload(gateway: String, token: String, id: String, image: File) =
        json(gateway, "/v1/uploads/${id.pathId()}", token, image.asRequestBody("application/octet-stream".toMediaType()), "PUT")

    fun lease(gateway: String, token: String, id: String, use: String) =
        json(gateway, "/v1/assets/${id.pathId()}/read-lease", token,
            buildJsonObject { put("use", use) }.body())

    fun bind(gateway: String, token: String, id: String, reference: String) =
        json(gateway, "/v1/assets/${id.pathId()}/bindings", token,
            buildJsonObject { put("reference", reference) }.body())

    fun objectAvailable(url: String): Boolean =
        client.newCall(Request.Builder().url(imageAddress(url)).header("Range", "bytes=0-0").build())
            .execute().use { response ->
                when {
                    response.isSuccessful -> true
                    response.code == 404 -> false
                    else -> throw MediaGatewayError(response.code)
                }
            }

    fun read(url: String, allowHttp: Boolean = false, consume: (InputStream) -> Unit) {
        val address = imageAddress(url, allowHttp)
        val reader = if (allowHttp) publicImages else client
        try {
            reader.newCall(Request.Builder().url(address).build()).execute().use { response ->
                if (!response.isSuccessful) throw MediaGatewayError(response.code)
                check(response.body.contentLength() <= MaxImageBytes) { "媒体体积超限" }
                response.body.byteStream().use { source ->
                    consume(object : java.io.FilterInputStream(source) {
                        private var bytes = 0L
                        private fun limit(count: Int): Int {
                            if (count > 0) bytes += count
                            check(bytes <= MaxImageBytes) { "媒体体积超限" }
                            return count
                        }
                        override fun read(): Int = super.read().also { if (it >= 0) limit(1) }
                        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                            limit(super.read(buffer, offset, length))
                    })
                }
            }
        } catch (failure: java.io.IOException) {
            if (failure is MediaGatewayError) throw failure
            throw java.io.IOException("媒体下载连接失败")
        }
    }

    private fun imageAddress(url: String, allowHttp: Boolean = false) =
        requireNotNull(url.toHttpUrlOrNull()?.takeIf {
            (it.isHttps || allowHttp) && it.username.isEmpty() && it.password.isEmpty()
        }) {
            "无效的图片地址"
        }

    private fun json(
        gateway: String, path: String, token: String?, body: RequestBody? = null,
        method: String = if (body == null) "GET" else "POST", headers: Map<String, String> = emptyMap(),
    ): JsonObject {
        val request = Request.Builder().url(gateway + path).method(method, body)
        if (token != null) request.header("Authorization", "Bearer $token")
        headers.forEach { (key, value) -> request.header(key, value) }
        try {
            return client.newCall(request.build()).execute().use { response ->
                if (!response.isSuccessful) throw MediaGatewayError(response.code)
                val source = response.body.source()
                check(!source.request(32769)) { "网关响应体积超限" }
                Json.parseToJsonElement(source.readUtf8()).jsonObject
            }
        } catch (failure: java.io.IOException) {
            if (failure is MediaGatewayError) throw failure
            throw java.io.IOException("媒体网关连接失败")
        }
    }

    companion object {
        const val MaxImageBytes = 20 * 1024 * 1024L
        fun boundedImageOutput(destination: OutputStream): OutputStream = object : FilterOutputStream(destination) {
            private var total = 0L
            private fun count(bytes: Int) {
                total += bytes
                check(total <= MaxImageBytes) { "图片体积超限" }
            }
            override fun write(value: Int) {
                count(1)
                out.write(value)
            }
            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                count(length)
                out.write(bytes, offset, length)
            }
        }
        private val jsonType = "application/json".toMediaType()
        private fun JsonObject.body() = toString().toRequestBody(jsonType)
        private fun String.pathId() = apply {
            require(matches(Regex("[A-Za-z0-9_-]{1,128}"))) { "网关标识无效" }
        }
        fun JsonObject.field(name: String) = this[name]?.jsonPrimitive?.contentOrNull.orEmpty()
    }
}

class MediaGatewayError(val code: Int) : java.io.IOException("媒体网关处理失败（HTTP $code）")
