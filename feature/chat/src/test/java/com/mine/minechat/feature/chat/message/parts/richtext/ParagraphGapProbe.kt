package com.mine.minechat.feature.chat.message.parts.richtext

import org.intellij.markdown.html.HtmlGenerator
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.junit.jupiter.api.Test
import java.io.File

/**
 * 取证探针：**段间空行为什么变多**（用户 2026-10-09 提问）。用线上真 flavour（含段内 EOL→br 覆写）
 * 跑「GFM → 字符串阶段摘 style → jsoup → 清洗」，打印每个输入的 HTML 与最终 DOM 里 `<br>` 的位置。
 * 报告落 build/tmp/paragraph_gap.txt。
 */
class ParagraphGapProbe {

    private val out = File("build/tmp/paragraph_gap.txt")
    private val log = StringBuilder()

    private fun dump(node: Node, depth: Int, sink: StringBuilder) {
        val pad = "  ".repeat(depth)
        when (node) {
            is TextNode -> if (node.wholeText.isNotEmpty()) {
                sink.appendLine("$pad#text ${node.wholeText.replace("\n", "\\n")}")
            }

            is Element -> {
                sink.appendLine("$pad<${node.tagName()}>")
                node.childNodes().forEach { dump(it, depth + 1, sink) }
            }

            else -> Unit
        }
    }

    /** 定点取证：把 DOM 序列化成「<tag>文本`<br>`」流，打印 needle 两侧 80 字窗口。 */
    private fun focus(label: String, content: String, needle: String) {
        val held = holdTrailingHalfTag(content)
        val html = HtmlGenerator(held, parser.buildMarkdownTreeFromString(held), flavour).generateHtml()
        val stage = HtmlStyleExtractor.extract(html)
        val document = Jsoup.parse(stage.html)
        HtmlDisplaySanitizer.sanitize(document, content, stage)
        val sb = StringBuilder()
        fun walk(node: Node) {
            when (node) {
                is Element -> if (node.tagName() == "br") sb.append("<br>") else {
                    sb.append("<${node.tagName()}>")
                    node.childNodes().forEach { walk(it) }
                    sb.append("</${node.tagName()}>")
                }

                is TextNode -> sb.append(node.wholeText.replace("\n", "\\n"))
                else -> Unit
            }
        }
        document.body().childNodes().forEach { walk(it) }
        val flat = sb.toString()
        val idx = flat.indexOf(needle)
        log.appendLine("--- 定点【$label】needle=$needle 命中=${idx >= 0}")
        if (idx >= 0) {
            log.appendLine("    " + flat.substring(maxOf(0, idx - 80), minOf(flat.length, idx + 120)))
        }
    }

    private fun probe(name: String, content: String) {
        val held = holdTrailingHalfTag(content)
        val html = HtmlGenerator(held, parser.buildMarkdownTreeFromString(held), flavour).generateHtml()
        val stage = HtmlStyleExtractor.extract(html)
        val document = Jsoup.parse(stage.html)
        val display = HtmlDisplaySanitizer.sanitize(document, content, stage)
        val body = document.body()
        log.appendLine("=".repeat(78))
        log.appendLine("【$name】源长=${content.length}")
        if (content.length <= 2000) log.appendLine("源=${content.replace("\n", "\\n")}")
        if (content.length <= 2000) log.appendLine("GFM：${html.replace("\n", "\\n")}")
        log.appendLine("br 总数=${body.select("br").size}  anomalies=${display.anomalies}")
        if (content.length <= 2000) {
            val sink = StringBuilder()
            body.childNodes().forEach { dump(it, 1, sink) }
            log.appendLine("最终 DOM：\n${sink.toString().trimEnd()}")
        }
        census(body)
    }

    /** 空行普查：列出每个「连续 <br> 段」（≥2 个 = 一段可见空行）及其前后 14 字上下文。 */
    private fun census(body: Element) {
        val sb = StringBuilder()
        fun walk(node: Node, inside: String) {
            when (node) {
                is Element -> {
                    if (node.tagName() == "br") {
                        sb.append('\u0001')
                    } else {
                        val label = if (node.tagName() == "body") inside else "${node.tagName()}:"
                        node.childNodes().forEach { walk(it, label) }
                    }
                }

                is TextNode -> sb.append(node.wholeText)
                else -> Unit
            }
        }
        body.childNodes().forEach { walk(it, "") }
        val flat = sb.toString()
        var idx = flat.indexOf('\u0001')
        var runs = 0
        while (idx >= 0) {
            var end = idx
            while (end < flat.length && flat[end] == '\u0001') end++
            val n = end - idx
            val before = flat.substring(maxOf(0, idx - 16), idx).replace('\u0001', '|').replace("\n", "\\n")
            val after = flat.substring(end, minOf(flat.length, end + 16)).replace('\u0001', '|').replace("\n", "\\n")
            log.appendLine("  <br>×$n（可见空行 ${maxOf(0, n - 1)}） …$before  ‖  $after…")
            if (n >= 2) runs++
            idx = flat.indexOf('\u0001', end)
        }
        log.appendLine("  ⇒ 连续 br 段（≥2）= $runs")
    }

    @Test
    fun `取证：段间空行与 br 数量`() {
        probe("两段·单空行（markdown）", "第一段文字。\n\n第二段文字。")
        probe("两段·单换行（markdown 软换行）", "第一段文字。\n第二段文字。")
        probe("两段·两空行（markdown）", "第一段文字。\n\n\n第二段文字。")
        probe("两段·单空行（未知标签内）", "<game>第一段文字。\n\n第二段文字。</game>")
        probe("未知标签内带首尾换行", "<game>\n第一段文字。\n\n第二段文字。\n</game>")
        probe("HTML 块段落", "<p>第一段文字。</p>\n\n<p>第二段文字。</p>")
        probe("HTML 块段落·源码单空行", "<p>第一段文字。</p>\n<p>第二段文字。</p>")
        probe("模板噪声（⑩ 形态）", "<style>.card{color:red}</style>\n\n   \n\n<p>正文一</p>\n\n\n   \n\n<p>正文二</p>\n\n")
        probe("未知标签·细模板（真机形态）", "<game>\n<details>\n<summary>第X章</summary>\n\n第一段文字。\n\n第二段文字。\n\n</details>\n</game>")
        val artifacts = listOf(
            "round2_raw.txt" to File("D:\\Mine\\_dsh_repro\\20261009\\round2_raw.txt"),
            "skinned_latest.txt" to File("D:\\Mine\\_dsh_repro\\20261009\\skinned_latest.txt"),
        )
        artifacts.forEach { (label, file) ->
            if (file.exists()) probe("真机素材·$label（len=${file.readText(Charsets.UTF_8).length}）", file.readText(Charsets.UTF_8))
        }
        artifacts.forEach { (label, file) ->
            if (file.exists()) {
                val text = file.readText(Charsets.UTF_8)
                focus("$label·段落", text, "像水帘般拂动。")
                focus("$label·分隔线", text, "青草味。")
            }
        }
        out.parentFile.mkdirs()
        out.writeText(log.toString(), Charsets.UTF_8)
        println("paragraph-gap -> ${out.absolutePath}")
    }
}