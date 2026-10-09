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
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.util.Random

/**
 * 探针（2026-10-09「一大块往下闪」分析 #33）：把用户真机复现那一条**原始响应体**
 * （`F:\ST\fs.md`，复制所得 = 库储原文）喂进**线上真链路**——预设 JSON → [StRegexMapper]
 * → [DisplayRegexTransformer]（depth=0 / AI_OUTPUT，内部含显示可见性判定与预算降级）
 * → [holdTrailingHalfTag] → GFM → jsoup——逐 chunk 前缀重放，打印块级形态变迁，
 * 并对「结构跳变帧」做**逐脚本累积归因**（take(k)，指出是第几条脚本造成的跳变）。
 *
 * 输出落盘 `D:\Mine\_dsh_repro\20261009\probe_out.txt`（不依赖 Gradle stdout 配置）。
 * 与线上唯一差异同 [StreamingDetailsShapeProbe]：裸 GFM flavour（线上带段内 EOL→br 覆写，
 * 只改段内软换行、不改块级结构）+ 跳过 latex（线上 parseMarkdown 含 android.util.Log，JVM 不 mock）。
 */
class StreamingTagSwapProbe {

    private val flavour = GFMFlavourDescriptor(makeHttpsAutoLinks = true, useSafeLinks = true)
    private val parser = MarkdownParser(flavour)
    private val preset = File("F:\\ST\\预设\\Izumi 1002.json")
    private val rawFile = File("F:\\ST\\fs.md")
    private val outFile = File("D:\\Mine\\_dsh_repro\\20261009\\probe_out.txt")
    private val log = StringBuilder()
    private var lastI = 0

    private fun scripts(): List<RegexScript> {
        val root = Json.parseToJsonElement(preset.readText(Charsets.UTF_8))
        return StRegexMapper.mapPresetBuiltIn(root).filter { !it.disabled }
    }

    /** 线上显示换肤真入口。 */
    private fun skin(text: String, scripts: List<RegexScript>): String {
        val out = DisplayRegexTransformer.transformParts(
            ChatRole.Assistant, listOf(ChatMessagePart.Text(content = text)), 0, scripts,
        )
        return (out.first() as ChatMessagePart.Text).content
    }

    private fun describe(node: Node): String = when {
        node is TextNode -> if (node.isBlank) "" else "text(${node.text().trim().length})"
        node is Element -> when (node.tagName()) {
            "pre" -> {
                val code = node.selectFirst("code")
                val lang = code?.className()?.substringAfter("language-", "")?.ifEmpty { "?" } ?: "?"
                val t = node.wholeText()
                "pre[lang=$lang lines=${t.count { it == '\n' } + 1} chars=${t.length}]"
            }
            "details" -> "details(summary=${node.children().any { it.tagName() == "summary" }})"
            else -> "${node.tagName()}(${node.wholeText().trim().length})"
        }
        else -> "?"
    }

    /** 块级形态（含文本体量，用来看「整块出现/消失」）。 */
    private fun shape(text: String): List<String> {
        val held = holdTrailingHalfTag(text)
        val html = HtmlGenerator(held, parser.buildMarkdownTreeFromString(held), flavour).generateHtml()
        return Jsoup.parse(html).body().childNodes().map { describe(it) }.filter { it.isNotEmpty() }
    }

    /** 结构键：块序列 + 代码块体量（结构层面的跳变）。 */
    private fun structural(shape: List<String>): String =
        shape.joinToString(" | ") { it.substringBefore("(") } +
            shape.joinToString("") { Regex("chars=(\\d+)").find(it)?.groupValues?.get(1) ?: "" }

    /** 渲染体量代理：显示文字总长（块内容被整块塞进某元素时也如实增长）。 */
    private fun volume(shape: List<String>): Int =
        shape.sumOf { s -> Regex("\\((\\d+)\\)").find(s)?.groupValues?.get(1)?.toInt() ?: 0 } +
            shape.sumOf { s -> Regex("chars=(\\d+)").find(s)?.groupValues?.get(1)?.toInt() ?: 0 }

    /** DOM 大纲（看嵌套归属，不打印正文）。 */
    private fun outline(node: Node, depth: Int, sink: StringBuilder, budget: IntArray) {
        if (budget[0] <= 0) return
        val pad = "  ".repeat(depth)
        when (node) {
            is TextNode -> {
                if (!node.isBlank) {
                    sink.appendLine("$pad#text(${node.text().trim().length})")
                    budget[0]--
                }
            }
            is Element -> {
                sink.appendLine("$pad<${node.tagName()}> ${node.wholeText().trim().length}")
                budget[0]--
                node.childNodes().forEach { outline(it, depth + 1, sink, budget) }
            }
            else -> Unit
        }
    }

    private fun diffBrief(a: String, b: String): String {
        var p = 0
        while (p < a.length && p < b.length && a[p] == b[p]) p++
        var s = 0
        while (s < a.length - p && s < b.length - p && a[a.length - 1 - s] == b[b.length - 1 - s]) s++
        val gone = a.substring(p, a.length - s).replace("\n", "\\n")
        val add = b.substring(p, b.length - s).replace("\n", "\\n")
        return "del=${a.length - s - p}char[${gone.take(46)}] add=${b.length - s - p}char[${add.take(46)}]"
    }

    @Test
    fun `流式前缀重放：逐脚本归因 + 块形态变迁`() {
        assumeTrue(preset.exists() && rawFile.exists(), "缺本地素材，跳过")
        val full = rawFile.readText(Charsets.UTF_8)
        val all = scripts()
        log.appendLine("=== 素材 ===  原文 ${full.length} 字 / 启用脚本 ${all.size} 条")
        log.appendLine()

        log.appendLine("=== 阶段 A：全文逐脚本累积（take(k)），指出每条脚本干了什么 ===")
        var prev = full
        for (k in 1..all.size) {
            val out = skin(full, all.take(k))
            val sh = shape(out)
            val changed = out != prev
            log.appendLine("k=$k ${all[k - 1].name}${if (changed) "" else "   (无变化)"}")
            if (changed) {
                log.appendLine("    ${diffBrief(prev, out)}  显示文 ${out.length} 字")
                log.appendLine("    块形态: ${sh.joinToString(" | ")}  [渲染体量 ${volume(sh)}]")
                if (k <= 6) {
                    val sink = StringBuilder()
                    Jsoup.parse(domHtml(out)).body().childNodes().forEach { outline(it, 2, sink, intArrayOf(22)) }
                    log.appendLine("    DOM 大纲:")
                    log.appendLine(sink.toString().trimEnd())
                }
            }
            prev = out
        }
        log.appendLine()

        log.appendLine("=== 阶段 B：流式前缀重放（chunk 1~12 字；打印「块序列变化」或「体量跳变≥120 字」的帧）===")
        val rnd = Random(42)
        var i = 0
        var prevKey = ""
        var prevVol = -1
        var frame = 0
        while (i < full.length) {
            i = (i + 1 + rnd.nextInt(12)).coerceAtMost(full.length)
            frame++
            val out = skin(full.substring(0, i), all)
            val sh = shape(out)
            val key = structural(sh)
            val vol = volume(sh)
            val jump = prevVol >= 0 && vol - prevVol >= 120
            val drop = prevVol >= 0 && vol < prevVol
            if (key != prevKey || jump || drop) {
                log.appendLine("[$i/${full.length} 帧$frame] 显示文 ${out.length} 字 / 渲染体量 $vol" +
                    (if (jump) "  <<< 体量跳增 +${vol - prevVol}" else "") +
                    (if (drop) "  <<< 体量回退 ${vol - prevVol}" else ""))
                log.appendLine("    块形态: ${sh.joinToString(" | ")}")
                if (key != prevKey) {
                    for (k in 1..all.size) {
                        val now = shape(skin(full.substring(0, i), all.take(k))).joinToString("|")
                        val then = shape(skin(full.substring(0, lastI), all.take(k))).joinToString("|")
                        if (now != then) {
                            log.appendLine("    <- 结构变归属：第 $k 条「${all[k - 1].name}」")
                            break
                        }
                    }
                }
                prevKey = key
                lastI = i
            }
            prevVol = vol
        }
        log.appendLine("=== 结束（全长 ${full.length}）===")

        // 最终态三件套落盘，便于逐字核对
        val finalSkin = skin(full, all)
        File(outFile.parentFile, "probe_skinned_final.txt").writeText(finalSkin, Charsets.UTF_8)
        File(outFile.parentFile, "probe_html_final.html").writeText(domHtml(finalSkin), Charsets.UTF_8)
        val tree = StringBuilder()
        Jsoup.parse(domHtml(finalSkin)).body().childNodes()
            .forEach { outline(it, 0, tree, intArrayOf(400)) }
        File(outFile.parentFile, "probe_dom_outline.txt").writeText(tree.toString(), Charsets.UTF_8)
        outFile.writeText(log.toString(), Charsets.UTF_8)
        println("probe output -> ${outFile.absolutePath}")
    }

    /** markdown → HTML（线上 HtmlGenerator 同一调用形态）。 */
    private fun domHtml(text: String): String {
        val held = holdTrailingHalfTag(text)
        return HtmlGenerator(held, parser.buildMarkdownTreeFromString(held), flavour).generateHtml()
    }
}