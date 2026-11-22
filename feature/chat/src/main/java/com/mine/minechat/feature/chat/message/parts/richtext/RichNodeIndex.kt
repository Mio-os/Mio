package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.runtime.compositionLocalOf
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

// 节点内容签名：跨解析产物稳定，流式增量解析不会击穿前序未变块的缓存。
// 公式占位符（\uE000[BI]<idx>\uE001）按实际 LaTeX 源码展开，避免尾部新增公式使前序块签名失效。
private const val MathStart = '\uE000'
private const val MathEnd = '\uE001'
private val SignatureAttrs = arrayOf("href", "src", "alt", "color", "style", "align", "class")

internal fun inlineContentSignature(nodes: List<Node>, formulas: List<String>): String {
    if (nodes.isEmpty()) return ""
    return buildString {
        for (i in nodes.indices) appendNodeSignature(this, nodes[i], formulas)
    }
}

internal fun blockContentSignature(node: Node, formulas: List<String>): String =
    buildString { appendNodeSignature(this, node, formulas) }

private fun appendNodeSignature(out: StringBuilder, node: Node, formulas: List<String>) {
    when (node) {
        is TextNode -> {
            out.append('T')
            appendTextWithFormulas(out, node.wholeText, formulas)
            out.append(';')
        }
        is Element -> {
            val tag = node.tagName()
            out.append('<').append(tag)
            for (attr in SignatureAttrs) {
                val value = node.attr(attr)
                if (value.isNotEmpty()) {
                    out.append(' ').append(attr).append('=')
                    out.appendField(value)
                }
            }
            out.append('>')
            val children = node.childNodes()
            for (i in children.indices) appendNodeSignature(out, children[i], formulas)
            out.append("</").append(tag).append('>')
        }
    }
}

// 字面值按 UTF-16 长度写入；值中的标签、分隔符都只属于该字段。
private fun StringBuilder.appendField(value: String, start: Int = 0, end: Int = value.length) {
    append(end - start).append(':').append(value, start, end)
}

private fun appendTextWithFormulas(out: StringBuilder, text: String, formulas: List<String>) {
    var cursor = 0
    while (cursor < text.length) {
        val start = text.indexOf(MathStart, cursor)
        if (start < 0) break
        val end = text.indexOf(MathEnd, start + 1)
        if (end < start + 3) break
        if (start > cursor) out.appendField(text, cursor, start)
        val kind = text[start + 1]
        val idx = text.substring(start + 2, end).toIntOrNull()
        val formula = if (idx != null) formulas.getOrNull(idx) else null
        if (formula != null) {
            out.append('M').append(kind)
            out.appendField(formula)
        } else {
            out.appendField(text, start, end + 1)
        }
        cursor = end + 1
    }
    if (cursor < text.length) out.appendField(text, cursor, text.length)
}

// 兼容保留：不再作为缓存世代键来源，改为 compositionLocalOf 避免全树强制重组。
internal class RichNodeIndex

internal val LocalRichNodeIndex = compositionLocalOf { RichNodeIndex() }
