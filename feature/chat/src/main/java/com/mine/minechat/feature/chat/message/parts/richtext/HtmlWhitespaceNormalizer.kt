package com.mine.minechat.feature.chat.message.parts.richtext

import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * 显示端空白/换行归一等价物（自 [HtmlDisplaySanitizer] 拆出守 300 硬门）。两件事：
 *
 * ① [redistributeBreaks] 换行资产重分配（台账 #33 问题三·第二轮）：目标 = **源里每个换行符
 *    恰好一次行前进，不多不少**。渲染侧物理事实：`MarkdownText` 的 Column 每块各占一行、
 *    `Paragraph` 零 padding ⇒ 段间距全靠 `<br>` 记账，**块级边界自动支付 1 次**。因此：
 *    - 行内（两侧皆文本）：1:1 转 br；
 *    - 贴块级边界/容器边的资产段：保留 **总量−幻影−1**（边界支付那 1 次）；
 *    - 幻影 = 文本尾·块前 +1：GFM 生成块（`<p>`/`<hr>`）前的分隔 `\n` 与源换行**合并在同一文本节点尾**，
 *      ParagraphLedgerProbe 2026-10-10 实测 ×3（含真机素材拂动点 raw=3/源 2）；
 *    - 容器首/尾单换行 ⇒ 保留 0（= ST `node.innerHTML.trim()`，chats.js:1944）。
 *    保留的 br **一律寄生在相邻文本块内**（前块尾 append / 后块头 prepend），绝不独立成块：
 *    独立成块的 `Paragraph("\n")` 占 2 个行盒，正是实机「1 行变 2 行」的病灶。
 *
 *    实现要点（第一轮实测换来的三条）：
 *    - **后序遍历**容器（子先于父）：父趟往子容器里寄生的 br 不会被子趟的折账二次吃掉；
 *    - **ST 惯用语境继承**：未知标签子树里 GFM 生成的 `<p>`（含 p 内文本尾的换行资产）同享
 *      1:1 折账——旧 `newlinesToBr` 走整棵子树，等价保留；
 *    - **文档序邻居**：文本节点首/尾折账看「渲染流里的下一个节点」（沿祖先找后兄弟），
 *      不只看兄弟——p 内文本尾的下一个正是下一个 p 块（边界在那儿支付）。
 *
 *    已知边界（记档）：源里连续 2+ 空行逐字保留；br 元素段按浏览器语义（块间 br 不占行）；
 *    非 ST 语境（body/顶层已知容器）里含 `\n` 以外空白的资产段视为**模板噪声**整段清除
 *    （`<style>…</style>\n␠␠\n<p>` 型排版格式，浏览器折叠语义，实机「好大的空白」的成因）；
 *    贴 raw-HTML 块（div 等）的段幻影未测按 0 计，误差 ≤1；消息末尾多空行按源保留（ST 是 trim）。
 *
 * ② [normalizeWhitespace] HTML `white-space: normal` 折叠（浏览器默认，Compose `Text` 不自动折叠）。
 *
 * 两入口返回净改动计数，由调用方并入清洗报告的 anomalies。
 */
internal object HtmlWhitespaceNormalizer {

    private val WHITESPACE = Regex("[\\s\\uFEFF]+")
    private val VERBATIM_TAGS = setOf("pre", "code", "textarea")

    private fun isBlockEl(node: Node?): Boolean =
        node is Element && node.tagName().lowercase() in HtmlDispatchBlockTags

    private fun isBr(node: Node?): Boolean = node is Element && node.tagName() == "br"

    private fun isBlank(node: Node?): Boolean = node is TextNode && node.text().isBlank()

    /** 容器局部邻居类别：缘（容器边）/ 块 / 文。资产段折账用。 */
    private fun neighbor(kids: List<Node>, idx: Int): String = when {
        idx < 0 || idx >= kids.size -> "缘"
        isBlockEl(kids[idx]) -> "块"
        else -> "文"
    }

    private fun kindOf(n: Node): String = if (isBlockEl(n)) "块" else "文"

    /** 文档序后邻：兄弟优先，无则沿祖先找第一个有后兄弟的层级（= 渲染流里的下一个节点）；走到 body 即止。 */
    private fun effectiveAfter(node: Node): String {
        node.nextSibling()?.let { return kindOf(it) }
        var el = node.parent() as? Element
        while (el != null && el.tagName().lowercase() != "body") {
            el.nextSibling()?.let { return kindOf(it) }
            el = el.parent() as? Element
        }
        return "缘"
    }

    private fun effectiveBefore(node: Node): String {
        node.previousSibling()?.let { return kindOf(it) }
        var el = node.parent() as? Element
        while (el != null && el.tagName().lowercase() != "body") {
            el.previousSibling()?.let { return kindOf(it) }
            el = el.parent() as? Element
        }
        return "缘"
    }

    /** 能寄生 br 的块：渲染为行内段（有文本/行内子节点），且非 verbatim、非 hr（hr 无行内容量）。 */
    private fun canCarry(el: Element?): Boolean {
        if (el == null) return false
        val tag = el.tagName().lowercase()
        if (tag in VERBATIM_TAGS || tag == "hr") return false
        return el.childNodes().any { it is TextNode || (it is Element && !isBlockEl(it)) }
    }

    /** 换行资产重分配主入口：后序遍历全部容器（跳过 verbatim 子树），返回净增 br 数。 */
    fun redistributeBreaks(body: Element, isUnknownContent: (Element) -> Boolean): Int {
        var touched = 0
        collectContainers(body).forEach { touched += redistributeContainer(it, isUnknownContent) }
        return touched
    }

    /** 后序收集（子先于父）；verbatim 元素整棵跳过（代码缩进是内容，绝不动）。 */
    private fun collectContainers(root: Element): List<Element> {
        val result = mutableListOf<Element>()
        fun walk(el: Element) {
            if (el.tagName().lowercase() in VERBATIM_TAGS) return
            el.children().forEach(::walk)
            result.add(el)
        }
        walk(root)
        return result
    }

    private fun redistributeContainer(container: Element, isUnknownContent: (Element) -> Boolean): Int {
        val stIdiom = isUnknownContent(container) ||
            container.parents().takeWhile { it.tagName().lowercase() != "body" }.any { isUnknownContent(it) }
        val kids = container.childNodes().toList()
        var touched = 0
        var i = 0
        while (i < kids.size) {
            when {
                isBr(kids[i]) || isBlank(kids[i]) -> {
                    var j = i
                    var rawN = 0
                    var brN = 0
                    while (j < kids.size && (isBr(kids[j]) || isBlank(kids[j]))) {
                        if (isBr(kids[j])) brN++
                        else rawN += (kids[j] as TextNode).wholeText.count { it == '\n' }
                        j++
                    }
                    touched += consumeRun(container, kids, i, j, neighbor(kids, i - 1), neighbor(kids, j), rawN + brN, stIdiom)
                    i = j
                }

                stIdiom && kids[i] is TextNode && (kids[i] as TextNode).text().isNotBlank() -> {
                    touched += splitTextNode(kids[i] as TextNode, effectiveBefore(kids[i]), effectiveAfter(kids[i]))
                    i++
                }

                else -> i++
            }
        }
        return touched
    }

    /**
     * 资产段（br 元素 + 空白文本节点的极大连续段）折算：删光本段，按 keep 寄生到载体。
     * keep = 贴边界(块/缘) ? 总量−1 : 总量（行内 1:1；本形态无幻影——幻影只在 GFM 合并形态的
     * [splitTextNode] 尾部）。载体优先级：前节点后原位接（行内尾）> 前块尾 append > 后块头
     * prepend > 原位留置（罕见：如 hr↔hr 之间无文本块）。
     */
    private fun consumeRun(
        container: Element,
        kids: List<Node>,
        from: Int,
        toEx: Int,
        before: String,
        after: String,
        inv: Int,
        stIdiom: Boolean,
    ): Int {
        // 模板噪声：非 ST 语境里空白节点含 \n 以外空白 ⇒ HTML 折叠语义整段清除
        val noise = !stIdiom && (from until toEx).any { kids[it] is TextNode && (kids[it] as TextNode).wholeText.any { c -> c != '\n' } }
        // 贴边界(块/缘)：ST 惯用域逐字记账（源换行=屏上行）；非 ST 域按浏览器/markdown 段距语义封顶 1 空行
        // （markdown 规范：任意条空行 = 一次分段；模板的膨胀空白也压到段距，杜绝「好大的空白」复发）
        val keep = when {
            noise || inv <= 0 -> 0
            before != "文" || after != "文" -> if (stIdiom) (inv - 1).coerceAtLeast(0) else minOf(inv - 1, 1)
            else -> inv
        }
        (from until toEx).forEach { kids[it].remove() }
        if (keep == 0) return 0
        // 锚点必须取活树，不能取快照位 kids[from-1]：本趟 splitTextNode 拆片后原文本节点即被 remove，
        // 快照位随之失效——拿脱离节点寄生 br 会被 jsoup after() 的父节点断言直接抛 ValidationException
        // （2026-10-15 生成收尾即闪退的根因）。活前邻 = run 原槽位前最后一个仍在树上的节点：常态恰为
        // kids[from-1]；拆片后是其最后一片（语义槽位不变）；run 贴容器尾（toEx 出界）则取容器现尾。
        val anchor: Node? =
            if (toEx < kids.size) kids[toEx].previousSibling() else container.childNodes().lastOrNull()
        val prevEl = anchor as? Element
        val nextEl = kids.getOrNull(toEx) as? Element
        return when {
            anchor != null && before == "文" -> {
                var cur: Node = anchor
                repeat(keep) { val br = Element("br"); cur.after(br); cur = br }
                keep
            }

            canCarry(prevEl) -> {
                repeat(keep) { prevEl!!.appendChild(Element("br")) }
                keep
            }

            canCarry(nextEl) -> {
                repeat(keep) { nextEl!!.prependChild(Element("br")) }
                keep
            }

            else -> {
                val ref = kids.getOrNull(toEx)
                repeat(keep) { if (ref != null) ref.before(Element("br")) else container.appendChild(Element("br")) }
                keep
            }
        }
    }

    /**
     * ST 惯用语境内的文本节点：首/尾 `\n` 按边界折账（容器边/块边的 1 次由布局支付），内部 `\n` 1:1 转 br。
     * 尾部贴块（GFM 生成的 `<p>`/`<hr>`）带幻影 +1——实测该形态下 GFM 把源换行与自带 `\n` 合并进同一节点尾。
     * 邻居取**文档序**（沿祖先找后/前兄弟）：p 内文本尾的下一个正是下一个 p 块。
     */
    private fun splitTextNode(node: TextNode, before: String, after: String): Int {
        val whole = node.wholeText
        var lead = 0
        while (lead < whole.length && whole[lead] == '\n') lead++
        var trail = 0
        while (trail < whole.length && whole[whole.length - 1 - trail] == '\n') trail++
        val keepLead = if (before == "文") lead else (lead - 1).coerceAtLeast(0)
        val keepTrail = if (after == "文") trail else (trail - if (after == "块") 2 else 1).coerceAtLeast(0)
        val core = whole.substring(lead, whole.length - trail)
        if (keepLead == 0 && keepTrail == 0 && !core.contains('\n')) return 0
        var made = 0
        var cur: Node = node
        fun place(n: Node) {
            cur.after(n)
            cur = n
        }
        repeat(keepLead) { place(Element("br")); made++ }
        val pieces = core.split('\n')
        pieces.forEachIndexed { idx, piece ->
            if (piece.isNotEmpty()) place(TextNode(piece))
            if (idx < pieces.size - 1) { place(Element("br")); made++ }
        }
        repeat(keepTrail) { place(Element("br")); made++ }
        node.remove()
        return made
    }

    /**
     * HTML `white-space: normal` 等价归一（浏览器默认行为，Compose `Text` 不会自动折叠）：
     * 已知标签内的空白串（含换行）折叠成单个空格；**纯空白文本节点**在块级上下文里整块剔除——
     * 否则正则模板的行尾空白每处都渲染成一条空行（实机「好大的空白」的成因）。
     * `pre`/`code`/`textarea` 子树原样保留（缩进是内容）；换行资产已由 [redistributeBreaks]
     * 折算完毕，此处只收拾残余空白。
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