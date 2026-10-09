package com.mine.minechat.feature.chat.message.parts.richtext

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * 显示端 HTML 清洗（ST 对等；台账 #33 问题二修复，2026-10-09）。
 *
 * 为什么需要它：ST 的渲染语义是 **HTML 直出**——`script.js:1880` showdown 一次成 HTML、
 * `:1907-1909` `encodeStyleTags` → **DOMPurify.sanitize** → `decodeStyleTags`（CSS 选择器加
 * `.mes_text ` 前缀、class 加 `custom-`，见 `chats.js:536/551`），最后 `:1978` 把结果 `.html()`
 * 注入 DOM。DOMPurify 的关键性质是 **KEEP_CONTENT**：不在白名单里的标签被**剥壳**，其中文本原样
 * 留在原位；`script` 连内容剔除；`<style>` 被 ST 先编码成 `custom-style` 单独处理（CSS 不当正文）。
 * 于是 ST 里**任何**输入形态（AI 原生 markdown / AI 原生 HTML / 未知自定义标签 / 正则替换出的裸片段 /
 * 正则替换出的整份 HTML 文档 / 两侧不配平）都不会让正文消失——最坏丢壳不丢字。
 *
 * 本 App 的差：渲染只迭代 `document.body().childNodes()`（[MarkdownText]），于是 jsoup 挂在
 * **`document.head()`** 下的内容（`<title>/<meta>/<style>/<link>` 以及"以 `<!DOCTYPE html><html><head>`
 * 开头、正文跟在 head 之后"的整份文档模板）**永远不渲染** ⇒ 屏上只剩零星残片。同时 `<style>`/`<script>`
 * 的原始文本若落在 body，会被未知标签分支当段落**当正文漏出**。
 *
 * 本清洗器做的事（多次迭代到不动点，容纳一条消息里嵌套的多份 HTML 文档）：
 *  0. **字符串阶段**先经 [HtmlStyleExtractor] 摘掉 `<style>`/`<script>`（ST `encodeStyleTags` 同序）——
 *     解析器没机会把后续正文吞成 RAWTEXT/DataNode；
 *  1. `document.head()` 子节点**前移**进 body（保住文档顺序）⇒ head 不再是"隐形桶"；
 *  2. `<style>`：内容提取进 [SanitizedDisplay.css]（与 ST 一致：CSS 不是正文），元素移除；
 *     但**源码里该区未闭合**时不剔除——未闭合意味着它吞掉的是正文而不是真 CSS，此时剥壳留文本并记异常；
 *  3. `<script>`：同上（闭合 ⇒ 连内容剔除，对齐 DOMPurify；未闭合 ⇒ 剥壳留文本 + 记异常）；
 *  4. 本端渲染不认的标签（`html/head/body/title/meta/link/base/noscript/iframe/template/…`、
 *     `svg/math/canvas/video/audio/source/select/option/form/input/button/…`）一律**剥壳留文本**；
 *  5. 未知自定义标签（`game/options/tucao/catsay…`）内文本换行 → `<br>`（对齐 `chats.js:1943-1972`）；
 *  6. **文本守恒**：源串应可见文本量 vs 清洗后可见文本量，失衡即回退纯文本（[SanitizedDisplay.fallback]
 *     = true，[MarkdownParseCache] 据此换成纯文本文档）——**任何情况下不许静默丢正文**。
 *
 * 纯函数、零共享可变状态；只动传入 `Document` 的 body 子树（跨 composition 只读共享的产物，
 * 清洗在解析落定后一次性完成）。
 */
internal class SanitizedDisplay(
    /** 提取到的 CSS（暂不生效：本端无 CSS 引擎；留作受限 CSS 后续消费与遥测）。 */
    val css: List<String>,
    /** 源串应可见文本量（剥标签、剔除**已闭合**的 style/script 区）。 */
    val expectedText: Int,
    /** 清洗后可见文本量（body 整体文本）。 */
    val visibleText: Int,
    /** 异常记录：未闭合区保留、剥壳计数、守恒失配等（遥测与测试断言用）。 */
    val anomalies: List<String>,
    /** 守恒失配 ⇒ 调用方须改用纯文本文档渲染。 */
    val fallback: Boolean,
)

internal object HtmlDisplaySanitizer {

    /** 迭代上限：容纳「一条消息里嵌套多份 HTML 文档」的展开，防病态输入死循环。 */
    private const val MAX_PASSES = 8

    /**
     * 守恒失衡阈值（对齐 ST 的「不许丢正文」）：源串应可见 − 清洗后可见 > [CONSERVE_MARGIN] 字，
     * 且可视量不足应可见的三分之一 ⇒ 判定丢正文。绝对余量挡住「markdown 语法密集的短内容」
     * 这类误判（语法符号不是正文）；真实事故的量级是「2741 字源文 → 屏上 97 字」，远超余量。
     */
    private const val CONSERVE_MARGIN = 300

    private val STYLE_OPEN = Regex("<style\\b", RegexOption.IGNORE_CASE)
    private val STYLE_CLOSE = Regex("</style\\s*>", RegexOption.IGNORE_CASE)
    private val SCRIPT_OPEN = Regex("<script\\b", RegexOption.IGNORE_CASE)
    private val SCRIPT_CLOSE = Regex("</script\\s*>", RegexOption.IGNORE_CASE)
    private val CLOSED_STYLE = Regex("<style\\b[^>]*>[\\s\\S]*?</style\\s*>", RegexOption.IGNORE_CASE)
    private val CLOSED_SCRIPT = Regex("<script\\b[^>]*>[\\s\\S]*?</script\\s*>", RegexOption.IGNORE_CASE)
    private val ANY_TAG = Regex("<[^>]*>")
    private val WHITESPACE = Regex("[\\s\\uFEFF]+")

    /** 原样保留空白的子树（代码缩进是内容）。 */
    private val VERBATIM_TAGS = setOf("pre", "code", "textarea")

    /** 结构标签：**绝不**做「换行 → `<br>`」（块间换行不是内容，转 br 会凭空造空行）。 */
    private val STRUCTURE_TAGS = setOf("body", "html", "head")

    /**
     * 真·未知自定义标签（`game`/`options`/`tucao`/`catsay`…）= ST `HTMLUnknownElement` 对应物：
     * 只有它们内的换行才转 `<br>`（`chats.js:1943-1972`）。结构标签与已剥壳标签都不算。
     */
    private fun Element.isUnknownContentTag(): Boolean {
        val tag = tagName().lowercase()
        return tag !in RENDERABLE_TAGS && tag !in UNWRAP_TAGS && tag !in STRUCTURE_TAGS
    }

    /**
     * 本端渲染不认、必须剥壳留文本的标签（[MarkdownBlocks] 分派 + [MarkdownInline] 行内白名单之外
     * 的结构/噪声标签）。`body/html/head` 不在此列：前者是渲染根、后两者由 head 前移与嵌套展开消化。
     */
    private val UNWRAP_TAGS = setOf(
        "html", "head", "title", "meta", "link", "base", "noscript",
        "iframe", "frame", "frameset", "template", "object", "embed", "applet",
        "svg", "math", "canvas", "video", "audio", "source", "track", "param",
        "select", "option", "optgroup", "textarea", "form", "input", "button",
        "label", "fieldset", "legend", "dialog", "menu", "dir", "marquee", "blink",
        "nobr", "wbr", "area", "map", "datalist", "meter", "progress", "output",
        "slot", "portal", "picture", "legend",
    ) // figure/figcaption 归分派（HtmlContainerTags）⇒ 不在此列

    /** 分派/行内真会渲染的标签：其余即"未知自定义标签"（换行 → `<br>` 对齐 ST hook）。 */
    private val RENDERABLE_TAGS = HtmlDispatchBlockTags + setOf(
        "a", "img", "br", "code", "b", "strong", "i", "em", "u", "ins", "s", "del",
        "strike", "small", "big", "sub", "sup", "mark", "font", "span", "summary",
        "li", "dt", "dd", "th", "td", "tr", "thead", "tbody", "caption", "figcaption",
    )

    fun sanitize(
        document: Document,
        source: String,
        stage: ExtractedMarkup = ExtractedMarkup("", emptyList(), emptyList()),
    ): SanitizedDisplay {
        val anomalies = stage.anomalies.toMutableList()
        val css = stage.css.toMutableList()
        // 配平判定用**字符串阶段摘完之后的 HTML**：此时残留的开标签才是真·未配平（吞掉的是正文）
        val checked = stage.html.ifEmpty { source }
        val styleUnclosed = STYLE_OPEN.findAll(checked).count() > STYLE_CLOSE.findAll(checked).count()
        val scriptUnclosed = SCRIPT_OPEN.findAll(checked).count() > SCRIPT_CLOSE.findAll(checked).count()
        if (styleUnclosed && "style-unclosed" !in anomalies) anomalies += "style-unclosed"
        if (scriptUnclosed && "script-unclosed" !in anomalies) anomalies += "script-unclosed"

        val body = document.body()
        moveHeadIntoBody(document, anomalies, body)

        var pass = 0
        while (pass++ < MAX_PASSES) {
            var changed = false

            body.select("style").forEach { el ->
                if (styleUnclosed) {
                    // 未闭合 = 它吞掉的是正文而不是真 CSS（DataNode 内容渲染器不迭代）⇒ 显式转文本保留
                    val kept = el.data().ifEmpty { el.wholeText() }
                    el.before(TextNode(kept))
                    anomalies += "style-kept(${kept.length})"
                } else {
                    css += el.data()
                }
                el.remove()
                changed = true
            }
            body.select("script").forEach { el ->
                if (scriptUnclosed) {
                    val kept = el.data().ifEmpty { el.wholeText() }
                    el.before(TextNode(kept))
                    anomalies += "script-kept(${kept.length})"
                }
                el.remove()
                changed = true
            }
            body.select(UNWRAP_TAGS.joinToString(",")).forEach { el ->
                el.unwrap()
                changed = true
            }
            if (!changed) break
        }

        var br = 0
        body.allElements.filter { it.isUnknownContentTag() }.forEach { br += newlinesToBr(it) }
        if (br > 0) anomalies += "br=$br"

        val ws = normalizeWhitespace(body)
        if (ws > 0) anomalies += "ws=$ws"

        val expectedText = expectedVisibleText(source)
        val visibleText = body.wholeText().trim().length
        val lost = expectedText - visibleText
        val fallback = lost > CONSERVE_MARGIN && visibleText * 3 < expectedText
        if (fallback) anomalies += "conserve-fallback(expected=$expectedText,visible=$visibleText)"
        return SanitizedDisplay(css, expectedText, visibleText, anomalies, fallback)
    }

    /** `document.head()` 子节点前移进 body 首部（保顺序）⇒ 消除"head 隐形桶"。 */
    private fun moveHeadIntoBody(document: Document, anomalies: MutableList<String>, body: Element) {
        val head = document.head()
        val moved = head.childNodes().toList()
        if (moved.isEmpty()) return
        moved.forEach { it.remove() }
        moved.reversed().forEach { body.prependChild(it) }
        anomalies += "head-moved=${moved.size}"
    }

    /** 未知自定义标签内的直接文本换行 → `<br>`（ST `chats.js:1943-1972`；`pre` 内不动）。 */
    private fun newlinesToBr(element: Element): Int {
        var count = 0
        element.childNodes().toList().forEach { child ->
            if (child !is TextNode || child.parent()?.tagName()?.lowercase() == "pre") return@forEach
            if (!child.wholeText.contains('\n')) return@forEach
            val parts = child.wholeText.split('\n')
            val anchor = child
            for ((index, part) in parts.withIndex()) {
                if (part.isNotEmpty()) anchor.before(TextNode(part))
                if (index < parts.size - 1) {
                    anchor.before(Element("br"))
                    count++
                }
            }
            anchor.remove()
        }
        return count
    }

    /**
     * HTML `white-space: normal` 等价归一（浏览器默认行为，Compose `Text` 不会自动折叠）：
     * 已知标签内的空白串（含换行）折叠成单个空格；**纯空白文本节点**在块级上下文里整块剔除——
     * 否则正则模板的行尾空白每处都渲染成一条空行（实机「好大的空白」的成因）。
     * `pre`/`code`/`textarea` 子树原样保留（缩进是内容）；未知自定义标签的换行已由 [newlinesToBr]
     * 变成 `<br>`，此处只收拾残余空白。
     */
    private fun normalizeWhitespace(body: Element): Int {
        var touched = 0
        body.allElements.forEach { element ->
            val tag = element.tagName().lowercase()
            if (tag in VERBATIM_TAGS) return@forEach
            if (element.parents().any { it.tagName().lowercase() in VERBATIM_TAGS }) return@forEach
            val blankIsBlockLevel = tag in HtmlDispatchBlockTags || element.hasBlockChildren()
            element.childNodes().toList().forEach { child ->
                if (child !is TextNode) return@forEach
                val raw = child.wholeText
                if (raw.isBlank()) {
                    if (blankIsBlockLevel) child.remove() else child.text(" ")
                    touched++
                } else {
                    val collapsed = WHITESPACE.replace(raw, " ")
                    if (collapsed != raw) {
                        child.text(collapsed)
                        touched++
                    }
                }
            }
        }
        return touched
    }

    /**
     * 源串应可见文本量：位置无关（不依赖 HTML5 解析器），故不受 RCDATA/RAWTEXT 吞并影响。
     * 只剔除**已闭合**的 `style`/`script` 区（真噪声）；未闭合区一律计入（本端会保留其文本）。
     */
    fun expectedVisibleText(source: String): Int =
        ANY_TAG.replace(CLOSED_SCRIPT.replace(CLOSED_STYLE.replace(source, " "), " "), " ")
            .replace(Regex("[\\s\\uFEFF]+"), "").length

    /**
     * 纯文本化（守恒兜底文档用）：剥标签、剔除**已闭合**的 style/script 区，**并丢掉纯空壳行**——
     * 实机实证：整份 HTML 模板按行铺开会得到 400 行、18924px 高的「空白柱」，正是用户看到的「好大的空白」。
     */
    fun plainText(source: String): String =
        ANY_TAG.replace(CLOSED_SCRIPT.replace(CLOSED_STYLE.replace(source, " "), " "), "")
            .replace("\uFEFF", "")
            .lineSequence().filter { it.isNotBlank() }.joinToString("\n")
            .trim('\n')
}