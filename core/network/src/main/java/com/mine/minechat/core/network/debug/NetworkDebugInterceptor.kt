package com.mine.minechat.core.network.debug

import com.mine.minechat.core.domain.debug.HttpCaptureGate
import com.mine.minechat.core.model.NetworkLogEntry
import com.mine.minechat.core.model.NativeWebSearch
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

// 请求体最多抄 100 万字符（NetworkLogEntry.REQUEST_BODY_MAX_CHARS），超出截断；内存上界由 NetworkLogStore 兜住
private const val MaxBodyChars = NetworkLogEntry.REQUEST_BODY_MAX_CHARS

// 需要打码的敏感请求头（全小写比对）
private val SensitiveHeaders = setOf(
    "authorization", "x-subscription-token", "x-api-key", "xi-api-key", "x-goog-api-key", "api-key",
    "proxy-authorization", "cookie",
)

// 非 2xx 错误体的主动抄取上限：只在 Content-Length 已知（0…64KB）时抄，不为抓包阻塞请求线程
private const val ErrorBodyPeekMaxBytes = 64L * 1024

// 请求可省略正文抓包，仍记录状态码和耗时。
internal object PrivateRequestBody

// 仍记录状态码与耗时，省略可能回显连接信息的错误正文。
internal object PrivateErrorBody

// OkHttp 调试拦截器（网络抓包采集端）：请求发出即追加条目（敏感头打码），响应补状态码/耗时；
// 响应体按开关包三通管边读边抄，非 2xx 主动抄错误体，异常补错误信息后原样抛出
class NetworkDebugInterceptor(
    private val store: NetworkLogStore,
    // 响应体采集闸（设置页「记录 HTTP 响应体」的同步快照；关 = 连 tee 都不包）
    private val gate: HttpCaptureGate = HttpCaptureGate(),
    // 响应体采集上限（仅为可测可注入）
    private val responseBodyMaxChars: Int = NetworkLogEntry.RESPONSE_BODY_MAX_CHARS,
) : Interceptor {

    private val counter = AtomicLong()

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val id = "${System.currentTimeMillis()}-${counter.incrementAndGet()}"
        val startedAt = System.currentTimeMillis()
        val (body, truncated) = peekRequestBody(request)
        store.append(
            NetworkLogEntry(
                id = id,
                timestamp = startedAt,
                method = request.method,
                url = request.url.toString(),
                requestHeaders = maskedHeaders(request.headers),
                requestBody = body,
                requestBodyTruncated = truncated,
            ),
        )
        return try {
            val response = chain.proceed(request)
            val duration = System.currentTimeMillis() - startedAt
            store.update(id) {
                it.copy(
                    responseCode = response.code,
                    responseHeaders = maskedHeaders(response.headers),
                    durationMs = duration,
                )
            }
            if (request.tag(NativeWebSearch::class.java) == NativeWebSearch.GEMINI) response else captureResponse(id, response)
        } catch (e: IOException) {
            val duration = System.currentTimeMillis() - startedAt
            store.update(id) {
                it.copy(error = e.message ?: e.javaClass.simpleName, durationMs = duration)
            }
            throw e
        }
    }

    // 开关开且是文本响应 → 包三通管；非 2xx 走主动抄取；否则原响应零改动返回
    private fun captureResponse(id: String, response: Response): Response {
        if (!gate.enabled) return response
        val body = response.body ?: return response
        if (!isTextualContentType(response.header("Content-Type"))) return response
        // 非 2xx：下游多半只看状态码就走，这里主动抄一份错误体
        if (!response.isSuccessful) {
            if (response.request.tag(PrivateErrorBody::class.java) == null) captureErrorBody(id, response)
            return response
        }
        val captured = CapturingResponseBody(body, responseBodyMaxChars) { text, bytes, truncated, done ->
            store.update(id) {
                it.copy(
                    responseBody = text,
                    responseBodyBytes = bytes,
                    responseBodyTruncated = truncated,
                    responseBodyDone = done,
                )
            }
        }
        return response.newBuilder().body(captured).build()
    }

    // 非 2xx 主动抄取：只在声明长度已知且 ≤ 上限时读
    private fun captureErrorBody(id: String, response: Response) {
        val length = response.body?.contentLength() ?: return
        if (length < 0 || length > ErrorBodyPeekMaxBytes) return
        val text = runCatching { response.peekBody(length).string() }.getOrNull() ?: return
        store.update(id) {
            it.copy(
                responseBody = text,
                responseBodyBytes = length,
                responseBodyTruncated = false,
                responseBodyDone = true,
            )
        }
    }

    // 抄请求体到缓冲（非流式/非一次性体才抄），UTF-8 解码；返回 (体文本, 是否被截断)
    private fun peekRequestBody(request: Request): Pair<String?, Boolean> {
        if (request.tag(PrivateRequestBody::class.java) != null) return null to false
        val body = request.body ?: return null to false
        if (body.isDuplex() || body.isOneShot()) return null to false
        return runCatching {
            val buffer = Buffer()
            body.writeTo(buffer)
            val full = buffer.readUtf8()
            if (full.length > MaxBodyChars) full.take(MaxBodyChars) to true else full to false
        }.getOrDefault(null to false)
    }

    private fun maskedHeaders(headers: Headers): Map<String, String> =
        headers.toMultimap().mapValues { (name, values) ->
            val value = values.joinToString(", ")
            if (name.lowercase() in SensitiveHeaders) maskSecret(value) else value
        }

    // 打码：保留「Bearer」类前缀词，令牌只留末 4 位
    private fun maskSecret(value: String): String {
        val parts = value.split(" ", limit = 2)
        return if (parts.size == 2) "${parts[0]} ${maskToken(parts[1])}" else maskToken(value)
    }

    private fun maskToken(token: String): String =
        if (token.length <= 8) "••••" else "••••${token.takeLast(4)}"
}
