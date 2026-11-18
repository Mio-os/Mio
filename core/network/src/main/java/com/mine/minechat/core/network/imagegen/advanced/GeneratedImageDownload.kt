package com.mine.minechat.core.network.imagegen.advanced

import com.fasterxml.jackson.core.JsonToken
import com.mine.minechat.core.domain.attachment.ImageBytes
import com.mine.minechat.core.domain.attachment.filekind.FileClassifier
import com.mine.minechat.core.domain.attachment.filekind.FileMagic
import com.mine.minechat.core.domain.generation.ImageConfigurationError
import com.mine.minechat.core.network.http.HttpClients
import com.mine.minechat.core.network.imagegen.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.JsonObject
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okio.BufferedSink
import java.io.File
import java.io.InputStream

internal fun privateImageClient(http: HttpClients) = http.derived(120) {
    interceptors().clear(); followRedirects(false); retryOnConnectionFailure(false)
}

internal class ImageRequestBody(json: JsonObject) : RequestBody() {
    private val payload = json.toString().toByteArray()
    override fun contentType() = "application/json".toMediaType()
    override fun contentLength() = payload.size.toLong()
    override fun isOneShot() = true
    override fun writeTo(sink: BufferedSink) { sink.write(payload) }
}

internal suspend fun <T> OkHttpClient.imageResponse(request: Request, consume: suspend (Response) -> T): T = coroutineScope {
    val call = newCall(request)
    val cancellation = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { call.cancel() } }
    try {
        call.execute().use { response ->
            if (!response.isSuccessful) throw ImageConfigurationError("HTTP ${response.code}")
            consume(response)
        }
    } catch (failure: java.io.IOException) {
        currentCoroutineContext().ensureActive()
        throw failure
    } finally { cancellation.cancel() }
}

internal class GeneratedImageDownload(client: OkHttpClient) {
    private val downloads = client.newBuilder().followRedirects(true).followSslRedirects(false).build()
    suspend fun fetch(address: String, scratch: File) {
        val url = address.toHttpUrlOrNull()?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() }
            ?: throw ImageConfigurationError("服务未返回有效的 HTTPS 图片地址")
        downloads.imageResponse(Request.Builder().url(url).build()) { response ->
            check(response.body.contentLength() <= MaxGeneratedImage) { "图片超过 20 MiB" }
            scratch.outputStream().use { response.body.byteStream().copyTo(limitedImageOutput(it)) }
        }
    }
}

internal suspend fun <T> consumeImageResult(input: InputStream, cache: File, format: ImageWireFormat,
    download: GeneratedImageDownload, deliver: suspend (ImageBytes) -> T): T {
    val scratch = File.createTempFile("advanced-image-", ".tmp", cache)
    try {
        var imageUrl: String? = null
        var inline = false
        imageJsonFactory.createParser(input).use { parser ->
            while (parser.nextToken() != null) {
                val token = parser.currentToken()
                if (token == JsonToken.FIELD_NAME || token.isStructEnd || token == JsonToken.VALUE_NULL) continue
                when (format.imageField(parser.parsingContext.pathAsPointer().toString())) {
                    ImageField.ERROR -> throw ImageConfigurationError("厂商返回生成错误")
                    ImageField.URL -> if (token == JsonToken.VALUE_STRING && imageUrl == null) imageUrl = parser.text
                    ImageField.BASE64 -> if (token == JsonToken.VALUE_STRING && !inline) {
                        inline = scratch.outputStream().use { parser.readBinaryValue(limitedImageOutput(it)) > 0 }
                    }
                    null -> Unit
                }
            }
        }
        if (!inline) download.fetch(imageUrl ?: throw ImageConfigurationError("响应中没有生成图片"), scratch)
        return deliverImageFile(scratch, deliver)
    } finally { scratch.delete() }
}

internal suspend fun <T> deliverImageFile(file: File, deliver: suspend (ImageBytes) -> T): T {
    val mime = FileMagic.sniff(FileClassifier.readHead(file, 32))?.mime
    if (mime !in supportedMime) throw ImageConfigurationError("返回内容不是支持的图片")
    currentCoroutineContext().ensureActive()
    return deliver(ImageBytes { output -> file.inputStream().use { it.copyTo(output) } })
}

private val supportedMime = setOf("image/png", "image/jpeg", "image/webp", "image/gif")
