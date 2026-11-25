package com.mine.mio.feature.chat.message.parts.richtext

import org.jsoup.nodes.Element

// 代码块提取 + 富内容路由：<pre> 元素 → language/code 提取（裸围栏 html 嗅探兜底）→ RichContentRoute.decide 分流。
// HTML 直接显示源码，Mermaid 按设置使用快照，其他语言沿用源码卡。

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

internal data class MarkdownCodeSource(
    val language: String,
    val code: String,
    val rawCode: String = code,
    val totalLines: Int = countCodeLines(code),
    val preview: String = codePreviewSlice(code, totalLines),
)

internal fun countCodeLines(code: String): Int = countNewlinesInRange(code, 0, code.length) + 1

internal fun countNewlinesInRange(text: String, start: Int, end: Int): Int {
    var count = 0
    for (i in start until end) if (text[i] == '\n') count++
    return count
}

internal fun codePreviewSlice(code: String, totalLines: Int): String {
    if (totalLines <= CodePreviewLines) return code
    if ('\r' in code) return code.lineSequence().take(CodePreviewLines).joinToString("\n")
    var seen = 0
    for (i in code.indices) {
        if (code[i] == '\n') {
            seen++
            if (seen == CodePreviewLines) return code.substring(0, i)
        }
    }
    return code
}

internal fun markdownCodeSource(element: Element): MarkdownCodeSource {
    val codeElement = element.selectFirst("code")
    val languageRaw = codeElement?.classNames()
        ?.find { it.startsWith("language-") }
        ?.removePrefix("language-")
        ?: "plaintext"
    val raw = codeElement?.wholeText() ?: element.wholeText()
    val code = raw.trimEnd('\n')
    // 无语言标记的裸围栏：头部嗅探兜底识别整份 html 文档，与显式 ```html 同道；有显式语言不受影响。
    val language = if (languageRaw == "plaintext" && looksLikeHtmlDocument(code)) "html" else languageRaw
    return MarkdownCodeSource(language, code, raw)
}
