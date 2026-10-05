package com.mine.minechat.feature.chat.message.parts.richtext

import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.html.HtmlGenerator
import org.intellij.markdown.parser.MarkdownParser
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.junit.jupiter.api.Test
import java.io.File

/**
 * 探针：vendored markdown 引擎（org.intellij.markdown 0.7.4 系）对「原文里的原生 HTML 标签」透传现状——
 * 行内 HTML（段落中夹 <font>/<span>）、块级 HTML（<div>/<details> 独立成块）、混合场景各是什么样。
 * 结论写进 build/html-probe.txt 供人读，不做断言（探针定性用，定性后由正式用例接管）。
 * flavour 参数与 MarkdownMath.parseMarkdown 保持一致（makeHttpsAutoLinks + useSafeLinks）。
 */
class HtmlPassthroughProbeTest {

    private val flavour = GFMFlavourDescriptor(makeHttpsAutoLinks = true, useSafeLinks = true)

    private fun toHtml(markdown: String): String {
        val tree = MarkdownParser(flavour).buildMarkdownTreeFromString(markdown)
        return HtmlGenerator(markdown, tree, flavour).generateHtml()
    }

    @Test
    fun probeHtmlPassthrough() {
        val cases = linkedMapOf(
            "inline-in-paragraph" to
                "Hello <font color=\"red\">world</font> and <span style=\"color:#0f0\">green</span> tail.",
            "block-div" to
                "<div style=\"text-align:center\">centered line</div>",
            "block-details" to
                "<details>\n<summary>Open me</summary>\nhidden body\n</details>",
            "mixed-md-html" to
                "**bold** then <u>underline</u>\n\n<center>center block</center>",
            "bare-lt-escape" to
                "a < b and <notatag",
            "nested-inline" to
                "<span style=\"color:red\">R<b>boldR</b></span> plain",
        )
        val report = cases.entries.joinToString("\n\n") { (name, md) ->
            "==== $name ====\n---- IN ----\n$md\n---- OUT ----\n${toHtml(md)}"
        }
        File("build").mkdirs()
        File("build/html-probe.txt").writeText(report)
        println(report)
    }

    /** 用户实测片段全文探针：原文 → 生产同构解析 → jsoup DOM 树（标签+关键属性+文本预览），定性排查「颜色没生效」。 */
    @Test
    fun probeUserFragment() {
        val fragment = """
🎨

<font color="red">红色文字（font 标签）</font>
<font color="#FF69B4">粉色文字（十六进制色号）</font>
<span style="color:#3B82F6;">蓝色文字（span + style）</span>
<span style="color:#10B981; font-weight:bold;">绿色加粗文字</span>

<span style="color:orange; font-size:1.2em;">橙色的放大文字</span>
<span style="color:#9333EA; font-size:18px; font-style:italic;">紫色斜体 18px</span>
<span style="color:#fff; background-color:#EF4444; padding:2px 8px; border-radius:4px;">红底白字标签</span>

<center><b>使用 center 标签的居中内容</b></center>

<p style="text-align:center; color:#6B7280;">使用 text-align 的居中段落</p>

<h3 style="text-align:center; color:#2563EB; border-bottom:2px solid #2563EB; padding-bottom:4px;">居中标题 + 底部边框</h3>

<div style="background-color:#F3F4F6; border-left:4px solid #3B82F6; padding:12px; margin:8px 0;">
  <b>提示框效果：</b>这是一个带左侧蓝色边条的 div 提示块～
</div>

<div style="background:#EEF2FF; border:1px dashed #818CF8; border-radius:8px; padding:16px; text-align:center; color:#4338CA;">
  ✨ 虚线边框圆角卡片 ✨
</div>

<div style="display:flex; gap:8px; justify-content:center;">
  <span style="background:#FEE2E2; color:#B91C1C; padding:6px 14px; border-radius:999px;">标签一</span>
  <span style="background:#DCFCE7; color:#15803D; padding:6px 14px; border-radius:999px;">标签二</span>
  <span style="background:#FEF3C7; color:#B45309; padding:6px 14px; border-radius:999px;">标签三</span>
</div>

<div style="max-width:480px; margin:16px auto; border:1px solid #E5E7EB; border-radius:12px; overflow:hidden;">
  <div style="background:linear-gradient(135deg,#6366F1,#EC4899); color:#fff; text-align:center; padding:12px;">
    <span style="font-size:1.3em; font-weight:bold;">渐变色卡片标题</span>
  </div>
  <div style="padding:16px; color:#374151; line-height:1.8;">
    <span style="color:#EC4899;">粉色高亮</span>、
    <span style="color:#22C55E;">绿色高亮</span> 和
    <span style="background:#FDE68A;">黄色荧光笔</span> 效果混用在同一段落里。
    <div style="margin-top:10px; text-align:center;">
      <small style="color:#9CA3AF;">—— 测试结束分割线 ——</small>
    </div>
  </div>
</div>
        """.trimIndent()

        val html = toHtml(fragment)
        val doc = Jsoup.parseBodyFragment(html)
        fun walk(node: Node, depth: Int, sb: StringBuilder) {
            val indent = "  ".repeat(depth)
            when (node) {
                is TextNode -> {
                    val t = node.text().trim()
                    if (t.isNotEmpty()) sb.appendLine("$indent#text \"${t.take(24)}\"")
                }
                is Element -> {
                    val attrs = node.attributes().joinToString(" ") { "${it.key}=\"${it.value.take(60)}\"" }
                    sb.appendLine("$indent<${node.tagName()}${if (attrs.isEmpty()) "" else " $attrs"}>")
                    node.childNodes().forEach { walk(it, depth + 1, sb) }
                }
            }
        }
        val dom = StringBuilder().also { sb -> doc.body().childNodes().forEach { walk(it, 0, sb) } }.toString()
        File("build").mkdirs()
        File("build/html-probe-user-fragment.txt").writeText("---- PARSED HTML ----\n$html\n\n---- JSOUP DOM ----\n$dom")
        println(dom)
    }
}
