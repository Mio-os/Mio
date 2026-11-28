package com.mine.mio.server

import com.mine.mio.core.domain.repository.AutoStartJumpResult
import com.mine.mio.core.domain.repository.MobileAdbState
import com.mine.mio.core.domain.repository.MobileStatusRepository
import com.mine.mio.core.domain.repository.SystemPermissionGateway
import com.mine.mio.core.domain.repository.SystemPermissionSnapshot
import com.mine.mio.core.domain.tool.DaemonState
import com.mine.mio.core.domain.tool.KeepAliveControl
import com.mine.mio.core.plugin.PluginException
import com.mine.mio.core.plugin.PluginHttp
import com.mine.mio.core.plugin.PluginHttpClient
import com.mine.mio.core.plugin.PluginHttpMultipartPart
import com.mine.mio.core.plugin.PluginHttpRequest
import com.mine.mio.core.plugin.PluginHttpResponse
import com.mine.mio.core.plugin.PluginWebSocketClient
import com.mine.mio.core.plugin.PluginWebSocketHandle
import com.mine.mio.core.plugin.PluginWebSocketHub
import com.mine.mio.core.plugin.PluginWebSocketListener
import com.mine.mio.core.plugin.PluginWsConnectRequest
import com.mine.mio.core.tools.util.executeCancellable
import java.io.InterruptedIOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

internal class ServerPluginHttpClient(private val baseClient: OkHttpClient) : PluginHttpClient {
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
            if (!hasMultipart || !k.equals("Content-Type", ignoreCase = true)) builder.header(k, v)
        }
        val method = request.method.uppercase()
        val resolvedBody = request.resolvedBody
        val requestBody: RequestBody? = when {
            method == "GET" || method == "HEAD" -> null
            hasMultipart -> buildMultipart(request.multipart)
            resolvedBody != null -> object : RequestBody() {
                override fun contentType() = (request.headers.entries.firstOrNull {
                    it.key.equals("Content-Type", ignoreCase = true)
                }?.value ?: "application/octet-stream").toMediaTypeOrNull()
                override fun contentLength() = resolvedBody.length
                override fun writeTo(sink: okio.BufferedSink) = resolvedBody.writeTo(sink.outputStream())
            }
            else -> {
                val ct = request.headers.entries.firstOrNull {
                    it.key.equals("Content-Type", ignoreCase = true)
                }?.value ?: "application/json; charset=utf-8"
                (request.body ?: "").toRequestBody(ct.toMediaTypeOrNull())
            }
        }
        builder.method(method, requestBody)
        val call = client.newCall(builder.build())
        return try {
            runCall(call).use { resp ->
                val headers = buildMap {
                    resp.headers.names().forEach { put(it, resp.headers.values(it).joinToString(", ")) }
                }
                val body = if (PluginHttp.isBase64Response(request) && resp.isSuccessful) {
                    Base64.getEncoder().encodeToString(
                        resp.body.byteStream().use { PluginHttp.readBytesCapped(it) },
                    )
                } else {
                    PluginHttp.truncateBody(resp.body.string())
                }
                PluginHttpResponse(resp.code, resp.isSuccessful, headers, body)
            }
        } catch (e: CancellationException) {
            call.cancel(); throw e
        } catch (e: PluginException) {
            call.cancel(); throw e
        } catch (e: InterruptedIOException) {
            call.cancel()
            throw PluginException(if (Thread.currentThread().isInterrupted) "网络请求已取消" else "网络请求超时：${e.message ?: "超时"}")
        } catch (e: Throwable) {
            if (Thread.currentThread().isInterrupted) call.cancel()
            throw PluginException("网络请求失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun buildMultipart(parts: List<PluginHttpMultipartPart>): RequestBody {
        val mb = MultipartBody.Builder().setType(MultipartBody.FORM)
        for (part in parts) {
            when {
                part.base64 != null -> {
                    val bytes = PluginHttp.decodeBase64Part(part)
                    val name = part.filename?.takeIf { it.isNotBlank() } ?: "file.bin"
                    val mime = (part.contentType?.takeIf { it.isNotBlank() } ?: "application/octet-stream").toMediaTypeOrNull()
                    mb.addFormDataPart(part.name, name, bytes.toRequestBody(mime))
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

internal class ServerPluginWebSocketClient(baseClient: OkHttpClient) : PluginWebSocketClient {
    private val wsClient = baseClient.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(0, TimeUnit.MILLISECONDS)
        .build()

    override fun connect(request: PluginWsConnectRequest, listener: PluginWebSocketListener): PluginWebSocketHandle {
        PluginWebSocketHub.validateWsUrl(request.url)
        val req = Request.Builder().url(request.url).apply {
            request.headers.forEach { (k, v) -> header(k, v) }
        }.build()
        val socket = wsClient.newWebSocket(
            req,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) = listener.onOpen()
                override fun onMessage(webSocket: WebSocket, text: String) = listener.onMessage(text)
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, reason) }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = listener.onClosed(code, reason)
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    listener.onError(t.message ?: t.javaClass.simpleName)
                }
            },
        )
        return object : PluginWebSocketHandle {
            override fun send(text: String) = socket.send(text)
            override fun close(code: Int, reason: String) { socket.close(code.coerceIn(1000, 4999), reason) }
        }
    }
}

internal object HeadlessMobileStatusRepository : MobileStatusRepository {
    override val accessibilityEnabled: Flow<Boolean> = flowOf(false)
    override val captureReady: Flow<Boolean> = flowOf(false)
    override val adbState: Flow<MobileAdbState> = flowOf(MobileAdbState.UNAVAILABLE)
    override fun requestAdbPermission() {}
    override suspend fun refresh() {}
}

internal object HeadlessSystemPermissionGateway : SystemPermissionGateway {
    override fun snapshot() = SystemPermissionSnapshot()
    override fun openNotificationSettings() {}
    override fun requestBatteryOptimization() {}
    override fun openAutoStartSettings() = AutoStartJumpResult.SYSTEM_SETTINGS_FALLBACK
    override fun openAssociatedStartSettings() = AutoStartJumpResult.SYSTEM_SETTINGS_FALLBACK
    override fun openOverlaySettings() {}
    override fun openAllFilesSettings() {}
    override fun openAccessibilitySettings() {}
    override fun openShizukuApp() = false
    override fun openAppDetailsSettings() {}
}

internal object HeadlessKeepAliveControl : KeepAliveControl {
    override val daemonState: StateFlow<DaemonState> = MutableStateFlow(DaemonState(running = true))
    override fun isBatteryOptimizationIgnored() = true
    override fun requestIgnoreBatteryOptimization() {}
    override fun isNotificationAllowed() = false
    override fun openNotificationSettings() {}
    override fun openAutoStartSettings() {}
    override fun syncDaemonState() {}
}
