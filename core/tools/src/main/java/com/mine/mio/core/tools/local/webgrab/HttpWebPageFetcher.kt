package com.mine.mio.core.tools.local.webgrab

import com.mine.mio.core.domain.tool.Tool
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

// 纯 JVM 网页抓取实现（桌面 / 服务端无 WebView 时使用）：OkHttp 抓取 HTML + Jsoup 去噪与正文/Markdown 提取。
// 静态页面完整支持 markdown / html / text 三档；纯前端 SPA 空壳由 WebGrabComposer 提示切换 format=html。
class HttpWebPageFetcher internal constructor(
    client: OkHttpClient,
    private val userAgent: String = DEFAULT_USER_AGENT,
    private val urlChecker: (String) -> String? = WebGrabSsrfGuard::checkUrl,
    private val addressBlocker: (InetAddress) -> Boolean = WebGrabSsrfGuard::isBlockedAddress,
    private val maxBodyBytes: Int = MAX_BODY_BYTES,
) : WebPageFetcher {

    constructor(
        client: OkHttpClient,
        userAgent: String = DEFAULT_USER_AGENT,
    ) : this(
        client = client,
        userAgent = userAgent,
        urlChecker = WebGrabSsrfGuard::checkUrl,
        addressBlocker = WebGrabSsrfGuard::isBlockedAddress,
        maxBodyBytes = MAX_BODY_BYTES,
    )

    private val safeClient: OkHttpClient = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .dns(validatingDns(client.dns, addressBlocker))
        .build()

    override suspend fun fetch(url: String, format: GrabFormat): GrabOutcome = withContext(Dispatchers.IO) {
        if (format is GrabFormat.Custom) {
            return@withContext GrabOutcome.Fail("HTTP 抓取器不支持自定义页面 JS 抽取")
        }
        urlChecker(url)?.let { return@withContext GrabOutcome.Fail(it) }
        try {
            executeWithRedirects(url, format)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            currentCoroutineContext().ensureActive()
            GrabOutcome.Fail("网页请求失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    private suspend fun executeWithRedirects(
        initialUrl: String,
        format: GrabFormat,
    ): GrabOutcome {
        var currentUrl = initialUrl
        var redirects = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val reqBuilder = Request.Builder()
                .url(currentUrl)
                .header("User-Agent", userAgent)
            WebGrabHeaders.headersFor(currentUrl).forEach { (k, v) -> reqBuilder.header(k, v) }
            val call = safeClient.newCall(reqBuilder.build())
            val step = withCancellableCall(call) {
                call.awaitResponse().use { resp -> handleResponse(resp, format, redirects) }
            }
            when (step) {
                is StepResult.Done -> return step.outcome
                is StepResult.Redirect -> {
                    urlChecker(step.nextUrl)?.let { return GrabOutcome.Fail(it) }
                    currentUrl = step.nextUrl
                    redirects++
                }
            }
        }
    }

    private suspend fun handleResponse(resp: Response, format: GrabFormat, redirects: Int): StepResult {
        val code = resp.code
        val location = resp.header("Location")?.trim().orEmpty()
        if (code in REDIRECT_CODES && location.isNotEmpty()) {
            if (redirects >= MAX_REDIRECTS) {
                return StepResult.Done(GrabOutcome.Fail("网页重定向次数超过上限（$MAX_REDIRECTS）"))
            }
            val nextUrl = resp.request.url.resolve(location)?.toString()
                ?: return StepResult.Done(GrabOutcome.Fail("重定向地址非法：$location"))
            return StepResult.Redirect(nextUrl)
        }
        if (WebGrabHeaders.isRejected(code)) {
            return StepResult.Done(GrabOutcome.Fail(WebGrabHeaders.rejectionHint(code)))
        }
        if (!resp.isSuccessful) {
            return StepResult.Done(GrabOutcome.Fail("HTTP $code：站点没有返回正常页面"))
        }
        val body = resp.body
        if (body.contentLength() > maxBodyBytes.toLong()) {
            return StepResult.Done(GrabOutcome.Fail("网页响应体超过 ${maxBodyBytes / (1024 * 1024)} MiB 安全上限，已中止读取"))
        }
        val bytes = body.byteStream().use { readBodyCapped(it, maxBodyBytes) }
            ?: return StepResult.Done(GrabOutcome.Fail("网页响应体超过 ${maxBodyBytes / (1024 * 1024)} MiB 安全上限，已中止读取"))
        val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
        val rawHtml = String(bytes, charset)
        val finalUrl = resp.request.url.toString()
        val converted = when (format) {
            GrabFormat.HTML -> rawHtml
            GrabFormat.TEXT -> extractText(rawHtml, finalUrl)
            GrabFormat.MARKDOWN -> extractMarkdown(rawHtml, finalUrl)
            is GrabFormat.Custom -> ""
        }
        val truncated = converted.length > MAX_OUTPUT_CHARS
        val output = if (truncated) converted.substring(0, MAX_OUTPUT_CHARS) else converted
        return StepResult.Done(GrabOutcome.Ok(text = output, finalUrl = finalUrl, truncated = truncated))
    }

    private suspend fun readBodyCapped(stream: InputStream, limit: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val want = minOf(buf.size, limit + 1 - total)
            val n = stream.read(buf, 0, want)
            if (n < 0) break
            total += n
            if (total > limit) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    // 协程进入 Cancelling 的瞬间通过 CoroutineStart.UNDISPATCHED 子协程立刻 cancel OkHttp Call，
    // 立即关闭底层 socket 解除阻塞的 SocketInputStream.read()，不再傻等 readTimeout。
    private suspend inline fun <T> withCancellableCall(
        call: Call,
        crossinline block: suspend () -> T,
    ): T = coroutineScope {
        val completed = AtomicBoolean(false)
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
            suspendCancellableCoroutine<Nothing> { cont ->
                cont.invokeOnCancellation {
                    if (!completed.get()) call.cancel()
                }
            }
        }
        try {
            block()
        } catch (e: CancellationException) {
            call.cancel()
            throw e
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw e
        } finally {
            completed.set(true)
            watcher.cancel()
        }
    }

    private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) {
                        cont.resume(response) { _, _, _ -> response.close() }
                    } else {
                        response.close()
                    }
                }
            },
        )
    }

    private sealed interface StepResult {
        data class Done(val outcome: GrabOutcome) : StepResult
        data class Redirect(val nextUrl: String) : StepResult
    }

    private fun pickCleanRoot(html: String, baseUrl: String): Element {
        val doc = Jsoup.parse(html, baseUrl)
        val body = doc.body()
        val bodyLen = body.text().length
        val root = doc.select("article,main,[role=main]")
            .firstOrNull { it.text().length >= bodyLen * 0.25 }
            ?: body
        root.select("script,style,noscript,template,iframe,svg,canvas,form,button,select,textarea,input,video,audio,nav,aside,footer,dialog")
            .forEach { if (it !== root) it.remove() }
        return root
    }

    private fun extractText(html: String, baseUrl: String): String {
        val root = pickCleanRoot(html, baseUrl)
        return root.wholeText().replace("\r\n", "\n").replace('\r', '\n').trim()
    }

    private fun extractMarkdown(html: String, baseUrl: String): String {
        val root = pickCleanRoot(html, baseUrl)
        val sb = StringBuilder(root.text().length + 64)
        renderNode(root, sb, inPre = false)
        return sb.toString().trim()
    }

    private fun renderNode(node: Node, sb: StringBuilder, inPre: Boolean) {
        when (node) {
            is TextNode -> {
                val text = if (inPre) node.wholeText else node.text().replace(Regex("\\s+"), " ")
                if (text.isNotEmpty()) sb.append(text)
            }
            is Element -> when (val tag = node.normalName()) {
                "h1", "h2", "h3", "h4", "h5", "h6" -> {
                    val level = tag[1].digitToInt()
                    ensureBlankLine(sb)
                    sb.append("#".repeat(level)).append(' ')
                    renderChildren(node, sb, inPre = false)
                    ensureBlankLine(sb)
                }
                "p", "div", "section", "article", "main" -> {
                    if (sb.isNotEmpty() && !sb.endsWith("\n")) sb.append('\n')
                    renderChildren(node, sb, inPre = false)
                    if (sb.isNotEmpty() && !sb.endsWith("\n")) sb.append('\n')
                }
                "br" -> sb.append('\n')
                "hr" -> {
                    ensureBlankLine(sb)
                    sb.append("---\n\n")
                }
                "pre" -> {
                    ensureBlankLine(sb)
                    sb.append("```\n")
                    sb.append(node.wholeText().trim('\n'))
                    sb.append("\n```\n\n")
                }
                "code" -> if (inPre) {
                    sb.append(node.wholeText())
                } else {
                    val text = node.text().trim()
                    if (text.isNotEmpty()) sb.append('`').append(text).append('`')
                }
                "a" -> {
                    val href = node.absUrl("href").ifBlank { node.attr("href").trim() }
                    val label = node.text().trim()
                    if (label.isNotEmpty() && href.isNotEmpty()) {
                        sb.append('[').append(label).append("](").append(href).append(')')
                    } else if (label.isNotEmpty()) {
                        sb.append(label)
                    }
                }
                "strong", "b" -> {
                    val text = node.text().trim()
                    if (text.isNotEmpty()) sb.append("**").append(text).append("**")
                }
                "em", "i" -> {
                    val text = node.text().trim()
                    if (text.isNotEmpty()) sb.append('*').append(text).append('*')
                }
                "li" -> {
                    if (sb.isNotEmpty() && !sb.endsWith("\n")) sb.append('\n')
                    sb.append("- ")
                    renderChildren(node, sb, inPre = false)
                    sb.append('\n')
                }
                "blockquote" -> {
                    ensureBlankLine(sb)
                    val inner = StringBuilder()
                    renderChildren(node, inner, inPre = false)
                    inner.toString().trim().lines().forEach { line ->
                        sb.append("> ").append(line.trim()).append('\n')
                    }
                    sb.append('\n')
                }
                else -> renderChildren(node, sb, inPre)
            }
        }
    }

    private fun renderChildren(el: Element, sb: StringBuilder, inPre: Boolean) {
        el.childNodes().forEach { child -> renderNode(child, sb, inPre) }
    }

    private fun ensureBlankLine(sb: StringBuilder) {
        if (sb.isEmpty()) return
        if (sb.endsWith("\n\n")) return
        if (sb.endsWith("\n")) sb.append('\n') else sb.append("\n\n")
    }

    companion object {
        const val MAX_OUTPUT_CHARS = 2_000_000
        const val MAX_BODY_BYTES = 8 * 1024 * 1024
        const val MAX_REDIRECTS = 5
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        private fun validatingDns(delegate: Dns, isBlocked: (InetAddress) -> Boolean): Dns = Dns { hostname ->
            val addresses = delegate.lookup(hostname)
            if (addresses.isEmpty()) {
                throw UnknownHostException("SSRF 防护拦截：域名「$hostname」未解析出有效地址")
            }
            for (addr in addresses) {
                if (isBlocked(addr)) {
                    throw UnknownHostException("SSRF 防护拦截：禁止抓取内网/回环/元数据地址（$hostname → ${addr.hostAddress}）")
                }
            }
            addresses
        }
    }
}

// 纯 JVM 网页抓取工具装配：供桌面 / 服务端宿主直接接入 ToolCatalog。
fun httpWebGrabTools(client: OkHttpClient): List<Tool> {
    val fetcher = lazy { HttpWebPageFetcher(client) }
    return urlContentTools { fetcher.value }
}
