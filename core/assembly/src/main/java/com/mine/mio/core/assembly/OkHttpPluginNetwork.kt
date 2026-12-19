package com.mine.mio.core.assembly

import com.mine.mio.core.plugin.PluginException
import com.mine.mio.core.plugin.PluginHttp
import com.mine.mio.core.plugin.PluginHttpClient
import com.mine.mio.core.plugin.PluginHttpMultipartPart
import com.mine.mio.core.plugin.PluginHttpRequest
import com.mine.mio.core.plugin.PluginHttpResponse
import com.mine.mio.core.plugin.PluginNetworkGuard
import com.mine.mio.core.plugin.PluginWebSocketClient
import com.mine.mio.core.plugin.PluginWebSocketHandle
import com.mine.mio.core.plugin.PluginWebSocketHub
import com.mine.mio.core.plugin.PluginWebSocketListener
import com.mine.mio.core.plugin.PluginWsConnectRequest
import com.mine.mio.core.tools.util.executeCancellable
import java.io.InterruptedIOException
import java.net.URI
import java.net.UnknownHostException
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * 跨平台插件 HTTP 执行器（Android / Windows / Linux 共用）：
 * 复用核心共享 OkHttpClient，支持自定义请求头、multipart 上传、Base64 二进制响应与协程中断取消。
 */
class OkHttpPluginHttpClient(
    private val baseClient: OkHttpClient,
) : PluginHttpClient {

    override fun execute(request: PluginHttpRequest): PluginHttpResponse = executeWith(request) { it.execute() }

    override suspend fun executeAsync(request: PluginHttpRequest): PluginHttpResponse = withContext(Dispatchers.IO) {
        executeWith(request) { it.executeCancellable() }
    }

    private inline fun executeWith(request: PluginHttpRequest, runCall: (Call) -> Response): PluginHttpResponse {
        var currentUri = PluginHttp.validateHttpUrl(request.url, request.allowedDomains)
        val timeout = request.timeoutMs.toLong()
        val client = baseClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .dns(pluginValidatingDns(baseClient.dns, request.allowedDomains))
            .callTimeout(timeout, TimeUnit.MILLISECONDS)
            .connectTimeout(timeout, TimeUnit.MILLISECONDS)
            .readTimeout(timeout, TimeUnit.MILLISECONDS)
            .writeTimeout(timeout, TimeUnit.MILLISECONDS)
            .build()

        val hasMultipart = request.multipart.isNotEmpty()
        var currentMethod = request.method.uppercase()
        var currentHeaders = request.headers
        var activeCall: Call? = null
        return try {
            var redirects = 0
            while (true) {
                val builder = Request.Builder().url(currentUri.toString())
                currentHeaders.forEach { (k, v) ->
                    if (!hasMultipart || !k.equals("Content-Type", ignoreCase = true)) {
                        builder.header(k, v)
                    }
                }
                val requestBody: RequestBody? = if (redirects > 0 || currentMethod == "GET" || currentMethod == "HEAD") {
                    null
                } else {
                    buildInitialRequestBody(request, hasMultipart)
                }
                builder.method(currentMethod, requestBody)

                val call = client.newCall(builder.build())
                activeCall = call
                val redirectNext: URI? = runCall(call).use { resp ->
                    val location = resp.header("Location")?.trim()
                    if (resp.code in setOf(301, 302, 303, 307, 308) && !location.isNullOrEmpty()) {
                        if (redirects >= PluginHttp.MAX_REDIRECTS) {
                            throw PluginException("HTTP 重定向次数超过上限（${PluginHttp.MAX_REDIRECTS}）")
                        }
                        val nextUri = currentUri.resolve(location)
                        PluginHttp.validateHttpUrl(nextUri.toString(), request.allowedDomains)
                        if (resp.code == 303 || ((resp.code == 301 || resp.code == 302) && currentMethod == "POST")) {
                            currentMethod = "GET"
                        }
                        if (!PluginHttp.sameOrigin(currentUri, nextUri)) {
                            currentHeaders = PluginHttp.stripCrossOriginHeaders(currentHeaders)
                        }
                        nextUri
                    } else {
                        val respHeaders = buildMap {
                            resp.headers.names().forEach { name ->
                                put(name, resp.headers.values(name).joinToString(", "))
                            }
                        }
                        val bodyText = if (PluginHttp.isBase64Response(request) && resp.isSuccessful) {
                            val bytes = resp.body.byteStream().use { PluginHttp.readBytesCapped(it) }
                            Base64.getEncoder().encodeToString(bytes)
                        } else {
                            val bytes = resp.body.byteStream().use {
                                PluginHttp.readBytesCapped(it, PluginHttp.MAX_TEXT_RESPONSE_BYTES)
                            }
                            PluginHttp.truncateBody(String(bytes, Charsets.UTF_8))
                        }
                        return PluginHttpResponse(
                            status = resp.code,
                            ok = resp.isSuccessful,
                            headers = respHeaders,
                            body = bodyText,
                        )
                    }
                }
                currentUri = redirectNext ?: break
                redirects++
            }
            throw PluginException("HTTP 重定向次数超过上限（${PluginHttp.MAX_REDIRECTS}）")
        } catch (e: CancellationException) {
            activeCall?.cancel()
            throw e
        } catch (e: PluginException) {
            activeCall?.cancel()
            throw e
        } catch (e: InterruptedIOException) {
            activeCall?.cancel()
            if (Thread.currentThread().isInterrupted) throw PluginException("网络请求已取消")
            throw PluginException("网络请求超时：${e.message ?: "超时"}")
        } catch (e: UnknownHostException) {
            activeCall?.cancel()
            val pluginCause = e.cause as? PluginException
            if (pluginCause != null) throw pluginCause
            throw PluginException("网络请求失败：${e.message ?: e.javaClass.simpleName}")
        } catch (e: Throwable) {
            if (Thread.currentThread().isInterrupted) {
                activeCall?.cancel()
                throw PluginException("网络请求已取消")
            }
            throw PluginException("网络请求失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun buildInitialRequestBody(request: PluginHttpRequest, hasMultipart: Boolean): RequestBody {
        val resolvedBody = request.resolvedBody
        return when {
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

/**
 * 跨平台插件 WebSocket 客户端（Android / Windows / Linux 共用）。
 */
class OkHttpPluginWebSocketClient(
    private val baseClient: OkHttpClient,
) : PluginWebSocketClient {

    private val wsClient: OkHttpClient = baseClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .dns(pluginValidatingDns(baseClient.dns, allowedDomains = null))
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(0, TimeUnit.MILLISECONDS)
        .build()

    override fun connect(
        request: PluginWsConnectRequest,
        listener: PluginWebSocketListener,
    ): PluginWebSocketHandle {
        PluginWebSocketHub.validateWsUrl(request.url, request.allowedDomains)
        val reqBuilder = Request.Builder().url(request.url)
        request.headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        val perConnectClient = if (request.allowedDomains == null) {
            wsClient
        } else {
            wsClient.newBuilder()
                .dns(pluginValidatingDns(baseClient.dns, request.allowedDomains))
                .build()
        }

        val socket = perConnectClient.newWebSocket(
            reqBuilder.build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) = listener.onOpen()
                override fun onMessage(webSocket: WebSocket, text: String) = listener.onMessage(text)
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(code, reason)
                }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = listener.onClosed(code, reason)
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val detail = buildString {
                        response?.code?.let { append("HTTP $it ") }
                        append(t.message ?: t.javaClass.simpleName)
                    }.trim()
                    listener.onError(detail)
                }
            },
        )
        return object : PluginWebSocketHandle {
            override fun send(text: String): Boolean = socket.send(text)
            override fun close(code: Int, reason: String) {
                socket.close(code.coerceIn(1000, 4999), reason)
            }
        }
    }
}

private fun pluginValidatingDns(delegate: Dns, allowedDomains: Set<String>?): Dns = Dns { hostname ->
    val addresses = delegate.lookup(hostname)
    try {
        PluginNetworkGuard.validateResolvedAddresses(hostname, addresses, allowedDomains)
    } catch (e: PluginException) {
        throw UnknownHostException(e.message ?: "SSRF 防护拦截：$hostname").apply { initCause(e) }
    }
    addresses
}
