package com.mine.minechat.feature.chat.message.parts.richtext

import com.mine.minechat.core.domain.prompt.regex.DisplayRegexTransformer
import com.mine.minechat.core.domain.prompt.regex.StRegexMapper
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.RegexScript
import kotlinx.serialization.json.Json
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.html.HtmlGenerator
import org.intellij.markdown.parser.MarkdownParser
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * 探针（2026-10-09 台账 #33 第二轮）：把用户真机那条**原始响应体**（`round2_raw.txt`，复制所得）
 * 喂进线上真链路——预设 JSON → [StRegexMapper] → [DisplayRegexTransformer] → [holdTrailingHalfTag]
 * → GFM → jsoup，回答两件事：
 *  1) 逐条脚本归因「谁把 2738 字放大到 7 万余字」（线上实测 parse len=77824）；
 *  2) **正文被谁吞掉**：关键子串（`Pass` / 正文首句 / `<details>` 留言）在最终 DOM 里落在哪个元素，
 *     并打印其祖先链与各层文本量 —— 呼应屏上只渲染出 `Pass``` ` + 一个折叠栏（uiautomator 实证）。
 *
 * 输出落盘 `D:\Mine\_dsh_repro\20261009\round2_*.txt|html`（不依赖 Gradle stdout 配置）。
 */
class Round2SwallowProbe {

    private val flavour = GFMFlavourDescriptor(makeHttpsAutoLinks = true, useSafeLinks = true)
    private val parser = MarkdownParser(flavour)
    private val preset = File("F:\\ST\\预设\\Izumi 1002.json")
    private val rawFile = File("D:\\Mine\\_dsh_repro\\20261009\\round2_raw.txt")
    private val outDir = File("D:\\Mine\\_dsh_repro\\20261009")
    private val log = StringBuilder()

    private fun line(s: String = "") = log.appendLine(s)

    private fun scripts(): List<RegexScript> =
        StRegexMapper.mapPresetBuiltIn(Json.parseToJsonElement(preset.readText(Charsets.UTF_8)))
            .filter { !it.disabled }

    /** 线上显示换肤真入口（depth=0 / Assistant）。 */
    private fun skin(text: String, scripts: List<RegexScript>): String {
        val out = DisplayRegexTransformer.transformParts(
            ChatRole.Assistant, listOf(ChatMessagePart.Text(content = text)), 0, scripts,
        )
        return (out.first() as ChatMessagePart.Text).content
    }

    /** markdown → HTML（线上 HtmlGenerator 同一调用形态）。 */
    private fun domHtml(text: String): String {
        val held = holdTrailingHalfTag(text)
        return HtmlGenerator(held, parser.buildMarkdownTreeFromString(held), flavour).generateHtml()
    }

    private fun outline(node: Node, depth: Int, sink: StringBuilder, budget: IntArray) {
        if (budget[0] <= 0) return
        val pad = "  ".repeat(depth)
        when (node) {
            is TextNode -> if (!node.isBlank) {
                sink.appendLine("$pad#text \"${node.text().trim().take(60)}\"")
                budget[0]--
            }

            is Element -> {
                sink.appendLine("$pad<${node.tagName()}> wholeText=${node.wholeText().trim().length}")
                budget[0]--
                node.childNodes().forEach { outline(it, depth + 1, sink, budget) }
            }

            else -> Unit
        }
    }

    /** 关键子串落点：取「含该子串且文本最短」的元素 = 真正承载它的节点，并打印祖先链各层体量。 */
    private fun locate(doc: Document, needle: String) {
        val holders = doc.allElements.filter { it.wholeText().contains(needle) }
        line("  「$needle」命中元素 ${holders.size} 个；最内层：")
        val inner = holders.minByOrNull { it.wholeText().length } ?: return
        var cur: Element? = inner
        val chain = mutableListOf<String>()
        while (cur != null) {
            chain.add("<${cur.tagName()}>(${cur.wholeText().trim().length})")
            cur = cur.parent()
        }
        line("     " + chain.reversed().joinToString(" > "))
    }

    @Test
    fun `第二轮：脚本放大归因 + 正文吞没落点`() {
        assumeTrue(preset.exists() && rawFile.exists(), "缺本地素材，跳过")
        val full = rawFile.readText(Charsets.UTF_8)
        val all = scripts()
        line("=== 素材 ===  原文 ${full.length} 字 / 启用脚本 ${all.size} 条")

        line()
        line("=== A. 逐条累积应用（谁改变了文本）===")
        var prev = full
        for (k in 1..all.size) {
            val out = skin(full, all.take(k))
            if (out != prev) line("  k=$k ${all[k - 1].name}: ${prev.length} → ${out.length} 字")
            prev = out
        }
        val skinned = skin(full, all)
        line("  最终换肤后 = ${skinned.length} 字（线上 parse len=77824）")

        line()
        line("=== B. 单条脚本独立应用（谁单独就能放大/吞掉）===")
        for (s in all) {
            val one = skin(full, listOf(s))
            if (one != full) line("  [${s.name}] ${full.length} → ${one.length} 字")
        }

        val html = domHtml(skinned)
        val doc = Jsoup.parse(html)
        line()
        line("=== C. 最终 DOM 顶层节点（body 直系）===")
        doc.body().childNodes().forEach { n ->
            val t = when (n) {
                is TextNode -> if (n.isBlank) "" else "#text(${n.text().trim().length})"
                is Element -> "<${n.tagName()}>(wholeText=${n.wholeText().trim().length})"
                else -> "?"
            }
            if (t.isNotEmpty()) line("  $t")
        }

        line()
        line("=== D. 关键子串落点（决定屏上看得见什么）===")
        listOf("Pass", "薄雾像是一层未被揉碎的丝棉", "小猫之神的留言", "喵呜~小猫之神在认真盘算").forEach { locate(doc, it) }

        line()
        line("=== E. DOM 大纲（前 60 节点）===")
        val sink = StringBuilder()
        doc.body().childNodes().forEach { outline(it, 1, sink, intArrayOf(60)) }
        line(sink.toString().trimEnd())

        outDir.mkdirs()
        File(outDir, "round2_skinned.txt").writeText(skinned, Charsets.UTF_8)
        File(outDir, "round2_html.html").writeText(html, Charsets.UTF_8)
        File(outDir, "round2_probe.txt").writeText(log.toString(), Charsets.UTF_8)
        println("round2 probe -> ${File(outDir, "round2_probe.txt").absolutePath}")
    }

    /**
     * 迭代套用实验：线上实测 `skin.built in=2669 out=77824`（放大 29 倍），而单次应用只有 10827。
     * 若「皮肤吃自己的输出」（把已换肤文本再喂一遍）能到 7 万级，即为线上 77824 的成因。
     */
    @Test
    fun `第二轮：皮肤自吃实验（迭代套用是否放大到 7 万级）`() {
        assumeTrue(preset.exists() && rawFile.exists(), "缺本地素材，跳过")
        val scratch = StringBuilder()
        val all = scripts()
        var text = rawFile.readText(Charsets.UTF_8)
        scratch.appendLine("原文 = ${text.length} 字")
        for (pass in 1..4) {
            text = skin(text, all)
            val doc = Jsoup.parse(domHtml(text))
            val top = doc.body().childNodes().joinToString(" | ") { n ->
                when (n) {
                    is TextNode -> if (n.isBlank) "" else "#text(${n.text().trim().length})"
                    is Element -> "<${n.tagName()}>(${n.wholeText().trim().length})"
                    else -> ""
                }
            }.replace(" |  | ", " | ")
            scratch.appendLine("第 $pass 遍后 = ${text.length} 字")
            scratch.appendLine("   顶层: $top")
            val passholders = doc.allElements.filter { it.wholeText().contains("薄雾像是一层未被揉碎的丝棉") }
            val inner = passholders.minByOrNull { it.wholeText().length }
            if (inner != null) {
                var cur: Element? = inner
                val chain = mutableListOf<String>()
                while (cur != null) {
                    chain.add("<${cur.tagName()}>(${cur.wholeText().trim().length})")
                    cur = cur.parent()
                }
                scratch.appendLine("   正文首句落点: " + chain.reversed().joinToString(" > "))
            } else {
                scratch.appendLine("   正文首句: 已不在 DOM 文本中（被解析器丢弃/吞并）")
            }
            if (text.length > 60000) break
            File(outDir, "round2_pass${pass}_skinned.txt").writeText(text, Charsets.UTF_8)
        }
        File(outDir, "round2_selfeat.txt").writeText(scratch.toString(), Charsets.UTF_8)
        println("selfeat -> ${File(outDir, "round2_selfeat.txt").absolutePath}")
    }
}