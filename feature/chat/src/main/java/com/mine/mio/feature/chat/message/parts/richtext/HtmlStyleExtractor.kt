package com.mine.mio.feature.chat.message.parts.richtext

// 字符串阶段（解析前）摘出 style/script：HTML5 解析器会把未配平的 <style> 内容当 RAWTEXT
// 吞掉后续正文，先摘可让解析器没机会吞。闭合的 style 内容进 css 资产、闭合的 script 连内容摘除；
// 未闭合的开标签只摘标签、内容留作正文（绝不丢正文）；孤立闭标签交给后续剥标签流程。
internal class ExtractedMarkup(
    // 摘掉 style/script 后的 HTML（供 Jsoup 解析）。
    val html: String,
    // 摘出的 CSS 块（原样，不生效）。
    val css: List<String>,
    // 异常记录（提取量 / 未配平），并入 SanitizedDisplay.anomalies。
    val anomalies: List<String>,
    // 每次删串前坐标中的删除范围；HTML 来源映射按相同顺序投影，显示字符串保持既有语义。
    val removals: List<List<IntRange>> = emptyList(),
)

internal object HtmlStyleExtractor {

    private val CLOSED_STYLE = Regex("<style\\b[^>]*>([\\s\\S]*?)</style\\s*>", RegexOption.IGNORE_CASE)
    private val CLOSED_SCRIPT = Regex("<script\\b[^>]*>[\\s\\S]*?</script\\s*>", RegexOption.IGNORE_CASE)
    private val OPEN_STYLE = Regex("<style\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val OPEN_SCRIPT = Regex("<script\\b[^>]*>", RegexOption.IGNORE_CASE)

    fun extract(html: String): ExtractedMarkup {
        val anomalies = mutableListOf<String>()
        val css = mutableListOf<String>()
        val removals = mutableListOf<List<IntRange>>()
        fun record(pattern: Regex, text: String) {
            removals += pattern.findAll(text).map { it.range }.toList()
        }
        record(CLOSED_STYLE, html)
        var out = CLOSED_STYLE.replace(html) { match ->
            css += match.groupValues[1]
            ""
        }
        record(CLOSED_SCRIPT, out)
        out = CLOSED_SCRIPT.replace(out, "")
        if (css.isNotEmpty()) anomalies += "style-extracted=${css.size}/${css.sumOf { it.length }}"
        if (OPEN_STYLE.containsMatchIn(out)) {
            record(OPEN_STYLE, out)
            out = OPEN_STYLE.replace(out, "")
            anomalies += "style-unclosed"
        }
        if (OPEN_SCRIPT.containsMatchIn(out)) {
            record(OPEN_SCRIPT, out)
            out = OPEN_SCRIPT.replace(out, "")
            anomalies += "script-unclosed"
        }
        return ExtractedMarkup(out, css, anomalies, removals)
    }
}
