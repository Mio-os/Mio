package com.mine.minechat.feature.chat.message.parts.richtext

/**
 * ST `encodeStyleTags`/`decodeStyleTags` 对等物——**字符串阶段**摘出 `<style>`/`<script>`（台账 #33 问题二）。
 *
 * 为什么必须在**解析前**摘：HTML5 解析器把 `<style>` 内容当 RAWTEXT，两侧不配平或被生成器重排时，
 * 它会把**后续正文整段吞成该元素的 DataNode**，而本端渲染只迭代 TextNode/元素（不迭代 DataNode）
 * ⇒ 正文凭空消失。ST 的做法是先在消息串上把 `<style>` 编成 `custom-style` 实体（`chats.js:536`），
 * 解析/净化完再解码回来（`:551`）——解析器根本没机会吞。
 * 实机实证（2026-10-09）：换肤产物 77824 字里 **78015 字被判成 CSS**、正文只剩 17 字。
 *
 * 规则（ST 同序 + 本端「绝不丢正文」底线）：
 *  1. **闭合**的 `<style>…</style>`（非贪婪）⇒ 内容进 [ExtractedMarkup.css]，整段从 HTML 摘除
 *     （CSS 不是正文，对齐 ST `decodeStyleTags`；本端无 CSS 引擎，[ExtractedMarkup.css] 留作资产）；
 *  2. **闭合**的 `<script>…</script>` ⇒ **连内容**摘除（DOMPurify 行为：脚本不是正文）；
 *  3. 残留的**未闭合** `<style ...>`/`<script ...>` 开标签 ⇒ **只摘标签、内容留作正文**——未配平说明
 *     它吞掉的是故事正文而不是真噪声（本端底线，比 DOMPurify 更保守）；
 *  4. 残留的孤立闭标签交给后续「剥标签」流程消化。
 */
internal class ExtractedMarkup(
    /** 摘掉 style/script 后的 HTML（供 Jsoup 解析）。 */
    val html: String,
    /** 摘出的 CSS 块（原样，不生效）。 */
    val css: List<String>,
    /** 异常记录（提取量 / 未配平），并入 [SanitizedDisplay.anomalies]。 */
    val anomalies: List<String>,
)

internal object HtmlStyleExtractor {

    private val CLOSED_STYLE = Regex("<style\\b[^>]*>([\\s\\S]*?)</style\\s*>", RegexOption.IGNORE_CASE)
    private val CLOSED_SCRIPT = Regex("<script\\b[^>]*>[\\s\\S]*?</script\\s*>", RegexOption.IGNORE_CASE)
    private val OPEN_STYLE = Regex("<style\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val OPEN_SCRIPT = Regex("<script\\b[^>]*>", RegexOption.IGNORE_CASE)

    fun extract(html: String): ExtractedMarkup {
        val anomalies = mutableListOf<String>()
        val css = mutableListOf<String>()
        var out = CLOSED_STYLE.replace(html) { match ->
            css += match.groupValues[1]
            ""
        }
        out = CLOSED_SCRIPT.replace(out, "")
        if (css.isNotEmpty()) anomalies += "style-extracted=${css.size}/${css.sumOf { it.length }}"
        if (OPEN_STYLE.containsMatchIn(out)) {
            out = OPEN_STYLE.replace(out, "")
            anomalies += "style-unclosed"
        }
        if (OPEN_SCRIPT.containsMatchIn(out)) {
            out = OPEN_SCRIPT.replace(out, "")
            anomalies += "script-unclosed"
        }
        return ExtractedMarkup(out, css, anomalies)
    }
}