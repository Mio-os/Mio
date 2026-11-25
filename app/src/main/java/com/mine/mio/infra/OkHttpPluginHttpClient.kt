package com.mine.mio.infra

import com.mine.mio.core.plugin.PluginException
import com.mine.mio.core.plugin.PluginHttp
import com.mine.mio.core.plugin.PluginHttpClient
import com.mine.mio.core.plugin.PluginHttpMultipartPart
import com.mine.mio.core.plugin.PluginHttpRequest
import com.mine.mio.core.plugin.PluginHttpResponse
import com.mine.mio.core.tools.util.executeCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.InterruptedIOException
import java.util.Base64
import java.util.concurrent.TimeUnit

// 插件 HTTP 执行器（app 装配面实现）：复用核心共享 OkHttpClient，支持自定义请求头、multipart 上传、Base64 二进制响应与协程中断取消。
class OkHttpPluginHttpClient(
    private val baseClient: OkHttpClient,
) : PluginHttpClient {

    override fun execute(request: PluginHttpRequest): PluginHttpResponse = executeWith(request) { it.execute() }

    override suspend fun executeAsync(request: PluginHttpRequest): PluginHttpResponse = withContext(Dispatchers.IO) {
        executeWith(request) { it.executeCancellable() }
    }

    private inline fun executeWith(request: PluginHttpRequest, runCall: (Call) -> Response): PluginHttpResponse {
        PluginHttp.validateHttpUrl(request.url)
        val timeout = request.timeoutMs.toLong()
        val client = baseClient.newBuilder()
            .callTimeout(timeout, TimeUnit.MILLISECONDS)
            .connectTimeout(timeout, TimeUnit.MILLISECONDS)
            .readTimeout(timeout, TimeUnit.MILLISECONDS)
            .writeTimeout(timeout, TimeUnit.MILLISECONDS)
            .build()

        val hasMultipart = request.multipart.isNotEmpty()
        val builder = Request.Builder().url(request.url)
        request.headers.forEach { (k, v) ->
            if (!hasMultipart || !k.equals("Content-Type", ignoreCase = true)) {
                builder.header(k, v)
            }
        }

        val method = request.method.uppercase()
        val resolvedBody = request.resolvedBody
        val requestBody: RequestBody? = when {
            method == "GET" || method == "HEAD" -> null
            hasMultipart -> buildMultipartBody(request.multipart)
            resolvedBody != null -> object : RequestBody() {
                override fun contentType() = (request.headers.entries.firstOrNull {
                    it.key.equals("Content-Type", ignoreCase = true)
                }?.value ?: "application/octet-stream").toMediaTypeOrNull()
                override fun contentLength() = resolvedBody.length
                override fun writeTo(sink: okio.BufferedSink) = resolvedBody.writeTo(sink.outputStream())
            }
            else -> {
                val contentType = request.headers.entries
                    .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
                    ?.value
                    ?: "application/json; charset=utf-8"
                (request.body ?: "").toRequestBody(contentType.toMediaTypeOrNull())
            }
        }
        builder.method(method, requestBody)

        val call = client.newCall(builder.build())
        return try {
            runCall(call).use { resp ->
                val respHeaders = buildMap {
                    resp.headers.names().forEach { name ->
                        put(name, resp.headers.values(name).joinToString(", "))
                    }
                }
                val bodyText = if (PluginHttp.isBase64Response(request) && resp.isSuccessful) {
                    val bytes = resp.body?.byteStream()?.use { PluginHttp.readBytesCapped(it) } ?: ByteArray(0)
                    Base64.getEncoder().encodeToString(bytes)
                } else {
                    PluginHttp.truncateBody(resp.body?.string().orEmpty())
                }
                PluginHttpResponse(
                    status = resp.code,
                    ok = resp.isSuccessful,
                    headers = respHeaders,
                    body = bodyText,
                )
            }
        } catch (e: CancellationException) {
            call.cancel()
            throw e
        } catch (e: PluginException) {
            call.cancel()
            throw e
        } catch (e: InterruptedIOException) {
            call.cancel()
            if (Thread.currentThread().isInterrupted) throw PluginException("网络请求已取消")
            throw PluginException("网络请求超时：${e.message ?: "超时"}")
        } catch (e: Throwable) {
            if (Thread.currentThread().isInterrupted) {
                call.cancel()
                throw PluginException("网络请求已取消")
            }
            throw PluginException("网络请求失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun buildMultipartBody(parts: List<PluginHttpMultipartPart>): RequestBody {
        val mb = MultipartBody.Builder().setType(MultipartBody.FORM)
        for (part in parts) {
            when {
                part.base64 != null -> {
                    val bytes = PluginHttp.decodeBase64Part(part)
                    val filename = part.filename?.takeIf { it.isNotBlank() } ?: "file.bin"
                    val mime = (part.contentType?.takeIf { it.isNotBlank() } ?: "application/octet-stream").toMediaTypeOrNull()
                    mb.addFormDataPart(part.name, filename, bytes.toRequestBody(mime))
                }
                !part.filename.isNullOrBlank() -> {
                    val mime = (part.contentType?.takeIf { it.isNotBlank() } ?: "text/plain; charset=utf-8").toMediaTypeOrNull()
                    mb.addFormDataPart(part.name, part.filename, (part.value ?: "").toRequestBody(mime))
                }
                else -> mb.addFormDataPart(part.name, part.value ?: "")
            }
        }
        return mb.build()
    }
}
