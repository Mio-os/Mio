package com.mine.mio.core.network.debug

import com.mine.mio.core.domain.debug.HttpCaptureGate
import com.mine.mio.core.model.NetworkLogEntry
import com.mine.mio.core.model.NativeWebSearch
import com.mine.mio.core.model.ResponseBodyStatus
import com.mine.mio.core.network.http.BoundedSink
import com.mine.mio.core.network.http.ResponseSizeLimitException
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okio.buffer
import okio.sink
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

// 需要打码的敏感请求头（全小写比对）
private val SensitiveHeaders = setOf(
    "authorization", "x-subscription-token", "x-api-key", "xi-api-key", "x-goog-api-key", "api-key",
    "proxy-authorization", "cookie", "set-cookie", "x-auth-token",
)

private val SensitiveQueryParams = setOf(
    "key", "api_key", "apikey", "token", "access_token", "secret", "sig", "auth", "password",
)

// 非 2xx 错误体的主动抄取上限：只在 Content-Length 已知（0…64KB）时抄，不为抓包阻塞请求线程
private const val ErrorBodyPeekMaxBytes = 64L * 1024

// 单条请求体抓包落盘上限（8 MiB）：防止大附件/多图 Base64 请求在抓包阶段无界写盘
internal const val MaxSingleRequestBodyCaptureBytes = 8L * 1024 * 1024

// 请求可省略正文抓包，仍记录状态码和耗时。
internal object PrivateRequestBody

// 仍记录状态码与耗时，省略可能回显连接信息的错误正文。
internal object PrivateErrorBody

// 应用层与网络层拦截器之间的条目关联键：用于把 OkHttp BridgeInterceptor 补全后的真实请求头回填到同一条目。
private data class CaptureEntryId(val id: String)

// OkHttp 调试拦截器（网络抓包采集端）：请求发出即追加条目（敏感头打码），响应补状态码/耗时；
// 配套 wireHeadersInterceptor 挂在网络层，回填 OkHttp 自动附加的 Host / User-Agent / Accept-Encoding 等真实请求头；
// 响应体按开关包三通管边读边抄，非 2xx 主动抄错误体，异常补错误信息后原样抛出
class NetworkDebugInterceptor(
    private val store: NetworkLogStore,
    // 响应体采集闸（设置页「记录 HTTP 响应体」的同步快照；关 = 连 tee 都不包）
    private val gate: HttpCaptureGate = HttpCaptureGate(),
    // 响应体采集上限（仅为可测可注入）
    private val responseBodyMaxChars: Int = NetworkLogEntry.RESPONSE_BODY_MAX_CHARS,
    // 单条请求体抓包落盘上限（仅为可测可注入）
    private val maxRequestBodyCaptureBytes: Long = MaxSingleRequestBodyCaptureBytes,
) : Interceptor {

    private val counter = AtomicLong()

    // 网络层配套拦截器：运行在 OkHttp BridgeInterceptor 之后，回填真实发出的完整请求头（敏感头照常打码）。
    val wireHeadersInterceptor: Interceptor = Interceptor { chain ->
        val wireRequest = chain.request()
        wireRequest.tag(CaptureEntryId::class.java)?.let { (id) ->
            store.update(id) { it.copy(requestHeaders = maskedHeaders(wireRequest.headers)) }
        }
        chain.proceed(wireRequest)
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val id = "${System.currentTimeMillis()}-${counter.incrementAndGet()}"
        val startedAt = System.currentTimeMillis()
        val captured = captureRequestBody(id, request)
        store.append(
            NetworkLogEntry(
                id = id,
                timestamp = startedAt,
                method = request.method,
                url = maskedUrl(request.url),
                requestHeaders = maskedHeaders(request.headers),
                requestBodyBytes = captured?.getOrNull(),
                requestBodyCaptureFailed = captured?.isFailure == true,
            ),
        )
        val tagged = request.newBuilder().tag(CaptureEntryId::class.java, CaptureEntryId(id)).build()
        return try {
            val response = chain.proceed(tagged)
            val duration = System.currentTimeMillis() - startedAt
            store.update(id) {
                it.copy(
                    responseCode = response.code,
                    responseHeaders = maskedHeaders(response.headers),
                    durationMs = duration,
                )
            }
            if (request.tag(NativeWebSearch::class.java) == NativeWebSearch.GEMINI) response
            else captureResponse(id, response, isCallCanceled = { chain.call().isCanceled() })
        } catch (e: IOException) {
            val duration = System.currentTimeMillis() - startedAt
            val cancelled = chain.call().isCanceled()
            store.update(id) {
                it.copy(
                    error = formatThrowableChain(e),
                    cancelSource = if (cancelled) "okhttp-call-cancel" else null,
                    durationMs = duration,
                )
            }
            throw e
        }
    }

    // 文本响应一律挂元数据终态观察；仅 gate.enabled=true 时抄正文；非 2xx 保持既有错误体主动抄取策略。
    private fun captureResponse(id: String, response: Response, isCallCanceled: () -> Boolean): Response {
        val body = response.body ?: return response
        if (!isTextualContentType(response.header("Content-Type"))) return response
        // 非 2xx：开闸且非隐私错误时先尝试抄一份小错误体；未完成 EOF（关闸/未知长度/超上限/隐私错误）仍挂零拷贝终态观察，避免永久停在 PENDING。
        if (!response.isSuccessful) {
            val peeked = if (gate.enabled && response.request.tag(PrivateErrorBody::class.java) == null) {
                captureErrorBody(id, response)
            } else false
            if (peeked) return response
        }
        val captureBody = response.isSuccessful && gate.enabled
        val captured = CapturingResponseBody(
            delegate = body,
            maxChars = responseBodyMaxChars,
            captureBody = captureBody,
            isCallCanceled = isCallCanceled,
        ) { progress ->
            store.update(id) {
                it.copy(
                    responseBody = progress.text ?: it.responseBody,
                    responseBodyBytes = progress.bytes,
                    responseBodyTruncated = progress.truncated,
                    responseBodyDone = progress.done,
                    responseBodyStatus = progress.status,
                    responseBodyError = progress.error ?: it.responseBodyError,
                    lastByteAt = progress.lastByteAt ?: it.lastByteAt,
                    cancelSource = progress.cancelSource ?: it.cancelSource,
                )
            }
        }
        return response.newBuilder().body(captured).build()
    }

    // 非 2xx 主动抄取：只在声明长度已知且 ≤ 上限时读，成功写 EOF 后返回 true。
    private fun captureErrorBody(id: String, response: Response): Boolean {
        val length = response.body?.contentLength() ?: return false
        if (length < 0 || length > ErrorBodyPeekMaxBytes) return false
        val text = runCatching { response.peekBody(length).string() }.getOrNull() ?: return false
        store.update(id) {
            it.copy(
                responseBody = text,
                responseBodyBytes = length,
                responseBodyTruncated = false,
                responseBodyDone = true,
                responseBodyStatus = ResponseBodyStatus.EOF,
                lastByteAt = System.currentTimeMillis(),
            )
        }
        return true
    }

    // 仅抓取可重复读取的正文，并严守单条落盘上限；超限或失败不影响原始请求发送。
    private fun captureRequestBody(id: String, request: Request): Result<Long>? {
        val body = request.body ?: return null
        if (request.tag(PrivateRequestBody::class.java) != null || body.isDuplex() || body.isOneShot()) return null
        val declared = runCatching { body.contentLength() }.getOrDefault(-1L)
        if (declared > maxRequestBodyCaptureBytes) {
            return Result.failure(ResponseSizeLimitException("请求体超过抓包上限（最大 $maxRequestBodyCaptureBytes 字节）"))
        }
        return try {
            Result.success(
                store.capture(id) { file ->
                    BoundedSink(file.sink(), maxRequestBodyCaptureBytes, "请求体抓包").buffer().use { sink ->
                        body.writeTo(sink)
                    }
                },
            )
        } catch (e: Exception) {
            // 采集失败仍发送原始请求。
            Result.failure(e)
        }
    }

    private fun maskedUrl(url: okhttp3.HttpUrl): String {
        if (url.querySize == 0) return url.toString()
        val hasSensitive = (0 until url.querySize).any { i ->
            url.queryParameterName(i).lowercase() in SensitiveQueryParams
        }
        if (!hasSensitive) return url.toString()
        val builder = url.newBuilder().query(null)
        for (i in 0 until url.querySize) {
            val name = url.queryParameterName(i)
            val value = url.queryParameterValue(i)
            if (name.lowercase() in SensitiveQueryParams && value != null) {
                builder.addQueryParameter(name, maskToken(value))
            } else {
                builder.addQueryParameter(name, value)
            }
        }
        return builder.build().toString()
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
