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
    fun translate(source: String): List<RichHtmlBlock> {
        val document = Jsoup.parse(source)
        // `<style>` 块先于遍历收割（jsoup 中 style 内容是 DataNode，element.data() 拿原文）；
        // 树里的 style 元素仍被 DROPPED_TAGS 跳过——CSS 不当内容
        val rules = document.select("style").flatMap { MiniCss.parseStylesheet(it.data()) }
        return blockChildren(document.body(), rules)
    }

    // ── 块级面 ──────────────────────────────────────────────────────────────

    /** 父节点子节点逐个翻块并展平。 */
    private fun blockChildren(parent: Node, rules: List<MiniCssRule> = emptyList()): List<RichHtmlBlock> =
        parent.childNodes().flatMap { blockOf(it, rules) }

    private fun blockOf(node: Node, rules: List<MiniCssRule>): List<RichHtmlBlock> = when (node) {
        is TextNode -> {
            val runs = trimRuns(inlineOf(node, RichHtmlStyle()))
            if (runs.isEmpty()) emptyList() else listOf(RichHtmlBlock.TextBlock(runs))
        }
        is Element -> blockOfElement(node, rules)
        else -> emptyList() // 注释/文档类型声明等
    }

    private fun blockOfElement(el: Element, rules: List<MiniCssRule>): List<RichHtmlBlock> {
        val tag = el.tagName().lowercase()
        val heading = headingLevel(tag)
        val css = elementCss(el, tag, rules)
        return when {
            tag in DROPPED_TAGS -> emptyList()
            heading != null -> {
                val runs = trimRuns(runsOf(el, RichHtmlStyle()))
                if (runs.isEmpty()) emptyList() else listOf(RichHtmlBlock.Heading(heading, runs, css))
            }
            tag in PARAGRAPH_TAGS -> paragraphOf(el, css)
            tag in LIST_TAGS -> listBlockOf(el, ordered = tag == "ol", css)
            tag == "hr" -> listOf(RichHtmlBlock.Divider)
            tag == "pre" -> preformattedOf(el)
            tag == "blockquote" -> {
                val children = blockChildren(el, rules)
                if (children.isEmpty()) emptyList() else listOf(RichHtmlBlock.Quote(children, css))
            }
            tag == "details" -> detailsOf(el, rules, css)
            tag == "table" -> tableOf(el)
            tag == "br" -> emptyList() // 块级流离 br：块间换行不是内容（清洗器同判）
            tag == "body" || tag == "html" -> blockChildren(el, rules) // jsoup 纠错兜的嵌套壳
            else -> containerOf(el, rules, css)
        }
    }

    /** 元素生效样式：`<style>` 规则匹配 + 自身 style 属性（属性 > 规则表，MiniCss.resolve 内序）。 */
    private fun elementCss(el: Element, tag: String, rules: List<MiniCssRule>): RichCssBlockStyle? =
        if (rules.isEmpty() && !el.hasAttr("style")) {
            null
        } else {
            MiniCss.resolve(rules, tag, el.classNames(), el.id(), el.attr("style"))
        }

    private fun headingLevel(tag: String): Int? {
        if (tag.length != 2 || tag[0] != 'h') return null
        val level = tag[1] - '0'
        return if (level in 1..6) level else null
    }

    private fun paragraphOf(el: Element, css: RichCssBlockStyle? = null): List<RichHtmlBlock> {
        val runs = trimRuns(runsOf(el, RichHtmlStyle()))
        return if (runs.isEmpty()) emptyList() else listOf(RichHtmlBlock.Paragraph(runs, css))
    }

    /** 透明容器：结构无语义，保序递归；空容器不产出。 */
    private fun containerOf(el: Element, rules: List<MiniCssRule>, css: RichCssBlockStyle? = null): List<RichHtmlBlock> {
        val children = blockChildren(el, rules)
        return if (children.isEmpty()) emptyList() else listOf(RichHtmlBlock.Container(children, css))
    }

    /**
     * 视图态折叠块（D14）：首个直接子 summary → 标题行行内内容；其余子节点 = 折叠体块树；
     * `open` 属性钉初值（真展开态 = 组合层 remember）。
     */
    private fun detailsOf(el: Element, rules: List<MiniCssRule>, css: RichCssBlockStyle?): List<RichHtmlBlock> {
        val summary = el.children().firstOrNull { it.tagName().lowercase() == "summary" }
        val summaryRuns = summary?.let { trimRuns(runsOf(it, RichHtmlStyle())) } ?: emptyList()
        val children = el.childNodes()
            .filterNot { it === summary }
            .flatMap { blockOf(it, rules) }
        return if (children.isEmpty() && summaryRuns.isEmpty()) {
            emptyList()
        } else {
            listOf(RichHtmlBlock.Details(summaryRuns, children, open = el.hasAttr("open"), css))
        }
    }

    /**
     * 列表：items = 子节点（li 及块间流离内容）行内化——嵌套列表/块降级为文本并入所属 li
     * （T9 简化：保内容不保结构，完整嵌套块视 T11 后实测需要再升级）。
     */
    private fun listBlockOf(el: Element, ordered: Boolean, css: RichCssBlockStyle? = null): List<RichHtmlBlock> {
        val items = el.childNodes()
            .mapNotNull { node -> trimRuns(inlineOf(node, RichHtmlStyle())).takeIf { it.isNotEmpty() } }
        return if (items.isEmpty()) emptyList() else listOf(RichHtmlBlock.ListBlock(ordered, items, css))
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
            "span" -> {} // 透明（样式效果全走下方 style 属性通道，T10 开闸）
            else -> return null
        }
        // style 属性文本子集：任何白名单行内标签都吃（span 透明壳的主要通道）；
        // 行内渐变/盒子属性（padding/圆角等）无行内落点 = 悬崖静默不进
        if (el.hasAttr("style")) {
            val css = MiniCss.parseDeclarations(el.attr("style"))
            next = next.copy(
                color = css.color ?: next.color,
                background = (css.background as? RichCssBackground.Solid)?.color ?: next.background,
                fontSizeEm = css.fontSizeEm ?: next.fontSizeEm,
                bold = next.bold || css.bold,
                italic = next.italic || css.italic,
                underline = next.underline || css.underline,
                strike = next.strike || css.lineThrough,
            )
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
