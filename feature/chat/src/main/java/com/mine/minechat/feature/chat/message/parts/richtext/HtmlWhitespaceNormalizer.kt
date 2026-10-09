package com.mine.minechat.feature.chat.message.parts.richtext

import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * 显示端空白/换行归一等价物（自 [HtmlDisplaySanitizer] 拆出守 300 硬门）。两件事：
 * ① 未知自定义标签内的换行 → `<br>`（ST `chats.js:1943-1972` 钩子同款；`pre` 内不动）；
 * ② HTML `white-space: normal` 折叠（浏览器默认行为，Compose `Text` 不会自动折叠）。
 * 两个入口都返回**净改动计数**，由调用方并入清洗报告的 anomalies。
 */
internal object HtmlWhitespaceNormalizer {

    private val WHITESPACE = Regex("[\\s\\uFEFF]+")
    private val VERBATIM_TAGS = setOf("pre", "code", "textarea")

    /**
     * 未知自定义标签内的直接文本换行 → `<br>`（ST `chats.js:1943-1972`）。
     * 转换后补两道 ST 语义收尾，否则「源里 1 个空行」会被放大成 2~3 个空行（2026-10-09 用户实报，
     * 实机定点：`拂动。<br><br><br><p>光轨` / `青草味。</p><br><br><hr><br><br><p>门后`）：
     * ① [trimEdgeBrInSubtree] = ST 的 `node.innerHTML.trim()`（`chats.js:1944`）；
     * ② [collapseBrAtBlockBoundary] = 块级元素两侧的换行属**布局空白**（浏览器折叠、不占行）。
     * ST 撞不上这两格：showdown 对未知标签**原样透传**、标签内不生成 `<p>`，故没有生成器自带的块间换行。
     * 返回值 = 净新增 `<br>` 数（用于 `br=` 异常计数）。
     */
    fun newlinesToBr(element: Element): Int {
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
        count -= trimEdgeBrInSubtree(element)
        count -= collapseBrAtBlockBoundary(element)
        return count
    }

    /**
     * 未知标签**子树**首尾的 `<br>` 一并削掉（=[trimEdgeBr] 的深走版）：GFM 会把标签首尾那个换行
     * 挪进它自己生成的 `<p>` 里（`<game>\ntext\n</game>` ⇒ `<game>text<p>text<br></p></game>`），
     * 只看标签自身边缘够不着 ⇒ 源里行尾换行会被渲染成一条多余空行。
     */
    private fun trimEdgeBrInSubtree(element: Element): Int {
        var removed = 0
        element.allElements.forEach { removed += trimEdgeBr(it) }
        removed += trimEdgeBr(element)
        return removed
    }

    /** ST `node.innerHTML = node.innerHTML.trim()`（`chats.js:1944`）：未知标签首尾的 `<br>` 不占行。 */
    private fun trimEdgeBr(element: Element): Int {
        var removed = 0
        while (true) {
            val first = element.childNodes().firstOrNull()
            val last = element.childNodes().lastOrNull()
            var hit = false
            if (isBr(first)) {
                first?.remove(); removed++; hit = true
            }
            if (isBr(last)) {
                last?.remove(); removed++; hit = true
            }
            if (!hit) break
        }
        return removed
    }

    /**
     * 块级元素旁的 `<br>` 串收成 1 个：`文本<br><br><br><p>`（GFM 在块前自带一个 `\n`）与
     * `</p><br><br><p>` 里的换行是**块间布局空白**。收成 1 个恰好等于源里的 1 个空行——
     * 渲染侧段落块零间距（`MarkdownText` 的 Column 默认 Arrangement.Top、`Paragraph` 无 padding），
     * 空行完全靠 `<br>` 数表达，故必须在这里把「1 个源空行」钉死成「1 个 `<br>`」。
     */
    private fun collapseBrAtBlockBoundary(element: Element): Int {
        val kids = element.childNodes().toList()
        var removed = 0
        var i = 0
        while (i < kids.size) {
            if (!isBr(kids[i])) {
                i++
                continue
            }
            var end = i
            while (end + 1 < kids.size && isBr(kids[end + 1])) end++
            val blockBefore = isBlockBoundary(kids.getOrNull(i - 1))
            val blockAfter = isBlockBoundary(kids.getOrNull(end + 1))
            if (blockBefore || blockAfter) {
                for (j in i until end) {
                    kids[j].remove()
                    removed++
                }
            }
            i = end + 1
        }
        return removed
    }

    private fun isBr(node: Node?): Boolean = node is Element && node.tagName() == "br"

    private fun isBlockBoundary(node: Node?): Boolean =
        node is Element && node.tagName().lowercase() in HtmlDispatchBlockTags

    /**
     * HTML `white-space: normal` 等价归一（浏览器默认行为，Compose `Text` 不会自动折叠）：
     * 已知标签内的空白串（含换行）折叠成单个空格；**纯空白文本节点**在块级上下文里整块剔除——
     * 否则正则模板的行尾空白每处都渲染成一条空行（实机「好大的空白」的成因）。
     * `pre`/`code`/`textarea` 子树原样保留（缩进是内容）；未知自定义标签的换行已由 [newlinesToBr]
     * 变成 `<br>`，此处只收拾残余空白。
     */
    fun normalizeWhitespace(body: Element): Int {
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
}