package com.mine.mio.core.contentui.render

import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.highlight.HighlightedCodeLines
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

internal const val CodePreviewMaxChars = 8_000

class MarkdownCodeSource(val language: String, val code: String, val rawCode: String = code,
    previous: MarkdownCodeSource? = null) {
    private val append: Boolean = previous != null && language == previous.language && code.startsWith(previous.code)
    val totalLines: Int = if (append) {
        var count = previous!!.totalLines
        for (index in previous.code.length until code.length) if (code[index] == '\n') count++
        count
    } else code.count { it == '\n' } + 1
    // 同时受行数（50 行）与总字符数（8,000 字）双护栏约束，防止单行几十万字压缩文本直冲聊天 Text。
    val exceedsPreview: Boolean = totalLines > CodePreviewLines || code.length > CodePreviewMaxChars
    val preview: String = if (append && previous!!.exceedsPreview) {
        previous.preview
    } else if (exceedsPreview) {
        buildCodePreview(code, CodePreviewLines, CodePreviewMaxChars)
    } else {
        code
    }
    // 单轨后台增量分词：随 MarkdownBlockPreparation 在后台线程直接产出前 50 行高亮快照；
    // 超过预览窗后复用旧快照引用（零重扫），预览窗内仅重扫新增/变化尾行（O(delta)）。
    val previewLines: HighlightedCodeLines = if (append && previous!!.exceedsPreview) {
        previous.previewLines
    } else {
        sharedCodeHighlighter.updateLines(previous?.previewLines, preview, language)
    }
    override fun equals(other: Any?): Boolean = this === other || other is MarkdownCodeSource &&
        language == other.language && code == other.code && rawCode == other.rawCode
    override fun hashCode(): Int = 31 * (31 * language.hashCode() + code.hashCode()) + rawCode.hashCode()
}

internal fun buildCodePreview(code: String, maxLines: Int, maxChars: Int): String {
    var lines = 1
    var end = 0
    val limit = minOf(code.length, maxChars)
    while (end < limit) {
        if (code[end] == '\n') {
            if (lines >= maxLines) break
            lines++
        }
        end++
    }
    if (end > 0 && end < code.length && code[end - 1].isHighSurrogate()) end--
    return code.substring(0, end)
}

fun markdownCodeSource(block: DocumentBlock.CodeFence, previous: MarkdownCodeSource? = null): MarkdownCodeSource {
    val languageRaw = block.language.ifBlank { "plaintext" }
    val language = if (languageRaw == "plaintext" && looksLikeHtmlDocument(block.code)) "html" else languageRaw
    return MarkdownCodeSource(language, block.code, block.rawCode, previous)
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

fun markdownCodeSource(element: Element): MarkdownCodeSource {
    val (language, code, raw) = extractHtmlPreCode(element)
    return MarkdownCodeSource(language, code, raw)
}
