package com.mine.mio.core.contentui.render

import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.html.looksLikeHtmlDocument
import com.mine.mio.core.highlight.HighlightedCodeLines
import com.mine.mio.core.model.MonotonicTextStamps

internal const val CodePreviewMaxChars = 8_000

private fun isMonotonicCodeAppend(previous: MarkdownCodeSource?, language: String, code: String): Boolean {
    if (previous == null || language != previous.language || code.length < previous.code.length) return false
    if (code === previous.code) return true
    val prevStamp = MonotonicTextStamps.lookup(previous.code)
    if (prevStamp != null) {
        val curStamp = MonotonicTextStamps.lookup(code)
        if (curStamp != null && curStamp.chainId == prevStamp.chainId && curStamp.version >= prevStamp.version) {
            return true
        }
    }
    return code.startsWith(previous.code)
}

class MarkdownCodeSource(val language: String, val code: String, val rawCode: String = code,
    previous: MarkdownCodeSource? = null) {
    private val append: Boolean = isMonotonicCodeAppend(previous, language, code)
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
