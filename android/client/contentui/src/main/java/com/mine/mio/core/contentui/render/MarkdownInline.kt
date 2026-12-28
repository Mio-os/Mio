package com.mine.mio.core.contentui.render

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import com.mine.mio.core.contentui.document.InlineNode
import dev.chrisbanes.haze.HazeState
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioSpacing

// 行内段落：AST InlineNode → 单个 AnnotatedString；顶层 InlineImage 与其它内容同段时按图切分成段。
@Composable
internal fun InlineParagraphBlock(
    nodes: List<InlineNode>,
    modifier: Modifier = Modifier,
    textAlign: TextAlign? = null,
    htmlEnabled: Boolean = false,
    hazeState: HazeState? = null,
) {
    if (nodes.isEmpty()) return
    if (nodes.none { it is InlineNode.InlineImage }) {
        InlineParagraphText(nodes, textAlign, htmlEnabled, modifier)
        return
    }
    val segments = nodes.splitByImages()
    if (segments.any { it is ParagraphSegment.Img }) {
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs)) {
            var inlineOrdinal = 0
            var imageOrdinal = 0
            segments.forEach { segment ->
                val segKey = when (segment) {
                    is ParagraphSegment.Img -> "img:${imageOrdinal++}:${segment.src}"
                    is ParagraphSegment.Inline -> "inline:${inlineOrdinal++}"
                }
                androidx.compose.runtime.key(segKey) {
                    when (segment) {
                        is ParagraphSegment.Img -> LocalContentComponents.current.Image(segment.src, hazeState)
                        is ParagraphSegment.Inline -> InlineParagraphText(segment.nodes, textAlign, htmlEnabled)
                    }
                }
            }
        }
        return
    }
    InlineParagraphText(nodes, textAlign, htmlEnabled, modifier)
}

// 段落切分产物：行内节点组（Inline）或切出单独成块的图片（Img）。
internal sealed interface ParagraphSegment {
    data class Inline(val nodes: List<InlineNode>) : ParagraphSegment
    data class Img(val src: String) : ParagraphSegment
}

// 按顶层 InlineImage 把段落子节点切成渲染段：无图返回单一 Inline，空 src 的图留在行内组。
internal fun List<InlineNode>.splitByImages(): List<ParagraphSegment> {
    val segments = mutableListOf<ParagraphSegment>()
    val run = mutableListOf<InlineNode>()
    forEach { node ->
        val src = (node as? InlineNode.InlineImage)?.src?.trim().orEmpty()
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
