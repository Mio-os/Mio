package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

// 行内段落：DOM 行内节点 → 单个 AnnotatedString；本文件只做分段与分派，文本构建住 MarkdownParagraphText.kt。
// htmlEnabled 时按白名单渲染原生 HTML 行内标签，白名单外剥壳；顶层 img 与其它内容同段时按图切分成段。
@Composable
internal fun Paragraph(
    nodes: List<Node>,
    formulas: List<String>,
    modifier: Modifier = Modifier,
    textAlign: TextAlign? = null,
    htmlEnabled: Boolean = false,
    blur: Boolean = false,
    hazeState: HazeState? = null,
    // HTML 空白语义（#40）：块的首尾空白 trim；flushInline 的 run 已在 HtmlWhitespace.runNodes
    // 处理过 ⇒ 传 false 防双扣。文本折叠发生在 InlineParagraphText（TextNode.text()）。
    trimEdges: Boolean = true,
) {
    val rowNodes = if (trimEdges) HtmlWhitespace.trimEdges(nodes) else nodes

    // 整段 = 单一块公式占位符 → 渲染块公式（居中 + 横向滚动）
    val singleText = rowNodes.singleOrNull() as? TextNode
    if (singleText != null) {
        val blockLatex = blockMathLatex(singleText.text(), formulas)
        if (blockLatex != null) {
            MathBlock(blockLatex, modifier = modifier.fillMaxWidth())
            return
        }
    }

    val segments = rowNodes.splitByImages()
    if (segments.any { it is ParagraphSegment.Img }) {
        // 图文混排分段列：4dp
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            segments.forEach { segment ->
                when (segment) {
                    is ParagraphSegment.Img -> MarkdownImageBlock(segment.src, blur = blur, hazeState = hazeState)
                    is ParagraphSegment.Inline -> InlineParagraphText(segment.nodes, formulas, textAlign, htmlEnabled)
                }
            }
        }
        return
    }
    InlineParagraphText(rowNodes, formulas, textAlign, htmlEnabled, modifier)
}

// 段落切分产物：行内节点组（Inline）或切出单独成块的图片（Img）。
internal sealed interface ParagraphSegment {
    data class Inline(val nodes: List<Node>) : ParagraphSegment
    data class Img(val src: String) : ParagraphSegment
}

// 按顶层 img 把段落子节点切成渲染段：无图返回单一 Inline，空 src 的 img 留在行内组。
internal fun List<Node>.splitByImages(): List<ParagraphSegment> {
    val segments = mutableListOf<ParagraphSegment>()
    val run = mutableListOf<Node>()
    forEach { node ->
        val src = (node as? Element)
            ?.takeIf { it.tagName().lowercase() == "img" }
            ?.attr("src")?.trim().orEmpty()
        if (src.isNotEmpty()) {
            if (run.isNotEmpty()) {
                segments.add(ParagraphSegment.Inline(run.toList()))
                run.clear()
            }
            segments.add(ParagraphSegment.Img(src))
        } else {
            run.add(node)
        }
    }
    if (run.isNotEmpty()) segments.add(ParagraphSegment.Inline(run.toList()))
    return segments
}
