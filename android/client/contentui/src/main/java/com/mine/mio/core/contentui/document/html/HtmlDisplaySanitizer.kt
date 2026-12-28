package com.mine.mio.core.contentui.document.html


import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import org.jsoup.select.Selector

// 显示端 HTML 清洗：对齐 ST/DOMPurify 的「剥壳留文本」语义——不在白名单里的标签剥壳、
// script 连内容剔除、style 的 CSS 不当正文；head 内容前移进 body，未知标签剥壳留文本。
// 空白一概不动（DOM 保源真相，折叠在渲染层）；文本守恒失衡即回退纯文本，任何情况下不许静默丢正文。
class SanitizedDisplay(
    // 提取到的 CSS（本端无 CSS 引擎，留作后续消费与遥测）。
    val css: List<String>,
    // 源串应可见文本量（剥标签、剔除已闭合的 style/script 区）。
    val expectedText: Int,
    // 清洗后可见文本量（body 整体文本）。
    val visibleText: Int,
    // 异常记录（未闭合区保留、剥壳计数、守恒失配等，遥测与测试断言用）。
    val anomalies: List<String>,
    // 守恒失配 ⇒ 调用方须改用纯文本文档渲染。
    val fallback: Boolean,
)

object HtmlDisplaySanitizer {

    // 迭代上限：容纳「一条消息里嵌套多份 HTML 文档」的展开，防病态输入死循环。
    private const val MAX_PASSES = 8

    // 守恒失衡阈值：源串应可见 − 清洗后可见 > 此值且可视量不足应可见的 1/3 ⇒ 判定丢正文、回退纯文本。
    private const val CONSERVE_MARGIN = 300

    private val STYLE_OPEN = Regex("<style\\b", RegexOption.IGNORE_CASE)
    private val STYLE_CLOSE = Regex("</style\\s*>", RegexOption.IGNORE_CASE)
    private val SCRIPT_OPEN = Regex("<script\\b", RegexOption.IGNORE_CASE)
    private val SCRIPT_CLOSE = Regex("</script\\s*>", RegexOption.IGNORE_CASE)
    private val CLOSED_STYLE = Regex("<style\\b[^>]*>[\\s\\S]*?</style\\s*>", RegexOption.IGNORE_CASE)
    private val CLOSED_SCRIPT = Regex("<script\\b[^>]*>[\\s\\S]*?</script\\s*>", RegexOption.IGNORE_CASE)
    private val ANY_TAG = Regex("<[^>]*>")
    private val WHITESPACE = Regex("[\\s\\uFEFF]+")

    // 本端渲染不认、必须剥壳留文本的标签（figure/figcaption 归分派，svg 交原生矢量块，均不在此列）。
    private val UNWRAP_TAGS = Selector.evaluatorOf(
        "html,head,title,meta,link,base,noscript,iframe,frame,frameset,template,object,embed,applet," +
            "math,canvas,video,audio,source,track,param,select,option,optgroup,textarea,form,input,button," +
            "label,fieldset,legend,dialog,menu,dir,marquee,blink,nobr,wbr,area,map,datalist,meter,progress," +
            "output,slot,portal,picture",
    ) // figure/figcaption/svg 归分派，不在此列

    private val SVG_DANGEROUS_TAGS = Selector.evaluatorOf("script,foreignobject")

    fun sanitize(
        document: Document,
        source: String,
        stage: ExtractedMarkup = ExtractedMarkup("", emptyList(), emptyList()),
    ): SanitizedDisplay {
        val anomalies = stage.anomalies.toMutableList()
        val css = stage.css.toMutableList()
        // 配平判定用字符串阶段摘完之后的 HTML：此时残留的开标签才是真·未配平（吞掉的是正文）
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

            body.getElementsByTag("style").forEach { el ->
                if (styleUnclosed) {
                    // 未闭合 = 它吞掉的是正文而不是真 CSS ⇒ 显式转文本保留
                    val kept = el.data().ifEmpty { el.wholeText() }
                    el.before(TextNode(kept))
                    anomalies += "style-kept(${kept.length})"
                } else {
                    css += el.data()
                }
                el.remove()
                changed = true
            }
            body.getElementsByTag("script").forEach { el ->
                if (scriptUnclosed) {
                    val kept = el.data().ifEmpty { el.wholeText() }
                    el.before(TextNode(kept))
                    anomalies += "script-kept(${kept.length})"
                }
                el.remove()
                changed = true
            }
            body.select(UNWRAP_TAGS).forEach { el ->
                el.unwrap()
                changed = true
            }
            if (!changed) break
        }
        sanitizeLinks(body)
        sanitizeSvgElements(body)

        // 空白不动：\n/空格/br 一律原样留在 DOM（守恒与导出的源真相）；折叠与 trim 在渲染层

        val expectedText = expectedVisibleText(source)
        val visibleText = body.wholeText().trim().length
        val lost = expectedText - visibleText
        val fallback = lost > CONSERVE_MARGIN && visibleText * 3 < expectedText
        if (fallback) anomalies += "conserve-fallback(expected=$expectedText,visible=$visibleText)"
        return SanitizedDisplay(css, expectedText, visibleText, anomalies, fallback)
    }

    private fun isUnsafeHtmlHref(raw: String): Boolean {
        val normalized = raw.filterNot { it.isWhitespace() || it.code < 0x20 || it.code == 0x7F }.lowercase()
        return normalized.startsWith("javascript:") ||
            normalized.startsWith("vbscript:") ||
            normalized.startsWith("data:text/html") ||
            normalized.startsWith("data:application/xhtml") ||
            normalized.startsWith("data:image/svg")
    }

    private fun sanitizeLinks(body: Element) {
        body.getElementsByTag("a").forEach { anchor ->
            val drop = anchor.attributes().asList()
                .filter { attr ->
                    val k = attr.key.lowercase()
                    k.startsWith("on") || ((k == "href" || k == "xlink:href") && isUnsafeHtmlHref(attr.value))
                }
                .map { it.key }
            drop.forEach(anchor::removeAttr)
        }
    }

    private fun sanitizeSvgElements(body: Element) {
        body.getElementsByTag("svg").forEach { svg ->
            svg.select(SVG_DANGEROUS_TAGS).forEach { it.remove() }
            svg.allElements.forEach { el ->
                val drop = el.attributes().asList()
                    .filter { attr ->
                        val k = attr.key.lowercase()
                        k.startsWith("on") || ((k == "href" || k == "xlink:href") && isUnsafeHtmlHref(attr.value))
                    }
                    .map { it.key }
                drop.forEach(el::removeAttr)
            }
        }
    }

    // document.head() 子节点前移进 body 首部（保顺序），消除「head 隐形桶」。
    private fun moveHeadIntoBody(document: Document, anomalies: MutableList<String>, body: Element) {
        val head = document.head()
        val moved = head.childNodes().toList()
        if (moved.isEmpty()) return
        moved.forEach { it.remove() }
        moved.reversed().forEach { body.prependChild(it) }
        anomalies += "head-moved=${moved.size}"
    }

    // 源串应可见文本量：位置无关（不受 RCDATA/RAWTEXT 吞并影响）；
    // 只剔除已闭合的 style/script 区，未闭合区一律计入（本端会保留其文本）。
    fun expectedVisibleText(source: String): Int =
        ANY_TAG.replace(CLOSED_SCRIPT.replace(CLOSED_STYLE.replace(source, " "), " "), " ")
            .replace(WHITESPACE, "").length

    // 纯文本化（守恒兜底文档用）：剥标签、剔除已闭合的 style/script 区，并丢掉纯空壳行。
    fun plainText(source: String): String =
        ANY_TAG.replace(CLOSED_SCRIPT.replace(CLOSED_STYLE.replace(source, " "), " "), "")
            .replace("\uFEFF", "")
            .lineSequence().filter { it.isNotBlank() }.joinToString("\n")
            .trim('\n')
}
