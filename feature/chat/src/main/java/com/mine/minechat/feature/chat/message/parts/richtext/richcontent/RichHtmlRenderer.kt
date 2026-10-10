package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * ② 块级翻译器核心（台账 T9，方案 §3.5 / D13）：jsoup DOM → [RichHtmlBlock] 树。
 *
 * 纯函数、零共享状态、零 UI 依赖（JVM 可测）。入口 = [translate]：整份文档/片段均可，
 * jsoup 统一纠错（未闭合标签按 HTML5 纠错树兜住——坑点 #11 同口径：**坏文档不炸，
 * 出「尽力树」**）；head 区（title/meta/style/link）不进 body 视线，天然丢弃。
 *
 * 三条纪律（与正文清洗器 [HtmlDisplaySanitizer] 同宗，语义不同域）：
 *  1. **剥壳保内容**：白名单外标签一律当透明容器递归，只丢标签不丢字；
 *  2. **噪声/危险防御跳过**：script/style/img 及媒体/控件标签直接丢弃（② 的上游
 *     [RichContentActivityDetector] 判「干净」才进此路，此处 = 第二道保险带）；
 *  3. **空白按 HTML 语义归一**：块间空白节点丢弃、行内连续空白折叠单空格、
 *     段首尾去空白、空段落/空容器/空列表不产出；**例外** = [RichHtmlBlock.Preformatted]
 *     逐字保留（pre 的排版就是内容）。
 *
 * T9 边界（T10 才做，勿在此扩）：style 属性与 `<style>` 块的 mini CSS 子集、
 * details/summary 折叠、链接点击——模型已留字段（[RichHtmlStyle.link]/[RichHtmlStyle.color]），
 * 翻译器只钉标签固有样式。
 */
internal object RichHtmlRenderer {

    /** 行内空白折叠：连续空白（含换行/制表）→ 单空格。 */
    private val WHITESPACE = Regex("\\s+")

    /** 噪声/危险标签：块级视图整段丢弃（防御带；活性检测应已拦下绝大多数）。 */
    private val DROPPED_TAGS = setOf(
        "script", "style", "title", "meta", "link", "base", "noscript", "template",
        "img", "video", "audio", "source", "track", "picture", "canvas", "svg", "math",
        "iframe", "object", "embed", "applet", "form", "input", "button", "select",
        "textarea", "option", "optgroup", "datalist", "progress", "meter",
    )

    /** 块级直译标签（其余标签 → 透明容器）。 */
    private val PARAGRAPH_TAGS = setOf("p", "dt", "dd", "figcaption", "caption", "li")
    private val LIST_TAGS = setOf("ul", "ol")

    /** 翻译整段 HTML 源（文档或片段）→ 块级树（body 直下块列表）。 */
    fun translate(source: String): List<RichHtmlBlock> =
        blockChildren(Jsoup.parse(source).body())

    // ── 块级面 ──────────────────────────────────────────────────────────────

    /** 父节点子节点逐个翻块并展平。 */
    private fun blockChildren(parent: Node): List<RichHtmlBlock> =
        parent.childNodes().flatMap { blockOf(it) }

    private fun blockOf(node: Node): List<RichHtmlBlock> = when (node) {
        is TextNode -> {
            val runs = trimRuns(inlineOf(node, RichHtmlStyle()))
            if (runs.isEmpty()) emptyList() else listOf(RichHtmlBlock.TextBlock(runs))
        }
        is Element -> blockOfElement(node)
        else -> emptyList() // 注释/文档类型声明等
    }

    private fun blockOfElement(el: Element): List<RichHtmlBlock> {
        val tag = el.tagName().lowercase()
        val heading = headingLevel(tag)
        return when {
            tag in DROPPED_TAGS -> emptyList()
            heading != null -> {
                val runs = trimRuns(runsOf(el, RichHtmlStyle()))
                if (runs.isEmpty()) emptyList() else listOf(RichHtmlBlock.Heading(heading, runs))
            }
            tag in PARAGRAPH_TAGS -> paragraphOf(el)
            tag in LIST_TAGS -> listBlockOf(el, ordered = tag == "ol")
            tag == "hr" -> listOf(RichHtmlBlock.Divider)
            tag == "pre" -> preformattedOf(el)
            tag == "blockquote" -> {
                val children = blockChildren(el)
                if (children.isEmpty()) emptyList() else listOf(RichHtmlBlock.Quote(children))
            }
            tag == "table" -> tableOf(el)
            tag == "br" -> emptyList() // 块级流离 br：块间换行不是内容（清洗器同判）
            tag == "body" || tag == "html" -> blockChildren(el) // jsoup 纠错兜的嵌套壳
            else -> containerOf(el)
        }
    }

    private fun headingLevel(tag: String): Int? {
        if (tag.length != 2 || tag[0] != 'h') return null
        val level = tag[1] - '0'
        return if (level in 1..6) level else null
    }

    private fun paragraphOf(el: Element): List<RichHtmlBlock> {
        val runs = trimRuns(runsOf(el, RichHtmlStyle()))
        return if (runs.isEmpty()) emptyList() else listOf(RichHtmlBlock.Paragraph(runs))
    }

    /** 透明容器：结构无语义，保序递归；空容器不产出。 */
    private fun containerOf(el: Element): List<RichHtmlBlock> {
        val children = blockChildren(el)
        return if (children.isEmpty()) emptyList() else listOf(RichHtmlBlock.Container(children))
    }

    /**
     * 列表：items = 子节点（li 及块间流离内容）行内化——嵌套列表/块降级为文本并入所属 li
     * （T9 简化：保内容不保结构，完整嵌套块视 T11 后实测需要再升级）。
     */
    private fun listBlockOf(el: Element, ordered: Boolean): List<RichHtmlBlock> {
        val items = el.childNodes()
            .mapNotNull { node -> trimRuns(inlineOf(node, RichHtmlStyle())).takeIf { it.isNotEmpty() } }
        return if (items.isEmpty()) emptyList() else listOf(RichHtmlBlock.ListBlock(ordered, items))
    }

    private fun preformattedOf(el: Element): List<RichHtmlBlock> {
        // wholeText 逐字保留（空白不归一）；首尾整圈空白裁掉（pre 标签缩进排版不是内容）
        val text = el.wholeText().trim()
        if (text.isEmpty()) return emptyList()
        val code = el.children().any { it.tagName().lowercase() == "code" }
        return listOf(RichHtmlBlock.Preformatted(text, code))
    }

    private fun tableOf(el: Element): List<RichHtmlBlock> {
        val rows = el.select("tr").mapNotNull { tr ->
            val cells = tr.children()
                .filter { it.tagName().lowercase() in setOf("th", "td") }
                .map { cell -> trimRuns(runsOf(cell, RichHtmlStyle())) }
                .filter { it.isNotEmpty() }
            if (cells.isEmpty()) return@mapNotNull null
            val header = tr.parent()?.tagName()?.lowercase() == "thead" ||
                tr.children().any { it.tagName().lowercase() == "th" }
            RichHtmlBlock.Table.Row(cells, header)
        }
        return if (rows.isEmpty()) emptyList() else listOf(RichHtmlBlock.Table(rows))
    }

    // ── 行内面 ──────────────────────────────────────────────────────────────

    private fun runsOf(parent: Node, style: RichHtmlStyle): List<RichTextRun> =
        parent.childNodes().flatMap { inlineOf(it, style) }

    /**
     * 单节点行内化：TextNode → 折叠空白的 run；白名单行内标签 → 累并样式递归子节点；
     * 其余标签（含块级标签误入行内上下文）→ **剥壳保内容**（同样式递归）；br → 换行 run。
     */
    private fun inlineOf(node: Node, style: RichHtmlStyle): List<RichTextRun> = when (node) {
        is TextNode -> {
            val collapsed = WHITESPACE.replace(node.wholeText, " ")
            if (collapsed.isEmpty()) emptyList() else listOf(RichTextRun(collapsed, style))
        }
        is Element -> {
            val tag = node.tagName().lowercase()
            when {
                tag in DROPPED_TAGS -> emptyList()
                tag == "br" -> listOf(RichTextRun("\n", style))
                else -> {
                    val childStyle = inlineTagStyle(tag, node, style) ?: style // null = 剥壳
                    node.childNodes().flatMap { inlineOf(it, childStyle) }
                }
            }
        }
        else -> emptyList()
    }

    /** 行内白名单标签 → 累并子样式（沿用正文 [MarkdownInline] 口径；非白名单返回 null = 剥壳）。 */
    private fun inlineTagStyle(tag: String, el: Element, current: RichHtmlStyle): RichHtmlStyle? {
        var next = current
        when (tag) {
            "b", "strong" -> next = next.copy(bold = true)
            "i", "em" -> next = next.copy(italic = true)
            "u", "ins" -> next = next.copy(underline = true)
            "s", "del", "strike" -> next = next.copy(strike = true)
            "code" -> next = next.copy(code = true)
            "mark" -> next = next.copy(mark = true)
            "small" -> next = next.copy(size = RichHtmlSize.Small)
            "big" -> next = next.copy(size = RichHtmlSize.Big)
            "sub" -> next = next.copy(size = RichHtmlSize.Sub)
            "sup" -> next = next.copy(size = RichHtmlSize.Sup)
            "a" -> el.attr("href").takeIf { it.isNotBlank() }?.let { next = next.copy(link = it) }
            "font" -> el.attr("color").takeIf { it.isNotBlank() }?.let { next = next.copy(color = it) }
            "span" -> {} // 透明（style 属性通道 = T10）
            else -> return null
        }
        return next
    }

    /** 段首尾去空白（br 的换行 run 同受裁）+ 丢弃空文本 run。 */
    private fun trimRuns(runs: List<RichTextRun>): List<RichTextRun> {
        if (runs.isEmpty()) return runs
        val mutable = runs.toMutableList()
        mutable[0] = mutable[0].copy(text = mutable[0].text.trimStart())
        mutable[mutable.lastIndex] = mutable[mutable.lastIndex].copy(text = mutable[mutable.lastIndex].text.trimEnd())
        return mutable.filter { it.text.isNotEmpty() }
    }
}
