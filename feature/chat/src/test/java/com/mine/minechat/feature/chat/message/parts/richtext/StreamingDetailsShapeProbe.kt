package com.mine.minechat.feature.chat.message.parts.richtext

import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.html.HtmlGenerator
import org.intellij.markdown.parser.MarkdownParser
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.junit.jupiter.api.Test

/**
 * 探针（2026-10-09 details 流式闪烁分析）：模拟 SSE 逐 chunk 增长，对每帧前缀跑
 * 「半标签截断（线上 [holdTrailingHalfTag] 原样复用）→ GFM markdown → jsoup」，
 * 打印块级 DOM 形态的**变迁日志**，专抓「回退型」变迁（已显示内容消失 / 进出折叠卡 /
 * 块类型互换）——这类帧间形状跳变 = 视觉上的一下闪烁。
 *
 * ⚠ 与线上管线的唯一差异： flavour 用裸 GFMFlavourDescriptor（线上带段落内 EOL→br 覆写，
 * 见 MarkdownMath.kt；它只改段内软换行、不改块级结构，对本探针的「details 内外归属」判定无影响），
 * 且跳过 latex 抽取（与 details 结构正交）——因为线上 parseMarkdown 内含 android.util.Log，
 * JVM 单测不 mock（同 MarkdownParseCacheTest 的既有规避惯例）。
 */
class StreamingDetailsShapeProbe {

    private val flavour = GFMFlavourDescriptor(makeHttpsAutoLinks = true, useSafeLinks = true)
    private val parser = MarkdownParser(flavour)

    /** 典型 Izumi 风格回复：details 卡在最顶部 + 卡内正文 + 卡外后续段落 + 第二张卡。 */
    private val fullText = """
<details open>
<summary>角色设定</summary>

- 姓名：泉
- 性格：冷静而毒舌
- 特征：银发赤瞳

正文第一段从这里开始，逐字增长，跨越若干 chunk。

正文第二段，含 **粗体** 与 `行内代码`。

</details>

卡外第一段普通 markdown 文本。

<details>
<summary>第二张卡（默认收起）</summary>

卡二正文。
</details>

收尾段落。
    """.trimIndent()

    private fun parseShape(prefix: String): String {
        val held = holdTrailingHalfTag(prefix)
        val html = HtmlGenerator(held, parser.buildMarkdownTreeFromString(held), flavour).generateHtml()
        return Jsoup.parse(html).body().childNodes().joinToString(" | ") { describe(it) }
    }

    private fun describe(node: Node): String = when (node) {
        is TextNode -> if (node.isBlank) "" else "text(${node.text().trim().take(6)})"
        is Element -> {
            val tag = node.tagName()
            if (tag == "details") {
                val hasSummary = node.children().any { it.tagName() == "summary" }
                val open = node.hasAttr("open")
                val bodyCount = node.childNodes().size - if (hasSummary) 1 else 0
                "details(open=$open,summary=$hasSummary,body=$bodyCount)"
            } else {
                "$tag(${node.text().trim().take(6)})"
            }
        }
        else -> "?"
    }

    @Test
    fun `逐 chunk 流式增长时 details 的 DOM 形态变迁`() {
        var prev = ""
        var i = 0
        val rnd = java.util.Random(42)
        println("=== 形态变迁日志（只打印与上一帧不同的帧；[n] = 已收到的字符数）===")
        while (i < fullText.length) {
            i = (i + 1 + rnd.nextInt(12)).coerceAtMost(fullText.length)
            val shape = parseShape(fullText.substring(0, i))
            if (shape != prev) {
                val regress = shape.length < prev.length - 20
                println("[$i] $shape${if (regress) "   <<< 回退（可见内容变少）" else ""}")
                prev = shape
            }
        }
        println("=== 结束（全长 ${fullText.length}）===")
    }
}
