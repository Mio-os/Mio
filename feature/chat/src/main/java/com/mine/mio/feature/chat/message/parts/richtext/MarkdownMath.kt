package com.mine.mio.feature.chat.message.parts.richtext


import org.intellij.markdown.IElementType
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.html.GeneratingProvider
import org.intellij.markdown.html.HtmlGenerator
import org.intellij.markdown.parser.LinkMap
import org.intellij.markdown.parser.MarkdownParser
import java.net.URI

// 代码区保护（抽取公式时跳过，避免把代码里的 $ 当公式）：闭合围栏（``` 与 ~~~，与 protectFenceLines 同口径）
// + 流式半围栏（有开无闭护到串尾，闭合帧自愈回闭合分支）+ 行内代码。
private val CODE_REGEX = Regex("```[\\s\\S]*?```|~~~[\\s\\S]*?~~~|```[\\s\\S]*$|~~~[\\s\\S]*$|`[^`\\n]*`")
// 块公式定界符：$$…$$（TeX 原始）与 \[…\]（LaTeX 推荐，跨行）
private val BLOCK_MATH_REGEXES = listOf(
    Regex("\\$\\$([\\s\\S]+?)\\$\\$"),
    Regex("\\\\\\[([\\s\\S]+?)\\\\\\]"),
)
// 行内公式定界符：$…$（TeX 原始，非 $$）与 \(…\)（LaTeX 推荐，单行）。
// $…$ 三条件与 vendored MathParser 语义对齐（2026-11-09 修复，防「$5 到 $10」货币误抽）：
//   开 $ 后非空白（(?=\S)）+ 内容尾非空白（[^$\n]*?[^\s$\n]）+ 闭 $ 后不跟 $ 或数字（(?![\$\d]；
//   $x$2 随之退化为字面文本 = 与解析器语义一致的已接受取舍）。\$ 转义由 escapedDollar 奇偶判定兜
//   （正则不硬塞 lookbehind）；解析器级 MathParser 已自 GFM 解析链摘除（vendored [Mio patch]），
//   本预抽取 = 公式定位唯一路径。
private val INLINE_MATH_REGEXES = listOf(
    Regex("\\$(?!\\$)(?=\\S)([^$\\n]*?[^\\s$\\n])\\$(?![\\$\\d])"),
    Regex("\\\\\\(([^\\n]+?)\\\\\\)"),
)
// 公式占位符： + (B|I) + idx + 
private val BLOCK_PLACEHOLDER_REGEX = Regex("^\\s*B(\\d+)\\s*$")


// GFM flavour + 软换行升格硬换行：段内单个 \n 输出 <br />（对齐 ST breaks:true 语义，覆写 HTML 生成表实现）。
// internal：供单测用线上真 flavour。
internal val flavour by lazy {
    object : GFMFlavourDescriptor(makeHttpsAutoLinks = true, useSafeLinks = true) {
        override fun createHtmlGeneratingProviders(
            linkMap: LinkMap,
            baseURI: URI?,
        ): Map<IElementType, GeneratingProvider> =
            super.createHtmlGeneratingProviders(linkMap, baseURI) +
                mapOf(MarkdownTokenTypes.EOL to BrOnParagraphEolProvider)
    }
}

// 段落内 EOL → <br />（与库内 HARD_LINE_BREAK 生成器同款输出）；顶层块间/代码围栏等其它 EOL 照旧输出 "\n"。
private object BrOnParagraphEolProvider : GeneratingProvider {
    override fun processNode(visitor: HtmlGenerator.HtmlGeneratingVisitor, text: String, node: ASTNode) {
        if (node.parent?.type == MarkdownElementTypes.PARAGRAPH) {
            visitor.consumeHtml("<br />")
        } else {
            visitor.consumeHtml("\n")
        }
    }
}

internal val parser by lazy { MarkdownParser(flavour) }

// 流式半标签防闪烁：截掉内容尾部未闭合的标签碎片，本帧不喂解析器，标签补全的下一帧自愈。
// 只认尾部「标签形」碎片（`<` 后接字母/斜杠/感叹号且直到串尾无 `>`），合法尾文本不动。
internal fun holdTrailingHalfTag(content: String): String {
    val lt = content.lastIndexOf('<')
    if (lt < 0 || content.indexOf('>', lt) >= 0) return content
    val next = content.getOrNull(lt + 1) ?: return content
    val tagStart = next in 'a'..'z' || next in 'A'..'Z' || next == '/' || next == '!'
    return if (tagStart) content.substring(0, lt) else content
}

// 把 $$…$$ / \[…\]（块）与 $…$ / \(…\)（行内）抽成占位符（跳过代码区与 \$ 转义），公式源码按序入 formulas。
// 已知取舍：缩进代码块（4 空格）不设防——CommonMark 缩进代码判定需段落延续跟踪，预抽取层做不全，
// 风险低（模型代码输出走围栏），登记于 MarkdownMathTest。
internal fun extractMath(content: String, formulas: MutableList<String>): String {
    if ('$' !in content && '\\' !in content) return content
    val protected = CODE_REGEX.findAll(content).map { it.range }.toList()
    val hits = buildList<Triple<IntRange, String, Boolean>> {
        fun collectMatches(regex: Regex, block: Boolean) {
            // Each pattern scans the original string from left to right, as do the code ranges.
            var codeIndex = 0
            for (match in regex.findAll(content)) {
                val range = match.range
                while (codeIndex < protected.size && protected[codeIndex].last < range.first) codeIndex++
                if (codeIndex < protected.size && protected[codeIndex].first <= range.last) continue
                if (!delimitersEscaped(content, match)) add(Triple(range, match.groupValues[1], block))
            }
        }
        BLOCK_MATH_REGEXES.forEach { collectMatches(it, block = true) }
        INLINE_MATH_REGEXES.forEach { collectMatches(it, block = false) }
    }.sortedBy { it.first.first }
    if (hits.isEmpty()) return content
    hits.forEach { formulas.add(it.second.trim()) }
    val sb = StringBuilder(content)
    for (i in hits.indices.reversed()) {
        val (range, _, block) = hits[i]
        sb.replace(range.first, range.last + 1, "${if (block) "B" else "I"}$i")
    }
    return sb.toString()
}

// $ 定界符被 \$ 转义（开或闭任一侧前紧跟奇数个反斜杠）= 字面美元，命中作废；偶数个（含零）=
// 转义的反斜杠（\\）+ 真 $，照常抽取。只判定界符本身，公式内文的 \$ 属公式内容不动；
// \(…\) 形态无 $ 不受此判。奇偶在扫描期数，不硬塞 regex lookbehind。
private fun delimitersEscaped(content: String, m: MatchResult): Boolean =
    m.value.startsWith("$") &&
        (escapedDollar(content, m.range.first) || escapedDollar(content, m.range.last))

private fun escapedDollar(content: String, dollarIndex: Int): Boolean {
    var i = dollarIndex - 1
    var count = 0
    while (i >= 0 && content[i] == '\\') {
        count++
        i--
    }
    return count % 2 == 1
}

// 若整段文本是单一「块公式占位符」，返回其 latex；否则 null（交给行内渲染）。
internal fun blockMathLatex(text: String, formulas: List<String>): String? {
    val m = BLOCK_PLACEHOLDER_REGEX.find(text) ?: return null
    return formulas.getOrNull(m.groupValues[1].toInt())
}
