package com.mine.minechat.feature.chat.message.parts.richtext

import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * 单条正文**块级分段**策略（纯函数，JVM 单测直钉）——治「一条超长消息首帧把几千行一次排完」：
 *
 *  - 切分单位 = **DOM 顶层块**（`MarkdownText` 本来就是 `document.body().childNodes()` 逐块渲染，
 *    边界天然安全）；**绝不按字符切**——那会撕开代码块/表格/公式；
 *  - 页 = **20 块**或 **20000 渲染字符**取先到者；单块永不跨页；
 *  - **只在整条 `content` 超过 [BodyPagingEnableChars] 时才启用**（常态消息零变化、零风险）；
 *  - 末尾续加载行进入视口下方一屏半内自动装下一批（只追加、不重建），与抓包请求体树、
 *    消息分页同一套预取纪律。
 *
 * 「渲染字符」= 该块 `wholeText()` 长度（含代码块/表格文本），空结构块按 [StructuralBlockChars] 计，
 * 使纯图片/空段落这类零文本块也占一个可见行的预算。
 */
internal const val BodyPageMaxBlocks = 20

/** 一页最多铺多少渲染字符。 */
internal const val BodyPageCharBudget = 20_000

/** 超过此字符数才启用分段（低于此走原有「整条一次铺」——常态零变化）。 */
internal const val BodyPagingEnableChars = 20_000

/** 零文本结构块（图片/空段落/分隔线）的渲染字符折算。 */
private const val StructuralBlockChars = 80

/** 单块渲染字符量（分页预算用）。 */
internal fun bodyBlockChars(node: Node): Int {
    val text = when (node) {
        is Element -> node.wholeText().length
        is TextNode -> node.wholeText.length // jsoup：Element 走 wholeText()，TextNode 是属性
        else -> 0
    }
    return if (text <= 0) StructuralBlockChars else text
}

/** 前缀和（长度 = blocks + 1，`[0]=0`）：一次算好供分页用，避免每帧重复 `wholeText()`。 */
internal fun bodyPrefixChars(blocks: List<Node>): IntArray {
    val prefix = IntArray(blocks.size + 1)
    for (i in blocks.indices) prefix[i + 1] = prefix[i] + bodyBlockChars(blocks[i])
    return prefix
}

/**
 * 从 [from] 起一页的末位（不含）。
 * 条数先到或字符预算先到即收；**从 [from] 起的第一块无条件入页**（块不拆、不产生空页）。
 */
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

/** [pages] 页对应的已铺末位（超页数夹到末尾，永不超过总块数）。 */
internal fun bodyVisibleEnd(prefix: IntArray, pages: Int): Int {
    val total = prefix.size - 1
    var end = 0
    repeat(pages.coerceAtLeast(1)) {
        if (end < total) end = bodyPageEnd(prefix, end)
    }
    return end
}
