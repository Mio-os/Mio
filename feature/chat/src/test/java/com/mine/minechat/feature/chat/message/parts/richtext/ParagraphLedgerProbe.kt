package com.mine.minechat.feature.chat.message.parts.richtext

import org.intellij.markdown.html.HtmlGenerator
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.junit.jupiter.api.Test
import java.io.File

/**
 * 账本取证探针（台账 #33 问题三·第二轮）：**清洗前**盘点 DOM 里每个换行资产段——
 * 类别（容器头 / 文本尾·块前 / 块间 / 块后·文本头 / 容器尾 / 行内）、存量（原始 `\n` 数 + `<br>` 数）、
 * GFM 幻影（文本尾·块前实测 +1，其余待本表逐类复核）、按「源换行=屏上行」的预测保留量。
 * 目的：把吸附式重分配要用的常数**先钉死在表里**再入码，而不是写死在清洗器里拍脑袋。
 * 报告落 build/tmp/paragraph_ledger.txt。无断言：分析由人完成。
 */
class ParagraphLedgerProbe {

    private val out = File("build/tmp/paragraph_ledger.txt")
    private val log = StringBuilder()

    // ---- 资产段判定 ----

    /** 换行资产：`<br>` 元素或纯空白文本节点（按其中 `\n` 计数；纯缩进空格 = 0，视同噪声）。 */
    private fun isBreakMat(n: Node): Boolean =
        (n is Element && n.tagName() == "br") || (n is TextNode && n.text().isBlank())

    /** 邻居类别：缘（容器边）/ 块（HtmlDispatchBlockTags 块级）/ 文（其余）。 */
    private fun kind(kids: List<Node>, idx: Int): String = when {
        idx < 0 || idx >= kids.size -> "缘"
        kids[idx] is Element && (kids[idx] as Element).tagName().lowercase() in HtmlDispatchBlockTags -> "块"
        else -> "文"
    }

    private fun ledger(name: String, content: String) {
        val held = holdTrailingHalfTag(content)
        val html = HtmlGenerator(held, parser.buildMarkdownTreeFromString(held), flavour).generateHtml()
        val stage = HtmlStyleExtractor.extract(html)
        val document = Jsoup.parse(stage.html)
        val threshold = if (content.length > 500) 2 else 1
        log.appendLine("【账本·$name】源=${content.replace("\n", "\\n").take(160)}")
        ledgerContainer(document.body(), "body", threshold)
        document.body().allElements.filter { it.tagName().lowercase() != "body" }
            .forEach { ledgerContainer(it, it.tagName().lowercase(), threshold) }
    }

    private fun ledgerContainer(container: Element, where: String, threshold: Int) {
        val kids = container.childNodes().toList()
        var i = 0
        while (i < kids.size) {
            when {
                isBreakMat(kids[i]) -> {
                    var j = i
                    var rawN = 0
                    var brN = 0
                    while (j < kids.size && isBreakMat(kids[j])) {
                        if (kids[j] is Element) brN++
                        else rawN += (kids[j] as TextNode).wholeText.count { it == '\n' }
                        j++
                    }
                    gap(where, container.tagName(), kind(kids, i - 1), kind(kids, j), rawN, brN, threshold)
                    i = j
                }

                kids[i] is TextNode && (kids[i] as TextNode).text().isNotBlank() -> {
                    val whole = (kids[i] as TextNode).wholeText
                    var lead = 0
                    while (lead < whole.length && whole[lead] == '\n') lead++
                    var trail = 0
                    while (trail < whole.length && whole[whole.length - 1 - trail] == '\n') trail++
                    val before = kind(kids, i - 1)
                    val after = kind(kids, i + 1)
                    if (lead > 0 && before != "文") gap("$where·文本首", container.tagName(), before, "文", lead, 0, threshold)
                    if (trail > 0 && after != "文") gap("$where·文本尾", container.tagName(), "文", after, trail, 0, threshold)
                    i++
                }

                else -> i++
            }
        }
    }

    /** 打一行账：keep = 贴边界(块/缘) ? 总量−幻影−1 : 总量（行内 1:1）。幻影假设仅文本尾·块前=1，其余=0。 */
    private fun gap(where: String, tag: String, before: String, after: String, rawN: Int, brN: Int, threshold: Int) {
        val total = rawN + brN
        if (total < threshold) return
        val blockAdjacent = before != "文" || after != "文"
        val phantom = if (before == "文" && after == "块") 1 else 0
        val keep = if (blockAdjacent) total - phantom - 1 else total
        val cls = when {
            before == "缘" && after == "块" -> "容器头·块前"
            before == "缘" -> "容器头"
            after == "缘" && before == "块" -> "容器尾·块后"
            after == "缘" -> "容器尾"
            before == "文" && after == "块" -> "文本尾·块前"
            before == "块" && after == "块" -> "块间"
            before == "块" && after == "文" -> "块后·文本头"
            else -> "行内"
        }
        log.appendLine("  [$where/$tag] $cls：raw=$rawN br=$brN 总=$total 幻影=$phantom ⇒ 预测保留 $keep")
    }

    /** 原串定点：打印 needle 两侧窗口（\n 可视），用于人肉对账**源侧**存量。 */
    private fun rawWindow(label: String, content: String, needle: String) {
        val idx = content.indexOf(needle)
        log.appendLine("--- 原串【$label】命中=${idx >= 0}")
        if (idx >= 0) {
            log.appendLine("    " + content.substring(maxOf(0, idx - 90), minOf(content.length, idx + 90)).replace("\n", "\\n"))
        }
    }

    @Test
    fun `账本：每类换行资产的存量与预测保留量`() {
        listOf(
            "软换行" to "第一段文字。\n第二段文字。",
            "单空行" to "第一段文字。\n\n第二段文字。",
            "两空行" to "第一段文字。\n\n\n第二段文字。",
            "三空行" to "第一段文字。\n\n\n\n第二段文字。",
            "硬换行（尾双空格）" to "第一行  \n第二行",
            "md 分隔线" to "第一段。\n\n---\n\n第二段。",
            "md 分隔线·容器内" to "<game>\n第一段。\n\n---\n\n第二段。\n</game>",
            "裸 div 块" to "第一段\n\n<div>盒子</div>\n\n第二段",
            "引用" to "> 引用一\n>\n> 引用二\n\n普通段落",
            "列表嵌套" to "- 第一项\n\n- 第二项\n  - 嵌套项",
            "未知标签内" to "<game>\n第一段文字。\n\n第二段文字。\n</game>",
            "未知标签内·多空行" to "<game>\n第一段。\n\n\n\n第二段。\n</game>",
            "容器内·br 串块前" to "<game>\n甲文本。<br><br><br><p>乙。</p>\n</game>",
            "块间·br 串" to "<p>甲。</p><br><br><p>乙。</p>",
            "块间·单 br" to "<p>甲。</p><br><p>乙。</p>",
            "details 模板" to "<game>\n<details>\n<summary>第X章</summary>\n\n第一段文字。\n\n第二段文字。\n\n</details>\n</game>",
            "混合行内" to "文本 `code` [链](x)<br>**粗**\n\n下一段",
        ).forEach { (name, content) -> ledger(name, content) }

        log.appendLine("=".repeat(78))
        log.appendLine("流式前缀（尾部资产随增量增长的形态变化——喂 #33 主线的跳动问题）：")
        listOf(
            "第一段。", "第一段。\n", "第一段。\n\n", "第一段。\n\n第", "第一段。\n\n第二段。",
            "第一段。\n\n第二段。\n\n", "第一段。\n\n第二段。\n\n第",
        ).forEachIndexed { i, p -> ledger("流式#$i", p) }

        log.appendLine("=".repeat(78))
        val skinned = File("D:\\Mine\\_dsh_repro\\20261009\\skinned_latest.txt")
        val raw = File("D:\\Mine\\_dsh_repro\\20261009\\round2_raw.txt")
        if (skinned.exists()) {
            val text = skinned.readText(Charsets.UTF_8)
            ledger("真机·skinned（len=${text.length}）", text)
            rawWindow("skinned·门后", text, "门后的景象骤然开阔")
            rawWindow("skinned·青草味", text, "青草味")
            rawWindow("skinned·拂动", text, "像水帘般拂动")
        }
        if (raw.exists()) {
            rawWindow("raw·门后", raw.readText(Charsets.UTF_8), "门后的景象骤然开阔")
            rawWindow("raw·青草味", raw.readText(Charsets.UTF_8), "青草味")
        }
        out.parentFile.mkdirs()
        out.writeText(log.toString(), Charsets.UTF_8)
        println("paragraph-ledger -> ${out.absolutePath}")
    }
}