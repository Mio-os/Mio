package com.mine.mio.core.contentui.render

import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode

// 单条正文块级分段策略（纯函数）：切分单位 = AST 顶层语义块（绝不按字符切，避免撕开代码块/表格/公式），
// 页 = 20 块或 20000 渲染字符取先到者，单块永不跨页。
// 渲染字符 = 块内可见文本长度，空结构块按 StructuralBlockChars 折算占一行预算。
const val BodyPageMaxBlocks = 20

// 一页最多铺多少渲染字符。
const val BodyPageCharBudget = 20_000

// 超过此字符数才启用分段（低于此整条一次铺）。
const val BodyPagingEnableChars = 20_000

// 零文本结构块（图片/空段落/分隔线）的渲染字符折算。
private const val StructuralBlockChars = 80

// 单块渲染字符量（分页预算用）。
internal fun bodyBlockChars(block: DocumentBlock): Int {
    val text = blockVisibleCharCount(block)
    return if (text <= 0) StructuralBlockChars else text
}

private fun blockVisibleCharCount(block: DocumentBlock): Int = when (block) {
    is DocumentBlock.Paragraph -> inlinesVisibleCharCount(block.inlines)
    is DocumentBlock.Heading -> inlinesVisibleCharCount(block.inlines)
    is DocumentBlock.CodeFence -> block.code.length
    is DocumentBlock.MathBlock -> block.latex.length
    is DocumentBlock.Table -> block.rows.sumOf { row -> row.cells.sumOf { inlinesVisibleCharCount(it.inlines) } }
    is DocumentBlock.ListBlock -> block.items.sumOf { item -> item.blocks.sumOf(::blockVisibleCharCount) }
    is DocumentBlock.Blockquote -> block.children.sumOf(::blockVisibleCharCount)
    is DocumentBlock.Details -> inlinesVisibleCharCount(block.summary) + block.children.sumOf(::blockVisibleCharCount)
    is DocumentBlock.StyledContainer -> block.children.sumOf(::blockVisibleCharCount)
    is DocumentBlock.ImageBlock, is DocumentBlock.SvgBlock, is DocumentBlock.ThematicBreak -> 0
}

private fun inlinesVisibleCharCount(inlines: List<InlineNode>): Int {
    var total = 0
    for (node in inlines) {
        total += when (node) {
            is InlineNode.Text -> node.value.length
            is InlineNode.LineBreak -> 1
            is InlineNode.CodeSpan -> node.code.length
            is InlineNode.InlineMath -> node.latex.length
            is InlineNode.InlineImage -> node.alt.length
            is InlineNode.Strong -> inlinesVisibleCharCount(node.children)
            is InlineNode.Emphasis -> inlinesVisibleCharCount(node.children)
            is InlineNode.Strikethrough -> inlinesVisibleCharCount(node.children)
            is InlineNode.Link -> inlinesVisibleCharCount(node.children)
            is InlineNode.StyledSpan -> inlinesVisibleCharCount(node.children)
        }
    }
    return total
}

// 前缀和（长度 = blocks + 1，[0]=0）：一次算好供分页用，避免每帧重复扫描子树。
internal fun bodyPrefixChars(blocks: List<DocumentBlock>): IntArray {
    val prefix = IntArray(blocks.size + 1)
    for (i in blocks.indices) prefix[i + 1] = prefix[i] + bodyBlockChars(blocks[i])
    return prefix
}

// 从 [from] 起一页的末位（不含）：条数或字符预算先到即收；第一块无条件入页（不产生空页）。
fun bodyPageEnd(prefix: IntArray, from: Int): Int {
    val total = prefix.size - 1
    if (from >= total) return total
    var end = from
    while (end < total) {
        if (end > from &&
            (end - from >= BodyPageMaxBlocks || prefix[end + 1] - prefix[from] > BodyPageCharBudget)
        ) break
        end++
    }
    return end
}

// [pages] 页对应的已铺末位（超页数夹到末尾，永不超过总块数）。
fun bodyVisibleEnd(prefix: IntArray, pages: Int): Int {
    val total = prefix.size - 1
    var end = 0
    repeat(pages.coerceAtLeast(1)) {
        if (end < total) end = bodyPageEnd(prefix, end)
    }
    return end
}
