package com.mine.mio.core.contentui.document.html

import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

// 列表项内可独立成块的标签（供 HtmlDispatchBlockTags 与 HtmlContextAdapter 共用）
internal val ListBlockTags = setOf("p", "pre", "blockquote", "hr", "h1", "h2", "h3", "h4", "h5", "h6", "details")

// 原生 HTML 块级容器标签
internal val HtmlContainerTags = setOf(
    "div", "section", "article", "main", "aside", "header", "footer", "figure", "figcaption",
)

// 可独立成块的标签全集：容器混排分派与未知标签兜底判定（[hasBlockChildren]）共用
internal val HtmlDispatchBlockTags = ListBlockTags + HtmlContainerTags + setOf("center", "ul", "ol", "table", "svg")

// 未知自定义标签兜底判定：含块级子元素 → 须改走容器分派，防嵌套块级标签被行内化剥壳。
fun Element.hasBlockChildren(): Boolean =
    children().any { it.tagName().lowercase() in HtmlDispatchBlockTags }

// 块级单图检测（供 HtmlContextAdapter 使用）：元素本身是 img、或块容器内只有一张 img（允许空白文本）→ 返回其 src，否则 null。
internal fun Element.singleBlockImageSrc(): String? {
    if (tagName().lowercase() == "img") return attr("src").trim().takeIf { it.isNotEmpty() }
    val imgChildren = childNodes().filterIsInstance<Element>().filter { it.tagName().lowercase() == "img" }
    if (imgChildren.size != 1) return null
    val hasOtherContent = childNodes().any { child ->
        when (child) {
            is TextNode -> child.text().isNotBlank()
            is Element -> child.tagName().lowercase() != "img"
            else -> false
        }
    }
    if (hasOtherContent) return null
    return imgChildren.first().attr("src").trim().takeIf { it.isNotEmpty() }
}

// 裸围栏内容嗅探：文档头是 DOCTYPE/html 即视为 html（剥 BOM/前导注释/空白后截窗，大小写不敏感）。
internal fun looksLikeHtmlDocument(code: String): Boolean {
    var i = 0
    while (i < code.length && (code[i].isWhitespace() || code[i] == '\uFEFF')) i++
    while (code.startsWith("<!--", i)) {
        val end = code.indexOf("-->", i + 4)
        if (end < 0) return false
        i = end + 3
        while (i < code.length && code[i].isWhitespace()) i++
    }
    val head = code.substring(i, minOf(code.length, i + 64)).lowercase()
    if (head.startsWith("<html")) return true
    if (!head.startsWith("<!doctype")) return false
    // doctype 名后必须是空白 / `>` / 窗口截断（防 `<!doctypex` 这类误判）
    val next = head.getOrNull(9)
    return next == null || next.isWhitespace() || next == '>'
}

// 供原生 HTML 上下文适配层（HtmlContextAdapter）提取 <pre> 原始语言与源码（零高亮开销，避免后续 MarkdownBlockPreparation 重复高亮）。
internal fun extractHtmlPreCode(element: Element): Triple<String, String, String> {
    val codeElement = element.selectFirst("code")
    val languageRaw = codeElement?.classNames()
        ?.find { it.startsWith("language-") }
        ?.removePrefix("language-")
        ?: "plaintext"
    val raw = codeElement?.wholeText() ?: element.wholeText()
    val code = raw.trimEnd('\n')
    val language = if (languageRaw == "plaintext" && looksLikeHtmlDocument(code)) "html" else languageRaw
    return Triple(language, code, raw)
}
