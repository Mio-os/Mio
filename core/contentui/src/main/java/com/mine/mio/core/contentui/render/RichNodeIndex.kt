package com.mine.mio.core.contentui.render

import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.InlineStyleSpec
import com.mine.mio.core.contentui.document.TextAlignKind

// 语义节点内容签名：跨解析产物稳定，流式增量解析不会击穿前序未变块的组合/段落缓存。
// 忽略 blockId / revision / 源码偏移 / 派生公式序号等易变元信息，按真实可见结构与 LaTeX 源码判等。
fun inlineContentSignature(inlines: List<InlineNode>): String {
    if (inlines.isEmpty()) return ""
    return buildString { appendInlinesSignature(this, inlines) }
}

fun blockContentSignature(block: DocumentBlock): String =
    buildString { appendBlockSignature(this, block) }

private fun appendBlockSignature(out: StringBuilder, block: DocumentBlock) {
    when (block) {
        is DocumentBlock.Paragraph -> {
            out.append("P(")
            appendAlignAndStyle(out, block.textAlign, block.style)
            appendInlinesSignature(out, block.inlines)
            out.append(')')
        }
        is DocumentBlock.Heading -> {
            out.append('H').append(block.level).append('(')
            appendAlignAndStyle(out, block.textAlign, block.style)
            appendInlinesSignature(out, block.inlines)
            out.append(')')
        }
        is DocumentBlock.CodeFence -> {
            out.append("C(")
            out.appendField(block.language)
            out.append(if (block.closed) '1' else '0')
            out.appendField(block.rawCode)
            out.append(')')
        }
        is DocumentBlock.ListBlock -> {
            out.append(if (block.ordered) "OL" else "UL")
            out.append(block.startNumber).append(if (block.tight) 'T' else 'L').append('[')
            for (item in block.items) {
                out.append("LI(").append(item.ordinal ?: -1).append(':')
                for (child in item.blocks) appendBlockSignature(out, child)
                out.append(')')
            }
            out.append(']')
        }
        is DocumentBlock.Blockquote -> {
            out.append("BQ[")
            for (child in block.children) appendBlockSignature(out, child)
            out.append(']')
        }
        is DocumentBlock.Table -> {
            out.append("TB[")
            for (align in block.alignments) out.append(align?.ordinal ?: -1).append(',')
            for (row in block.rows) {
                out.append(if (row.isHeader) "HR(" else "TR(")
                for (cell in row.cells) {
                    out.append(cell.align?.ordinal ?: -1).append(':')
                    appendInlinesSignature(out, cell.inlines)
                    out.append('|')
                }
                out.append(')')
            }
            out.append(']')
        }
        is DocumentBlock.ThematicBreak -> out.append("HR;")
        is DocumentBlock.MathBlock -> {
            out.append("MB(")
            out.appendField(block.latex)
            out.append(')')
        }
        is DocumentBlock.ImageBlock -> {
            out.append("IMG(")
            out.appendField(block.src)
            out.appendField(block.alt)
            out.append(')')
        }
        is DocumentBlock.SvgBlock -> {
            out.append("SVG(")
            out.appendField(block.svgXml)
            out.append(')')
        }
        is DocumentBlock.Details -> {
            out.append("DT(").append(if (block.openByDefault) '1' else '0').append(':')
            appendInlinesSignature(out, block.summary)
            out.append('|')
            for (child in block.children) appendBlockSignature(out, child)
            out.append(')')
        }
        is DocumentBlock.StyledContainer -> {
            out.append("SC(")
            out.appendField(block.tagName)
            appendAlignAndStyle(out, block.textAlign, block.style)
            for (child in block.children) appendBlockSignature(out, child)
            out.append(')')
        }
    }
}

private fun appendInlinesSignature(out: StringBuilder, inlines: List<InlineNode>) {
    for (node in inlines) {
        when (node) {
            is InlineNode.Text -> {
                out.append('T')
                out.appendField(node.value)
                out.append(';')
            }
            is InlineNode.LineBreak -> out.append(if (node.hard) "BR1;" else "BR0;")
            is InlineNode.Strong -> {
                out.append("B(")
                appendInlinesSignature(out, node.children)
                out.append(')')
            }
            is InlineNode.Emphasis -> {
                out.append("I(")
                appendInlinesSignature(out, node.children)
                out.append(')')
            }
            is InlineNode.Strikethrough -> {
                out.append("S(")
                appendInlinesSignature(out, node.children)
                out.append(')')
            }
            is InlineNode.CodeSpan -> {
                out.append("CS")
                out.appendField(node.code)
                out.append(';')
            }
            is InlineNode.Link -> {
                out.append("A(")
                out.appendField(node.href)
                appendInlinesSignature(out, node.children)
                out.append(')')
            }
            is InlineNode.InlineMath -> {
                out.append("MI")
                out.appendField(node.latex)
                out.append(';')
            }
            is InlineNode.InlineImage -> {
                out.append("II(")
                out.appendField(node.src)
                out.appendField(node.alt)
                out.append(')')
            }
            is InlineNode.StyledSpan -> {
                out.append("SP(")
                appendStyleSpec(out, node.style)
                appendInlinesSignature(out, node.children)
                out.append(')')
            }
        }
    }
}

private fun appendAlignAndStyle(out: StringBuilder, align: TextAlignKind?, style: InlineStyleSpec?) {
    if (align != null) out.append("al=").append(align.ordinal).append(';')
    if (style != null && !style.isEmpty) appendStyleSpec(out, style)
}

private fun appendStyleSpec(out: StringBuilder, style: InlineStyleSpec) {
    out.append(style.colorArgb).append(',')
        .append(style.backgroundArgb).append(',')
        .append(style.fontWeightBold).append(',')
        .append(style.fontStyleItalic).append(',')
        .append(style.underline).append(',')
        .append(style.lineThrough).append(',')
        .append(style.fontSizeEm).append(',')
        .append(style.baselineShift?.ordinal).append(',')
        .append(style.fontFamilyMonospace).append(',')
        .append(style.markHighlight).append(';')
}

// 字面值按 UTF-16 长度写入；值中的标签、分隔符都只属于该字段。
private fun StringBuilder.appendField(value: String) {
    append(value.length).append(':').append(value)
}
