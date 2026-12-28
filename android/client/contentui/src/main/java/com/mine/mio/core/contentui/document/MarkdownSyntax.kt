package com.mine.mio.core.contentui.document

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

private val BLOCK_PLACEHOLDER_REGEX = Regex("^\\s*B(\\d+)\\s*$")

// GFM flavour + 软换行升格硬换行：段内单个 \n 输出 <br />（对齐 ST breaks:true 语义，覆写 HTML 生成表实现）。
// internal：供单测用线上真 flavour。
val flavour by lazy {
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

val parser by lazy { MarkdownParser(flavour) }

// 流式半标签防闪烁：截掉内容尾部未闭合的标签碎片，本帧不喂解析器，标签补全的下一帧自愈。
// 只认尾部「标签形」碎片（`<` 后接字母/斜杠/感叹号且直到串尾无 `>`），合法尾文本不动。
fun holdTrailingHalfTag(content: String): String {
    val lt = content.lastIndexOf('<')
    if (lt < 0 || content.indexOf('>', lt) >= 0) return content
    val next = content.getOrNull(lt + 1) ?: return content
    val tagStart = next in 'a'..'z' || next in 'A'..'Z' || next == '/' || next == '!'
    return if (tagStart) content.substring(0, lt) else content
}

// 若整段文本是单一「块公式占位符」，返回其 latex；否则 null（交给行内渲染）。
internal fun blockMathLatex(text: String, formulas: List<String>): String? {
    val m = BLOCK_PLACEHOLDER_REGEX.find(text) ?: return null
    return formulas.getOrNull(m.groupValues[1].toInt())
}
