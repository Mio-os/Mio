package com.mine.minechat.feature.chat.message.parts.richtext

import org.intellij.markdown.html.HtmlGenerator
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.io.File

/**
 * 变体扫描探针（2026-10-12，用户令「检测其他变体风险」）：枚举「包裹标签/裸文本 + 围栏」的各种
 * 形态，逐个走**线上同款**链路（[protectFenceLines] → GFM → jsoup），对比「修复前 / 修复后」，
 * 判定围栏是否存活（存活口径 = 出现带 language-* 的 code 的 pre）。
 *
 * 输出 build/variants-out.txt。
 */
class FenceProtectVariantProbe {

    private val body = "<!DOCTYPE html>\n<html lang=\"zh-CN\">\n<head>\n<script>x</script>\n</head>\n<body>\n<div>hi</div>\n</body>\n</html>"

    private fun fenced(prefix: String, suffix: String = ""): String = prefix + "```html\n" + body + "\n```" + suffix

    /** 返回「围栏是否存活 + 语言 + pre 数」摘要。 */
    private fun analyze(label: String, raw: String, sb: StringBuilder, protect: Boolean): Boolean {
        val source = if (protect) protectFenceLines(raw) else raw
        val html = HtmlGenerator(source, parser.buildMarkdownTreeFromString(source), flavour).generateHtml()
        val doc = Jsoup.parse(html)
        val pres = doc.select("pre")
        val codes = pres.mapNotNull { it.selectFirst("code") }
        val withLang = codes.filter { c -> c.classNames().any { it.startsWith("language-") } }
        val ok = withLang.isNotEmpty()
        val head = withLang.firstOrNull()?.wholeText()?.take(28)?.replace("\n", "\\n") ?: "-"
        sb.appendLine(
            "%-4s %-34s pre=%d 带语言pre=%d 围栏存活=%s head=[%s]".format(
                if (protect) "后" else "前", label, pres.size, withLang.size, if (ok) "是" else "否", head,
            )
        )
        if (protect && source.length != raw.length) sb.appendLine("        （补了 ${source.length - raw.length} 字符空行）")
        return ok
    }

    @Test
    fun `枚举包裹标签与围栏组合的变体风险`() {
        val sb = StringBuilder()
        val cases: List<Pair<String, String>> = listOf(
            // —— 真机案：包裹闭合标签独占一行 ——
            "闭合 </maintext> 独占一行" to fenced("正文\n\n</maintext>\n"),
            "闭合 </status_block> 独占一行" to fenced("正文\n\n</status_block>\n"),
            "闭合 </MAINTEXT> 大写" to fenced("正文\n\n</MAINTEXT>\n"),
            "闭合 </maintext> 带尾随空格" to fenced("正文\n\n</maintext>   \n"),
            // 真 CRLF 全文（此前误用 replace 构造出畸形串）
            "全 CRLF 换行 + 闭合标签独立行" to fenced("正文\r\n\r\n</maintext>\r\n").let { it }.replace("\n", "\r\n"),
            // —— 开放自定义标签独占一行（ST 常态包裹）——
            "开放 <status_block> 独占一行" to fenced("<status_block>\n"),
            "开放 <maintext> 独占一行" to fenced("<maintext>\n"),
            "开放 <charsay> 独占一行" to fenced("<charsay>\n"),
            "开放标签 + 闭合标签包裹围栏" to fenced("<status_block>\n", "\n</status_block>"),
            // —— type 6 名册标签 ——
            "开放 <div> 独占一行" to fenced("<div>\n"),
            "开放 <div class=x> 独占一行" to fenced("<div class=\"box\">\n"),
            "同行含内容的 <div>x</div>" to fenced("<div>x</div>\n"),
            "同行含内容的 <details>卡</details>" to fenced("<details>x</details>\n"),
            "开放 <p> 独占一行" to fenced("<p>\n"),
            "开放 <center> 独占一行" to fenced("<center>\n"),
            "开放 <details open> 独占一行" to fenced("<details open>\n"),
            "开放 <table> 独占一行" to fenced("<table>\n"),
            // —— 缩进变体 ——
            "标签缩进 2 空格独占一行" to fenced("  </maintext>\n"),
            "标签缩进 4 空格（缩进代码块语义）" to fenced("    </maintext>\n"),
            // —— type 1 raw-text（不该动；「未闭合」两条为人工构造，真机案与之无关）——
            "同行闭合的 <script src></script>" to fenced("<script src=\"a.js\"></script>\n"),
            "未闭合 <script> 之后接围栏" to fenced("<script>\nvar a = 1;\n"),
            "未闭合 <style> 之后接围栏" to fenced("<style>\n.a{}\n"),
            // —— 声明/注释（type 2，止于本行）——
            "<!-- 注释 --> 独占一行" to fenced("<!-- hi -->\n"),
            "<!DOCTYPE html> 独占一行" to fenced("<!DOCTYPE html>\n"),
            // —— 对照组：不该有任何改动 ——
            "普通正文后直接接围栏" to fenced("这是普通正文。\n"),
            "空行之后接围栏" to fenced("正文\n\n"),
            "消息首行即围栏" to fenced(""),
            "波浪线围栏 + 闭合标签" to "正文\n\n</maintext>\n~~~js\nlet a = 1\n~~~",
            "围栏内含 </maintext> 字面量" to "```html\n<div>a</div>\n</maintext>\n```",
        )

        sb.appendLine("===== 变体扫描：修复前 vs 修复后 =====")
        var risky = 0
        for ((label, raw) in cases) {
            analyze(label, raw, sb, protect = false)
            val fixedOk = analyze(label, raw, sb, protect = true)
            val rawOk = run {
                val html = HtmlGenerator(raw, parser.buildMarkdownTreeFromString(raw), flavour).generateHtml()
                Jsoup.parse(html).select("pre").any { p -> p.selectFirst("code")?.classNames()?.any { it.startsWith("language-") } == true }
            }
            if (!rawOk) {
                if (fixedOk) sb.appendLine("        → 修复已覆盖") else { sb.appendLine("        → ⚠ 修复未覆盖（人工构造变体，非真机成因；见 KDoc 边界）"); risky++ }
            }
            sb.appendLine()
        }
        sb.appendLine("未覆盖项数（全部为人工构造的未闭合 raw-text 变体）：$risky")

        // 语言嗅探面（围栏存活但可能仍进不了富路由）：裸围栏 + 文档头形态
        sb.appendLine()
        sb.appendLine("===== 裸围栏语言嗅探（looksLikeHtmlDocument）=====")
        listOf(
            "裸围栏 + <!DOCTYPE html> 开头" to "<!DOCTYPE html>\n<html>\n<body>x</body>\n</html>",
            "裸围栏 + <html> 开头" to "<html lang=\"zh\">\n<body>x</body>\n</html>",
            "裸围栏 + 前导空行" to "\n\n<!DOCTYPE html>\n<html></html>",
            "裸围栏 + 前导注释" to "<!-- c -->\n<!DOCTYPE html>\n<html></html>",
            "裸围栏 + 前导包裹 div" to "<div class=\"wrap\">\n<!DOCTYPE html>\n<html></html>\n</div>",
            "裸围栏 + BOM" to "\uFEFF<!DOCTYPE html>\n<html></html>",
            "裸围栏 + 大小写混写 DoCtYpE" to "<!DoCtYpE HtMl>\n<html></html>",
        ).forEach { (label, code) ->
            sb.appendLine("%-4s %-30s 判定 html=%s".format("嗅", label, looksLikeHtmlDocument(code)))
        }
        File("build/variants-out.txt").writeText(sb.toString(), Charsets.UTF_8)
    }

    /**
     * 修复副作用面：补空行不得拆散段内文字 / 不得改动围栏内容 / 流式增长期形状稳定
     * （帧间不得出现「已显示的代码块退回纯文本」型回退）。
     */
    @Test
    fun `修复副作用与流式稳定性`() {
        val sb = StringBuilder()
        sb.appendLine("===== 副作用面 =====")

        // ① 段内行内标签 + 紧邻围栏：补空行后段落文本必须逐字不变、只多块级间隔
        val inline = "正文第一段\n<maintext>\n正文继续\n</maintext>\n```html\n<p>x</p>\n```"
        val fixedInline = protectFenceLines(inline)
        val segOk = fixedInline.replace("\n\n", "\n").contains("正文第一段\n<maintext>\n正文继续\n</maintext>")
        sb.appendLine("① 段内文字保持连续=$segOk（补空行=${fixedInline.length - inline.length} 字符）")

        // ② 围栏内容零改动：修复前后 pre 的 code 文本必须逐字节相同
        run {
            fun codeOf(src: String): String? {
                val html = HtmlGenerator(src, parser.buildMarkdownTreeFromString(src), flavour).generateHtml()
                return Jsoup.parse(html).selectFirst("pre code")?.wholeText()
            }
            val before = codeOf(inline)
            val after = codeOf(fixedInline)
            sb.appendLine("② 围栏 code 逐字节不变=${before == after}（len ${before?.length} → ${after?.length}）")
        }

        // ③ 流式：逐字符前缀增长，统计帧间「代码块存活」是否出现 是→否 回退
        run {
            val full = "正文\n\n</maintext>\n```html\n<!DOCTYPE html>\n<html>\n<body>hi</body>\n</html>\n```"
            var prev = false
            var flips = 0
            var firstOkAt = -1
            for (n in 1..full.length) {
                val prefix = full.substring(0, n)
                val src = protectFenceLines(holdTrailingHalfTag(prefix))
                val html = HtmlGenerator(src, parser.buildMarkdownTreeFromString(src), flavour).generateHtml()
                val ok = Jsoup.parse(html).select("pre").any { p ->
                    p.selectFirst("code")?.classNames()?.any { c -> c.startsWith("language-") } == true
                }
                if (prev && !ok) flips++
                if (ok && firstOkAt < 0) firstOkAt = n
                prev = ok
            }
            sb.appendLine("③ 流式 ${full.length} 帧：首次存活于第 $firstOkAt 字符，围栏存活→消失回退次数=$flips")
        }

        // ④ 围栏内的缩进标签行不得被当块引导（4 空格 = 缩进代码块语义，本就不吞）
        run {
            val inFence = "```html\n<div>a</div>\n</maintext>\n```"
            sb.appendLine("④ 围栏内标签行零改动=" + (protectFenceLines(inFence) == inFence))
        }

        sb.appendLine()
        sb.appendLine("===== 裸围栏嗅探变量（围栏存活但可能仍降级源码卡）=====")
        listOf(
            "前 64 字符内即文档头" to "<!DOCTYPE html>\n<html></html>",
            "注释占满前 64 字符" to "<!--" + "x".repeat(70) + "-->\n<!DOCTYPE html>\n<html></html>",
            "文档头在第 70 字符后" to " ".repeat(70) + "<!DOCTYPE html>\n<html></html>",
            "前导空行 + <html>（trimStart 应吸收）" to "\n\n  <html lang=\"zh\">",
            "DOCTYPE 无 html 后缀" to "<!DOCTYPE html PUBLIC \"-//W3C//DTD\">",
            "小写 doctype 带空格" to "<!doctype  html>\n<html></html>",
        ).forEach { (label, code) -> sb.appendLine("%-4s %-36s html=%s".format("嗅", label, looksLikeHtmlDocument(code))) }

        File("build/variants-out2.txt").writeText(sb.toString(), Charsets.UTF_8)
    }
}
