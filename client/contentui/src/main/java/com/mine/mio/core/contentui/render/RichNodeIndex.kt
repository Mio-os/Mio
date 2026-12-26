package com.mine.mio.core.contentui.render

import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.InlineStyleSpec
import com.mine.mio.core.contentui.document.TextAlignKind

// 语义节点内容签名：零大串拷贝的 128 位结构化摘要（32 位十六进制），跨解析产物稳定且支持容器按子摘要 O(children) 组合，
// 消除大代码块/大列表/大表格在流式每帧重复序列化全文字符串导致的 O(N^2) 分配与 GC 抖动。
fun inlineContentSignature(inlines: List<InlineNode>): String {
    if (inlines.isEmpty()) return ""
    val hasher = ContentSignatureHasher()
    hashInlines(hasher, inlines)
    return hasher.finish()
}

fun blockContentSignature(block: DocumentBlock): String = blockContentSignature(block, childSignatures = null)

internal fun blockContentSignature(
    block: DocumentBlock,
    childSignatures: List<String>?,
): String {
    val hasher = ContentSignatureHasher()
    hashBlock(hasher, block, childSignatures)
    return hasher.finish()
}

private fun hashBlock(
    out: ContentSignatureHasher,
    block: DocumentBlock,
    childSignatures: List<String>?,
) {
    when (block) {
        is DocumentBlock.Paragraph -> {
            out.tag(1)
            hashAlignAndStyle(out, block.textAlign, block.style)
            hashInlines(out, block.inlines)
        }
        is DocumentBlock.Heading -> {
            out.tag(2)
            out.intVal(block.level)
            hashAlignAndStyle(out, block.textAlign, block.style)
            hashInlines(out, block.inlines)
        }
        is DocumentBlock.CodeFence -> {
            out.tag(3)
            out.field(block.language)
            out.boolVal(block.closed)
            out.field(block.rawCode)
        }
        is DocumentBlock.ListBlock -> {
            out.tag(4)
            out.boolVal(block.ordered)
            out.intVal(block.startNumber)
            out.boolVal(block.tight)
            out.intVal(block.items.size)
            var childIdx = 0
            for (item in block.items) {
                out.tag(41)
                out.intVal(item.ordinal ?: -1)
                out.intVal(item.blocks.size)
                for (child in item.blocks) {
                    val sig = childSignatures?.getOrNull(childIdx++) ?: blockContentSignature(child, null)
                    out.field(sig)
                }
            }
        }
        is DocumentBlock.Blockquote -> {
            out.tag(5)
            out.intVal(block.children.size)
            for (i in block.children.indices) {
                val sig = childSignatures?.getOrNull(i) ?: blockContentSignature(block.children[i], null)
                out.field(sig)
            }
        }
        is DocumentBlock.Table -> {
            out.tag(6)
            out.intVal(block.alignments.size)
            for (align in block.alignments) out.intVal(align?.ordinal ?: -1)
            out.intVal(block.rows.size)
            for (row in block.rows) {
                out.tag(if (row.isHeader) 61 else 62)
                out.intVal(row.cells.size)
                for (cell in row.cells) {
                    out.intVal(cell.align?.ordinal ?: -1)
                    hashInlines(out, cell.inlines)
                }
            }
        }
        is DocumentBlock.ThematicBreak -> out.tag(7)
        is DocumentBlock.MathBlock -> {
            out.tag(8)
            out.field(block.latex)
        }
        is DocumentBlock.ImageBlock -> {
            out.tag(9)
            out.field(block.src)
            out.field(block.alt)
        }
        is DocumentBlock.SvgBlock -> {
            out.tag(10)
            out.field(block.svgXml)
        }
        is DocumentBlock.Details -> {
            out.tag(11)
            out.boolVal(block.openByDefault)
            hashInlines(out, block.summary)
            out.intVal(block.children.size)
            for (i in block.children.indices) {
                val sig = childSignatures?.getOrNull(i) ?: blockContentSignature(block.children[i], null)
                out.field(sig)
            }
        }
        is DocumentBlock.StyledContainer -> {
            out.tag(12)
            out.field(block.tagName)
            hashAlignAndStyle(out, block.textAlign, block.style)
            out.intVal(block.children.size)
            for (i in block.children.indices) {
                val sig = childSignatures?.getOrNull(i) ?: blockContentSignature(block.children[i], null)
                out.field(sig)
            }
        }
    }
}

private fun hashInlines(out: ContentSignatureHasher, inlines: List<InlineNode>) {
    out.intVal(inlines.size)
    for (node in inlines) {
        when (node) {
            is InlineNode.Text -> {
                out.tag(101)
                out.field(node.value)
            }
            is InlineNode.LineBreak -> {
                out.tag(102)
                out.boolVal(node.hard)
            }
            is InlineNode.Strong -> {
                out.tag(103)
                hashInlines(out, node.children)
            }
            is InlineNode.Emphasis -> {
                out.tag(104)
                hashInlines(out, node.children)
            }
            is InlineNode.Strikethrough -> {
                out.tag(105)
                hashInlines(out, node.children)
            }
            is InlineNode.CodeSpan -> {
                out.tag(106)
                out.field(node.code)
            }
            is InlineNode.Link -> {
                out.tag(107)
                out.field(node.href)
                hashInlines(out, node.children)
            }
            is InlineNode.InlineMath -> {
                out.tag(108)
                out.field(node.latex)
            }
            is InlineNode.InlineImage -> {
                out.tag(109)
                out.field(node.src)
                out.field(node.alt)
            }
            is InlineNode.StyledSpan -> {
                out.tag(110)
                hashStyleSpec(out, node.style)
                hashInlines(out, node.children)
            }
        }
    }
}

private fun hashAlignAndStyle(out: ContentSignatureHasher, align: TextAlignKind?, style: InlineStyleSpec?) {
    out.intVal(align?.ordinal ?: -1)
    if (style != null && !style.isEmpty) {
        out.boolVal(true)
        hashStyleSpec(out, style)
    } else {
        out.boolVal(false)
    }
}

private fun hashStyleSpec(out: ContentSignatureHasher, style: InlineStyleSpec) {
    out.nullableLong(style.colorArgb)
    out.nullableLong(style.backgroundArgb)
    out.nullableBool(style.fontWeightBold)
    out.nullableBool(style.fontStyleItalic)
    out.boolVal(style.underline)
    out.boolVal(style.lineThrough)
    out.nullableInt(style.fontSizeEm?.toRawBits())
    out.nullableInt(style.baselineShift?.ordinal)
    out.boolVal(style.fontFamilyMonospace)
    out.boolVal(style.markHighlight)
}

// 双通道 128 位零分配内容指纹（独立 64 位种子 + 长度帧定界），产 32 字符固定小写十六进制串。
private class ContentSignatureHasher {
    private var h1: Long = -0x340d631b7bdddcdbL
    private var h2: Long = 0x517cc1b727220a95L

    private fun mix(v: Long) {
        var x = v xor (v ushr 33)
        x *= -0xae502812aa7333L
        h1 = (h1 xor x) * 0x100000001b3L
        h1 = (h1 shl 27) or (h1 ushr 37)
        h2 = (h2 xor (v * -0x61c8864680b583ebL)) * 0x9e3779b185ebca87UL.toLong()
        h2 = (h2 shl 31) or (h2 ushr 33)
    }

    fun tag(t: Int) = mix(0x7000_0000_0000_0000L or t.toLong())
    fun intVal(v: Int) = mix(v.toLong())
    fun boolVal(v: Boolean) = mix(if (v) 0x101L else 0x100L)
    fun nullableInt(v: Int?) {
        if (v == null) mix(0x200L) else { mix(0x201L); mix(v.toLong()) }
    }
    fun nullableLong(v: Long?) {
        if (v == null) mix(0x300L) else { mix(0x301L); mix(v) }
    }
    fun nullableBool(v: Boolean?) {
        when (v) {
            null -> mix(0x400L)
            false -> mix(0x401L)
            true -> mix(0x402L)
        }
    }

    fun field(value: String) {
        val len = value.length
        mix(len.toLong())
        var i = 0
        while (i + 3 < len) {
            val packed = (value[i].code.toLong() and 0xFFFFL) or
                ((value[i + 1].code.toLong() and 0xFFFFL) shl 16) or
                ((value[i + 2].code.toLong() and 0xFFFFL) shl 32) or
                ((value[i + 3].code.toLong() and 0xFFFFL) shl 48)
            mix(packed)
            i += 4
        }
        if (i < len) {
            var tail = 0L
            var shift = 0
            while (i < len) {
                tail = tail or ((value[i].code.toLong() and 0xFFFFL) shl shift)
                shift += 16
                i++
            }
            mix(tail xor (shift.toLong() shl 56))
        }
    }

    fun finish(): String {
        mix(h1 xor h2)
        val a = avalanche(h1)
        val b = avalanche(h2 xor a)
        val chars = CharArray(32)
        writeHex64(chars, 0, a)
        writeHex64(chars, 16, b)
        return String(chars)
    }

    private fun avalanche(x: Long): Long {
        var z = x
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return z xor (z ushr 31)
    }

    private fun writeHex64(out: CharArray, offset: Int, value: Long) {
        for (i in 0 until 16) {
            val nibble = ((value ushr ((15 - i) * 4)) and 0xFL).toInt()
            out[offset + i] = HexDigits[nibble]
        }
    }

    private companion object {
        val HexDigits = charArrayOf('0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f')
    }
}
