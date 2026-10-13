package com.mine.minechat.feature.chat.message.parts.richtext

import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.html.HtmlGenerator
import org.jsoup.Jsoup
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * 探针（2026-10-12 真机症状：`<maintext>` 包裹 + ```html 围栏的消息被解析成
 * 「前段纯文本 + 中段无语言代码块 + 尾围栏纯文本」）：把真机原样消息喂**线上同款**
 * [flavour]/[parser]（只绕开 android.util.Log），转储 AST 顶层 + jsoup 块级形态，
 * 并对比三种变体，定位围栏被谁吞掉。
 *
 * 输出写 build/repro-out.txt（gradle 未开 standardStreams）。
 */
class StatusBlockReproProbe {

    private fun render(label: String, raw: String, sb: StringBuilder) {
        val source = holdTrailingHalfTag(raw)
        val tree = parser.buildMarkdownTreeFromString(source)
        val html = HtmlGenerator(source, tree, flavour).generateHtml()
        val doc = Jsoup.parse(html)
        val pres = doc.select("pre")
        sb.appendLine("===== $label (len=${source.length}) =====")
        sb.appendLine("AST 顶层: " + tree.children.joinToString(", ") { it.type.toString() })
        tree.children.forEach { c: ASTNode ->
            val text = source.substring(c.startOffset, c.endOffset)
            sb.appendLine("  [${c.type}] len=${c.endOffset - c.startOffset} head=${text.take(50).replace("\n", "\\n")}")
        }
        sb.appendLine("jsoup body children: " + doc.body().children().joinToString(", ") { it.tagName() })
        sb.appendLine("pre count=${pres.size}")
        pres.forEachIndexed { i, p ->
            val code = p.selectFirst("code")
            val lang = code?.classNames()?.joinToString(",") ?: "-"
            val head = code?.wholeText()?.take(60)?.replace("\n", "\\n") ?: ""
            sb.appendLine("  pre[$i] lang=[$lang] head=[$head]")
        }
        sb.appendLine("maintext 存在=${doc.select("maintext").isNotEmpty()}")
        doc.select("maintext").forEach { m ->
            sb.appendLine("  maintext 子元素=" + m.children().joinToString(",") { it.tagName() } +
                " 文本头=" + m.wholeText().take(40).replace("\n", "\\n"))
        }
        sb.appendLine()
    }

    @Test
    fun `转储真机消息三种变体的解析形态`() {
        // 真机原样消息（用户复制所得，含 RP 正文，故不入库；缺失即跳过）
        val rawFile = File("F:\\fs.md")
        assumeTrue(rawFile.isFile, "缺 F:\\fs.md（真机复制所得原样消息），跳过")
        val raw = rawFile.readText(Charsets.UTF_8)
        val sb = StringBuilder()
        // A：原样
        render("A 原样", raw, sb)
        // B：`</maintext>` 后补一个空行（围栏与 HTML 块解耦）
        render("B </maintext> 后补空行", raw.replace("</maintext>\n```html", "</maintext>\n\n```html"), sb)
        // C：body 段整体去掉 4 空格缩进 + 保持无空行
        val dedented = raw.lines().joinToString("\n") { line ->
            if (line.startsWith("    ")) line.removePrefix("    ") else line
        }
        render("C 去缩进", dedented, sb)
        // D：B + C 同时
        render("D 补空行 + 去缩进",
            raw.replace("</maintext>\n```html", "</maintext>\n\n```html").lines().joinToString("\n") {
                if (it.startsWith("    ")) it.removePrefix("    ") else it
            }, sb)
        // E（主假设）：`</maintext>` 前补空行 ⇒ 它单独成行 = HTML 块开头 ⇒ 吞掉围栏行 + 整个 head
        render("E </maintext> 前补空行", raw.replace("\n</maintext>\n", "\n\n</maintext>\n"), sb)
        // F：E + status_block 包裹（真机另有 status_block 形态）
        val withBlock = raw.replace("<maintext>", "<status_block>\n<maintext>")
            .replace("```\n", "```\n</status_block>\n")
            .replace("\n</maintext>\n", "\n\n</maintext>\n")
        render("F E + status_block 包裹", withBlock, sb)
        // G：E 变体，转储生成 HTML 尾部（看 </maintext> 与围栏在 HTML 里长什么样）
        val variantE = raw.replace("\n</maintext>\n", "\n\n</maintext>\n")
        val srcE = holdTrailingHalfTag(variantE)
        val htmlE = HtmlGenerator(srcE, parser.buildMarkdownTreeFromString(srcE), flavour).generateHtml()
        sb.appendLine("===== G 变体 E 的 HTML 片段（围栏前后各 400 字符） =====")
        val fenceAt = htmlE.indexOf("```html")
        sb.appendLine("围栏在 HTML 中的位置=$fenceAt")
        sb.appendLine(htmlE.substring(maxOf(0, fenceAt - 300), minOf(htmlE.length, fenceAt + 500)))
        sb.appendLine()
        // H（修复验证）：真机形态（</maintext> 独占一行）过线上 protectFenceLines 后的解析形态
        val fixedRaw = protectFenceLines(raw.replace("\n</maintext>\n", "\n\n</maintext>\n"))
        render("H 真机形态 + protectFenceLines", fixedRaw, sb)
        File("build/repro-out.txt").writeText(sb.toString(), Charsets.UTF_8)
    }
}
