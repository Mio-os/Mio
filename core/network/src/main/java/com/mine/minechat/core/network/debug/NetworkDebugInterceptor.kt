package com.mine.minechat.core.network.debug

import com.mine.minechat.core.model.NetworkLogEntry
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

// 请求体最多抄 [NetworkLogEntry.REQUEST_BODY_MAX_CHARS]（100 万字符）——ST 组装的提示词请求体可达
// 数百 KB，一个长会话 1M 字符级属常态；超出截断并置 requestBodyTruncated（截断条目详情页会明示
// 「无法成树」、导出会带不完整提示）。内存上界由 NetworkLogStore 的条数 + 正文字符总预算兜住。
private const val MaxBodyChars = NetworkLogEntry.REQUEST_BODY_MAX_CHARS

// 需要打码的敏感请求头（全小写比对）
private val SensitiveHeaders = setOf(
    "authorization", "x-api-key", "x-goog-api-key", "api-key", "proxy-authorization", "cookie",
)

/**
 * OkHttp 调试拦截器（网络抓包采集端）：
 *  - 请求发出即向 [NetworkLogStore] 追加条目（方法/URL/请求头/请求体，敏感头已打码）；
 *  - 响应到达补状态码/响应头/耗时；传输层异常补错误信息后原样抛出，不改变请求行为。
 *  - 不触碰响应体：SSE 流式正文消费不得（本期无响应体展示，peekBody 对流式会阻塞）。
 */
class NetworkDebugInterceptor(private val store: NetworkLogStore) : Interceptor {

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
            response
        } catch (e: IOException) {
            val duration = System.currentTimeMillis() - startedAt
            store.update(id) {
                it.copy(error = e.message ?: e.javaClass.simpleName, durationMs = duration)
            }
            throw e
        }
    }

    /** 抄请求体到缓冲（非流式/非一次性体才抄），UTF-8 解码；返回 (体文本, 是否被截断)。 */
    private fun peekRequestBody(request: Request): Pair<String?, Boolean> {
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

    /** 打码：保留「Bearer」类前缀词，令牌只留末 4 位。 */
    private fun maskSecret(value: String): String {
        val parts = value.split(" ", limit = 2)
        return if (parts.size == 2) "${parts[0]} ${maskToken(parts[1])}" else maskToken(value)
    }

    private fun maskToken(token: String): String =
        if (token.length <= 8) "••••" else "••••${token.takeLast(4)}"
}
