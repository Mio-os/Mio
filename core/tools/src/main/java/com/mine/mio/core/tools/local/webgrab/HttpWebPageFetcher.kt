package com.mine.mio.core.tools.local.webgrab

import com.mine.mio.core.domain.tool.Tool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

// 纯 JVM 网页抓取实现（桌面 / 服务端无 WebView 时使用）：OkHttp 抓取 HTML + Jsoup 去噪与正文/Markdown 提取。
// 静态页面完整支持 markdown / html / text 三档；纯前端 SPA 空壳由 WebGrabComposer 提示切换 format=html。
class HttpWebPageFetcher(
    private val client: OkHttpClient,
    private val userAgent: String = DEFAULT_USER_AGENT,
) : WebPageFetcher {

    override suspend fun fetch(url: String, format: GrabFormat): GrabOutcome = withContext(Dispatchers.IO) {
        if (format is GrabFormat.Custom) {
            return@withContext GrabOutcome.Fail("HTTP 抓取器不支持自定义页面 JS 抽取")
        }
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
        WebGrabHeaders.headersFor(url).forEach { (k, v) -> reqBuilder.header(k, v) }
        val call = client.newCall(reqBuilder.build())
        try {
            runInterruptible(Dispatchers.IO) {
                call.execute().use { resp ->
                    val finalUrl = resp.request.url.toString()
                    val code = resp.code
                    if (WebGrabHeaders.isRejected(code)) {
                        return@use GrabOutcome.Fail(WebGrabHeaders.rejectionHint(code))
                    }
                    if (!resp.isSuccessful) {
                        return@use GrabOutcome.Fail("HTTP $code：站点没有返回正常页面")
                    }
                    val rawHtml = resp.body.string()
                    val converted = when (format) {
                        GrabFormat.HTML -> rawHtml
                        GrabFormat.TEXT -> extractText(rawHtml, finalUrl)
                        GrabFormat.MARKDOWN -> extractMarkdown(rawHtml, finalUrl)
                        is GrabFormat.Custom -> ""
                    }
                    val truncated = converted.length > MAX_OUTPUT_CHARS
                    val output = if (truncated) converted.substring(0, MAX_OUTPUT_CHARS) else converted
                    GrabOutcome.Ok(text = output, finalUrl = finalUrl, truncated = truncated)
                }
            }
        } catch (e: CancellationException) {
            call.cancel()
            throw e
        } catch (e: Throwable) {
            GrabOutcome.Fail("网页请求失败：${e.message ?: e.javaClass.simpleName}")
        }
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
        private const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}

// 纯 JVM 网页抓取工具装配：供桌面 / 服务端宿主直接接入 ToolCatalog。
fun httpWebGrabTools(client: OkHttpClient): List<Tool> {
    val fetcher = lazy { HttpWebPageFetcher(client) }
    return urlContentTools { fetcher.value }
}
