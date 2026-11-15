package com.mine.minechat.feature.chat.message.parts.richtext

import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

// 单条正文块级分段策略（纯函数）：切分单位 = DOM 顶层块（绝不按字符切，避免撕开代码块/表格/公式），
// 页 = 20 块或 20000 渲染字符取先到者，单块永不跨页；正文很长或顶层块很多时启用。
// 渲染字符 = 块 wholeText() 长度，空结构块按 StructuralBlockChars 折算占一行预算。
internal const val BodyPageMaxBlocks = 20

// 一页最多铺多少渲染字符。
internal const val BodyPageCharBudget = 20_000

// 超过此字符数才启用分段（低于此整条一次铺）。
internal const val BodyPagingEnableChars = 20_000
internal const val BodyPagingEnableBlocks = 40

// 零文本结构块（图片/空段落/分隔线）的渲染字符折算。
private const val StructuralBlockChars = 80

// 单块渲染字符量（分页预算用）。
internal fun bodyBlockChars(node: Node): Int {
    val text = when (node) {
        is Element -> node.wholeText().length
        is TextNode -> node.wholeText.length // jsoup：Element 走 wholeText()，TextNode 是属性
        else -> 0
    }
    return if (text <= 0) StructuralBlockChars else text
}

// 前缀和（长度 = blocks + 1，[0]=0）：一次算好供分页用，避免每帧重复 wholeText()。
internal fun bodyPrefixChars(blocks: List<Node>): IntArray {
    val prefix = IntArray(blocks.size + 1)
    for (i in blocks.indices) prefix[i + 1] = prefix[i] + bodyBlockChars(blocks[i])
    return prefix
}

// 从 [from] 起一页的末位（不含）：条数或字符预算先到即收；第一块无条件入页（不产生空页）。
internal fun bodyPageEnd(prefix: IntArray, from: Int): Int {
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
internal fun bodyVisibleEnd(prefix: IntArray, pages: Int): Int {
    val total = prefix.size - 1
    var end = 0
    repeat(pages.coerceAtLeast(1)) {
        if (end < total) end = bodyPageEnd(prefix, end)
    }
    return end
}
