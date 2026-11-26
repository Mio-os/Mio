package com.mine.mio.core.contentui.render

import com.mine.mio.core.contentui.document.DocumentBlock
import org.jsoup.nodes.Element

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

class MarkdownCodeSource(val language: String, val code: String, val rawCode: String = code,
    previous: MarkdownCodeSource? = null) {
    private val append: Boolean = previous != null && language == previous.language && code.startsWith(previous.code)
    val totalLines: Int = if (append) {
        var count = previous!!.totalLines
        for (index in previous.code.length until code.length) if (code[index] == '\n') count++
        count
    } else code.count { it == '\n' } + 1
    val preview: String = if (append && previous!!.totalLines > CodePreviewLines) previous.preview else if (totalLines > CodePreviewLines) {
        code.lineSequence().take(CodePreviewLines).joinToString("\n")
    } else {
        code
    }
    override fun equals(other: Any?): Boolean = this === other || other is MarkdownCodeSource &&
        language == other.language && code == other.code && rawCode == other.rawCode
    override fun hashCode(): Int = 31 * (31 * language.hashCode() + code.hashCode()) + rawCode.hashCode()
}

fun markdownCodeSource(block: DocumentBlock.CodeFence, previous: MarkdownCodeSource? = null): MarkdownCodeSource {
    val languageRaw = block.language.ifBlank { "plaintext" }
    val language = if (languageRaw == "plaintext" && looksLikeHtmlDocument(block.code)) "html" else languageRaw
    return MarkdownCodeSource(language, block.code, block.rawCode, previous)
}

// 供原生 HTML 上下文适配层（HtmlContextAdapter）提取 <pre> 代码块。
fun markdownCodeSource(element: Element): MarkdownCodeSource {
    val codeElement = element.selectFirst("code")
    val languageRaw = codeElement?.classNames()
        ?.find { it.startsWith("language-") }
        ?.removePrefix("language-")
        ?: "plaintext"
    val raw = codeElement?.wholeText() ?: element.wholeText()
    val code = raw.trimEnd('\n')
    val language = if (languageRaw == "plaintext" && looksLikeHtmlDocument(code)) "html" else languageRaw
    return MarkdownCodeSource(language, code, raw)
}
