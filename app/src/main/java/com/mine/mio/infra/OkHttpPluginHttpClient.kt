package com.mine.mio.infra

import com.mine.mio.core.plugin.PluginBridges
import com.mine.mio.core.plugin.PluginException
import com.mine.mio.core.plugin.PluginHttpClient
import com.mine.mio.core.plugin.PluginHttpRequest
import com.mine.mio.core.plugin.PluginHttpResponse
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit

// 插件 HTTP 执行器（app 装配面实现）：复用核心共享 OkHttpClient，支持自定义请求头、超时控制与协程中断取消。
class OkHttpPluginHttpClient(
    private val baseClient: OkHttpClient,
) : PluginHttpClient {

    override fun execute(request: PluginHttpRequest): PluginHttpResponse {
        PluginBridges.validateHttpUrl(request.url)
        val timeout = request.timeoutMs.toLong()
        val client = baseClient.newBuilder()
            .connectTimeout(timeout, TimeUnit.MILLISECONDS)
            .readTimeout(timeout, TimeUnit.MILLISECONDS)
            .writeTimeout(timeout, TimeUnit.MILLISECONDS)
            .build()

        val builder = Request.Builder().url(request.url)
        request.headers.forEach { (k, v) -> builder.header(k, v) }

        val method = request.method.uppercase()
        val requestBody = if (method == "GET" || method == "HEAD") {
            null
        } else {
            val contentType = request.headers.entries
                .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
                ?.value
                ?: "application/json; charset=utf-8"
            (request.body ?: "").toRequestBody(contentType.toMediaTypeOrNull())
        }
        builder.method(method, requestBody)

        val call = client.newCall(builder.build())
        return try {
            call.execute().use { resp ->
                val rawBody = resp.body?.string().orEmpty()
                val respHeaders = buildMap {
                    resp.headers.names().forEach { name ->
                        put(name, resp.headers.values(name).joinToString(", "))
                    }
                }
                PluginHttpResponse(
                    status = resp.code,
                    ok = resp.isSuccessful,
                    headers = respHeaders,
                    body = PluginBridges.truncateBody(rawBody),
                )
            }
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
}
