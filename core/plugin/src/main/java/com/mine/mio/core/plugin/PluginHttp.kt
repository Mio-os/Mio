package com.mine.mio.core.plugin

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import com.mine.mio.core.domain.tool.PluginMediaBody
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.util.Base64
import java.util.UUID

@Serializable
data class PluginHttpMultipartPart(
    val name: String,
    val value: String? = null,
    val filename: String? = null,
    val contentType: String? = null,
    val base64: String? = null,
)

@Serializable
data class PluginHttpMediaBody(val reference: String, val offset: Long = 0, val length: Long)

@Serializable
data class PluginHttpRequest(
    val url: String,
    val method: String = "GET",
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
    val timeoutMs: Int = PluginHttp.DEFAULT_TIMEOUT_MS,
    val responseType: String = PluginHttp.RESPONSE_TEXT,
    val multipart: List<PluginHttpMultipartPart> = emptyList(),
    val bodyMedia: PluginHttpMediaBody? = null,
    @Transient val resolvedBody: PluginMediaBody? = null,
    @Transient val allowedDomains: Set<String>? = null,
)

@Serializable
data class PluginHttpResponse(
    val status: Int,
    val ok: Boolean,
    val headers: Map<String, String> = emptyMap(),
    val body: String = "",
)

// 插件 HTTP 执行口：core:plugin 内置轻量默认实现（纯 JVM 可单测），app 装配面可注入共享 OkHttpClient 支持取消。
fun interface PluginHttpClient {
    fun execute(request: PluginHttpRequest): PluginHttpResponse
    suspend fun executeAsync(request: PluginHttpRequest): PluginHttpResponse =
        runInterruptible(Dispatchers.IO) { execute(request) }
}

// 通用 HTTP 协议解析、安全校验、Base64 二进制响应与 multipart/form-data 编码。
object PluginHttp {
    const val MAX_BODY_BYTES = 1_000_000
    const val MAX_TEXT_RESPONSE_BYTES = 16 * 1024 * 1024
    const val MAX_BINARY_BYTES = 10 * 1024 * 1024
    const val MAX_REDIRECTS = 5
    const val RESPONSE_TEXT = "text"
    const val RESPONSE_BASE64 = "base64"
    const val DEFAULT_TIMEOUT_MS = 15_000
    const val MIN_TIMEOUT_MS = 1_000
    const val MAX_TIMEOUT_MS = 60_000

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val allowedMethods = setOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD")

    val defaultHttpClient: PluginHttpClient = PluginHttpClient { req -> executeWithUrlConnection(req) }

    fun isBase64Response(request: PluginHttpRequest): Boolean =
        request.responseType.equals(RESPONSE_BASE64, ignoreCase = true)

    fun parseHttpRequest(rawJson: String): PluginHttpRequest {
        if (rawJson.isBlank()) throw PluginException("mio.http.request 缺少请求参数")
        val req = try {
            json.decodeFromString(PluginHttpRequest.serializer(), rawJson)
        } catch (e: Throwable) {
            throw PluginException("mio.http.request 参数格式非法：${e.message ?: "JSON 错误"}")
        }
        if (req.url.isBlank()) throw PluginException("mio.http.request 缺少 url")
        val method = req.method.trim().uppercase().ifEmpty { "GET" }
        if (method !in allowedMethods) throw PluginException("不支持的 HTTP 方法：$method")
        val respType = req.responseType.trim().lowercase().ifEmpty { RESPONSE_TEXT }
        if (respType != RESPONSE_TEXT && respType != RESPONSE_BASE64) {
            throw PluginException("不支持的 responseType：$respType（仅支持 text / base64）")
        }
        if (req.multipart.isNotEmpty() && (method == "GET" || method == "HEAD")) {
            throw PluginException("$method 请求不支持 multipart 上传")
        }
        req.multipart.forEach { part ->
            if (part.name.isBlank()) throw PluginException("multipart 字段缺少 name")
        }
        if (req.bodyMedia != null) {
            if (method == "GET" || method == "HEAD" || req.body != null || req.multipart.isNotEmpty()) {
                throw PluginException("bodyMedia 必须独立用于有请求体的方法")
            }
        }
        return req.copy(
            method = method,
            responseType = respType,
            timeoutMs = req.timeoutMs.coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS),
        )
    }

    fun validateHttpUrl(url: String, allowedDomains: Set<String>? = null): URI {
        val uri = try {
            URI(url)
        } catch (_: Throwable) {
            throw PluginException("URL 非法：$url")
        }
        PluginNetworkGuard.validateTarget(uri, setOf("http", "https"), allowedDomains)
        return uri
    }

    fun truncateBody(text: String): String =
        if (text.length > MAX_BODY_BYTES) {
            text.take(MAX_BODY_BYTES) + "\n（超 ${MAX_BODY_BYTES / 1000}K 字符已截断）"
        } else {
            text
        }

    fun decodeBase64Part(part: PluginHttpMultipartPart): ByteArray {
        val raw = part.base64.orEmpty().trim()
        val pure = raw.substringAfter("base64,", raw).replace(Regex("\\s+"), "")
        val bytes = try {
            Base64.getDecoder().decode(pure)
        } catch (_: Throwable) {
            throw PluginException("multipart 字段 ${part.name} 的 base64 内容非法")
        }
        if (bytes.size > MAX_BINARY_BYTES) {
            throw PluginException("multipart 字段 ${part.name} 超过 ${MAX_BINARY_BYTES / (1024 * 1024)} MB 上限")
        }
        return bytes
    }

    fun readBytesCapped(stream: InputStream, maxBytes: Int = MAX_BINARY_BYTES): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val read = stream.read(buf)
            if (read < 0) break
            total += read
            if (total > maxBytes) {
                throw PluginException("二进制响应体超过 ${maxBytes / (1024 * 1024)} MB 上限")
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    fun executeChecked(request: PluginHttpRequest, httpClient: PluginHttpClient): PluginHttpResponse =
        checked(request) { httpClient.execute(it) }

    suspend fun executeCheckedAsync(request: PluginHttpRequest, httpClient: PluginHttpClient): PluginHttpResponse =
        checked(request) { clamped ->
            withTimeoutOrNull(clamped.timeoutMs.toLong()) { httpClient.executeAsync(clamped) }
                ?: throw PluginException("网络请求超时")
        }

    private inline fun checked(request: PluginHttpRequest, execute: (PluginHttpRequest) -> PluginHttpResponse): PluginHttpResponse {
        validateHttpUrl(request.url, request.allowedDomains)
        if (request.bodyMedia != null && request.resolvedBody == null) throw PluginException("媒体请求体未授权")
        val clamped = request.copy(timeoutMs = request.timeoutMs.coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS))
        val resp = try {
            execute(clamped)
        } catch (e: CancellationException) {
            throw e
        } catch (e: PluginException) {
            throw e
        } catch (e: Throwable) {
            throw PluginException("网络请求失败：${e.message ?: e.javaClass.simpleName}")
        }
        if (isBase64Response(clamped) && resp.ok) {
            val maxB64Chars = MAX_BINARY_BYTES * 4 / 3 + 128
            if (resp.body.length > maxB64Chars) {
                throw PluginException("Base64 响应体超过上限")
            }
            return resp
        }
        return resp.copy(body = truncateBody(resp.body))
    }

    private fun executeWithUrlConnection(request: PluginHttpRequest): PluginHttpResponse {
        var currentUri = validateHttpUrl(request.url, request.allowedDomains)
        var currentMethod = request.method
        var currentHeaders = request.headers
        val hasMultipart = request.multipart.isNotEmpty()
        val hasBody = (request.body != null || request.resolvedBody != null) && currentMethod != "GET" && currentMethod != "HEAD"
        val boundary = if (hasMultipart) "----MioBoundary${UUID.randomUUID().toString().replace("-", "")}" else ""

        var redirects = 0
        while (true) {
            val conn = (currentUri.toURL().openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = currentMethod
                connectTimeout = request.timeoutMs
                readTimeout = request.timeoutMs
                currentHeaders.forEach { (k, v) ->
                    if (!hasMultipart || !k.equals("Content-Type", ignoreCase = true)) {
                        setRequestProperty(k, v)
                    }
                }
                if (redirects == 0) {
                    if (hasMultipart) {
                        doOutput = true
                        setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                    } else if (hasBody) {
                        doOutput = true
                        if (currentHeaders.keys.none { it.equals("Content-Type", ignoreCase = true) }) {
                            setRequestProperty("Content-Type", if (request.resolvedBody != null) "application/octet-stream" else "application/json")
                        }
                        request.resolvedBody?.let { setFixedLengthStreamingMode(it.length) }
                    }
                }
            }
            try {
                if (redirects == 0) {
                    if (hasMultipart) {
                        conn.outputStream.use { os -> writeMultipart(os, boundary, request.multipart) }
                    } else if (hasBody) {
                        conn.outputStream.use { os ->
                            request.resolvedBody?.writeTo(os) ?: os.write(request.body!!.toByteArray(Charsets.UTF_8))
                        }
                    }
                }
                val code = conn.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    val loc = conn.getHeaderField("Location")?.trim().orEmpty()
                    if (loc.isNotEmpty()) {
                        redirects++
                        if (redirects > MAX_REDIRECTS) {
                            throw PluginException("HTTP 重定向次数超过上限（$MAX_REDIRECTS）")
                        }
                        val nextUri = try {
                            currentUri.resolve(loc)
                        } catch (_: Throwable) {
                            throw PluginException("重定向地址非法：$loc")
                        }
                        validateHttpUrl(nextUri.toString(), request.allowedDomains)
                        if (!sameOrigin(currentUri, nextUri)) {
                            currentHeaders = stripCrossOriginHeaders(currentHeaders)
                        }
                        currentUri = nextUri
                        if (code == 303 || ((code == 301 || code == 302) && currentMethod == "POST")) {
                            currentMethod = "GET"
                        }
                        continue
                    }
                }
                val ok = code in 200..299
                val stream = if (ok) conn.inputStream else conn.errorStream
                val bodyText = if (isBase64Response(request) && ok) {
                    val bytes = stream?.use { readBytesCapped(it) } ?: ByteArray(0)
                    Base64.getEncoder().encodeToString(bytes)
                } else {
                    val bytes = stream?.use { readBytesCapped(it, MAX_TEXT_RESPONSE_BYTES) }
                    if (bytes == null) "HTTP $code（无响应体）" else truncateBody(String(bytes, Charsets.UTF_8))
                }
                val respHeaders = buildMap {
                    conn.headerFields?.forEach { (k, vals) ->
                        if (!k.isNullOrBlank() && !vals.isNullOrEmpty()) put(k, vals.joinToString(", "))
                    }
                }
                return PluginHttpResponse(status = code, ok = ok, headers = respHeaders, body = bodyText)
            } finally {
                conn.disconnect()
            }
        }
    }

    fun sameOrigin(a: URI, b: URI): Boolean =
        a.scheme.equals(b.scheme, ignoreCase = true) &&
            a.host.equals(b.host, ignoreCase = true) &&
            effectivePort(a) == effectivePort(b)

    fun stripCrossOriginHeaders(headers: Map<String, String>): Map<String, String> =
        headers.filterKeys { k ->
            !k.equals("Authorization", ignoreCase = true) &&
                !k.equals("Cookie", ignoreCase = true) &&
                !k.equals("Proxy-Authorization", ignoreCase = true)
        }

    private fun effectivePort(uri: URI): Int = when {
        uri.port > 0 -> uri.port
        uri.scheme.equals("https", ignoreCase = true) -> 443
        else -> 80
    }

    private fun writeMultipart(
        out: java.io.OutputStream,
        boundary: String,
        parts: List<PluginHttpMultipartPart>,
    ) {
        for (part in parts) {
            val safeName = part.name.replace("\"", "_")
            out.write("--$boundary\r\n".toByteArray(Charsets.UTF_8))
            if (part.base64 != null) {
                val bytes = decodeBase64Part(part)
                val filename = (part.filename?.takeIf { it.isNotBlank() } ?: "file.bin").replace("\"", "_")
                val mime = part.contentType?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
                out.write("Content-Disposition: form-data; name=\"$safeName\"; filename=\"$filename\"\r\n".toByteArray(Charsets.UTF_8))
                out.write("Content-Type: $mime\r\n\r\n".toByteArray(Charsets.UTF_8))
                out.write(bytes)
                out.write("\r\n".toByteArray(Charsets.UTF_8))
            } else if (!part.filename.isNullOrBlank()) {
                val filename = part.filename.replace("\"", "_")
                val mime = part.contentType?.takeIf { it.isNotBlank() } ?: "text/plain; charset=utf-8"
                out.write("Content-Disposition: form-data; name=\"$safeName\"; filename=\"$filename\"\r\n".toByteArray(Charsets.UTF_8))
                out.write("Content-Type: $mime\r\n\r\n".toByteArray(Charsets.UTF_8))
                out.write((part.value ?: "").toByteArray(Charsets.UTF_8))
                out.write("\r\n".toByteArray(Charsets.UTF_8))
            } else {
                out.write("Content-Disposition: form-data; name=\"$safeName\"\r\n\r\n".toByteArray(Charsets.UTF_8))
                out.write((part.value ?: "").toByteArray(Charsets.UTF_8))
                out.write("\r\n".toByteArray(Charsets.UTF_8))
            }
        }
        out.write("--$boundary--\r\n".toByteArray(Charsets.UTF_8))
    }
}
