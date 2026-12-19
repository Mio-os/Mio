package com.mine.mio.core.network.imagegen.advanced

import com.fasterxml.jackson.core.JsonToken
import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.attachment.filekind.FileClassifier
import com.mine.mio.core.domain.generation.ImageConfigurationError
import com.mine.mio.core.network.http.HttpClients
import com.mine.mio.core.network.http.OutboundUrlGuard
import com.mine.mio.core.network.imagegen.*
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

private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
private const val MAX_IMAGE_REDIRECTS = 5

internal class GeneratedImageDownload(
    client: OkHttpClient,
    private val urlValidator: (HttpUrl, HttpUrl?) -> String? = OutboundUrlGuard::checkUrl,
) {
    private val downloads = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    suspend fun fetch(address: String, scratch: File, allowedOrigin: HttpUrl? = null) {
        var current = parseAndValidateUrl(address, allowedOrigin)
        var hops = 0
        while (true) {
            val next = fetchSingleHop(current, scratch) ?: return
            hops++
            if (hops > MAX_IMAGE_REDIRECTS) throw ImageConfigurationError("图片下载重定向次数过多")
            val resolved = current.resolve(next)
                ?: throw ImageConfigurationError("图片下载重定向地址无效")
            current = validateDownloadUrl(resolved, allowedOrigin)
        }
    }

    private fun parseAndValidateUrl(address: String, allowedOrigin: HttpUrl?): HttpUrl {
        val url = address.toHttpUrlOrNull()
            ?: throw ImageConfigurationError("服务未返回有效的 HTTPS 图片地址")
        return validateDownloadUrl(url, allowedOrigin)
    }

    private fun validateDownloadUrl(url: HttpUrl, allowedOrigin: HttpUrl?): HttpUrl {
        val schemeOk = url.isHttps || OutboundUrlGuard.isSameOrigin(url, allowedOrigin)
        if (!schemeOk || url.username.isNotEmpty() || url.password.isNotEmpty()) {
            throw ImageConfigurationError("服务未返回有效的 HTTPS 图片地址")
        }
        urlValidator(url, allowedOrigin)?.let { throw ImageConfigurationError(it) }
        return url
    }

    private suspend fun fetchSingleHop(url: HttpUrl, scratch: File): String? = coroutineScope {
        val call = downloads.newCall(Request.Builder().url(url).build())
        val cancellation = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { call.cancel() }
        }
        try {
            call.execute().use { response ->
                if (response.code in REDIRECT_CODES) {
                    return@use response.header("Location")?.takeIf { it.isNotBlank() }
                        ?: throw ImageConfigurationError("HTTP ${response.code}")
                }
                if (!response.isSuccessful) throw ImageConfigurationError("HTTP ${response.code}")
                check(response.body.contentLength() <= MaxGeneratedImage) { "图片超过 20 MiB" }
                scratch.outputStream().use { response.body.byteStream().copyTo(limitedImageOutput(it)) }
                null
            }
        } catch (failure: java.io.IOException) {
            currentCoroutineContext().ensureActive()
            throw failure
        } finally {
            cancellation.cancel()
        }
    }
}

internal suspend fun <T> consumeImageResult(
    input: InputStream,
    cache: File,
    format: ImageWireFormat,
    download: GeneratedImageDownload,
    deliver: suspend (ImageBytes) -> T,
    allowedOrigin: HttpUrl? = null,
): T {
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
        if (!inline) {
            download.fetch(
                address = imageUrl ?: throw ImageConfigurationError("响应中没有生成图片"),
                scratch = scratch,
                allowedOrigin = allowedOrigin,
            )
        }
        return deliverImageFile(scratch, deliver)
    } finally { scratch.delete() }
}

internal suspend fun <T> deliverImageFile(file: File, deliver: suspend (ImageBytes) -> T): T {
    val mime = sniffValidGeneratedImageMime(FileClassifier.readHead(file, 32))
    if (mime == null) throw ImageConfigurationError(CorruptImageErrorMessage)
    currentCoroutineContext().ensureActive()
    return deliver(ImageBytes { output -> file.inputStream().use { it.copyTo(output) } })
}
