package com.mine.minechat.core.network.debug

import com.mine.minechat.core.domain.debug.HttpCaptureGate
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

// 非 2xx 错误体的主动抄取上限：错误体是几百字节的 JSON 片段，超过这个体积就不是给人看的了。
// 只在 Content-Length 已知（0…64KB）时抄——长度未知（chunked）时放弃，绝不为抓包阻塞请求线程。
private const val ErrorBodyPeekMaxBytes = 64L * 1024

/**
 * OkHttp 调试拦截器（网络抓包采集端）：
 *  - 请求发出即向 [NetworkLogStore] 追加条目（方法/URL/请求头/请求体，敏感头已打码）；
 *  - 响应到达补状态码/响应头/耗时；
 *  - **响应体**（调试开关开时）：给 `ResponseBody` 包一层三通管 [CapturingResponseBody]——
 *    下游读多少字节就抄多少，流式 SSE 也**边读边抄逐 chunk 落盘**，不额外读、不阻塞、不改时序
 *    （这正是当初不做的原因：`peekBody` 会把整条流读光并阻塞，绝不能用在 SSE 上）；
 *  - 二进制响应（图片/音频/视频，见 [isTextualContentType]）不包、零拷贝；
 *  - **非 2xx 主动抄一份**：下游多半只看状态码就走（chat 流连 body 都不读），不主动抄就永远看不到错误 JSON；
 *    只在 Content-Length 已知且 ≤ 64KB 时用 `peekBody` 读（peek 源不消耗原 body，下游照常可读）；
 *  - 传输层异常补错误信息后原样抛出，不改变请求行为。
 */
class NetworkDebugInterceptor(
    private val store: NetworkLogStore,
    /** 响应体采集闸（设置页「记录 HTTP 响应体」的同步快照；关 = 连 tee 都不包）。 */
    private val gate: HttpCaptureGate = HttpCaptureGate(),
    /** 响应体采集上限（只为可测可注入，生产值 = [NetworkLogEntry.RESPONSE_BODY_MAX_CHARS]）。 */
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
            captureResponse(id, response)
        } catch (e: IOException) {
            val duration = System.currentTimeMillis() - startedAt
            store.update(id) {
                it.copy(error = e.message ?: e.javaClass.simpleName, durationMs = duration)
            }
            throw e
        }
    }

    /** 开关开且是文本响应 → 包三通管（逐条回写正文）；非 2xx 走主动抄取；否则原响应零改动返回。 */
    private fun captureResponse(id: String, response: Response): Response {
        if (!gate.enabled) return response
        val body = response.body ?: return response
        if (!isTextualContentType(response.header("Content-Type"))) return response
        // 非 2xx：下游多半只看状态码就走（chat 流正是如此，压根不读 body）⇒ 这里主动抄一份，
        // 否则「最该看的错误 JSON」永远是空。peekBody 用 peek 源，原 body 仍完好、下游照常可读。
        if (!response.isSuccessful) {
            captureErrorBody(id, response)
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

    /** 非 2xx 主动抄取：只在声明长度已知且 ≤ [ErrorBodyPeekMaxBytes] 时读，避免为抓包阻塞请求线程。 */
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