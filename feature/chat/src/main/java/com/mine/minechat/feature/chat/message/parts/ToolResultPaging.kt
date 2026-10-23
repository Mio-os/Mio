package com.mine.minechat.feature.chat.message.parts

/**
 * 工具结果/参数文本的**分行分段**策略（纯函数，JVM 单测直钉）——与正文的块级分段
 * （[com.mine.minechat.feature.chat.message.parts.richtext.BodyPaging]）同一套纪律：
 *
 *  - 切分单位 = **行**（等宽文本，行边界天然安全且可精确对齐）；
 *  - 页 = **300 行**或 **20000 字符**取先到者；单行永不拆页；
 *  - 只在正文超过 [ToolPagingEnableChars] 时才启用（常态工具结果零变化）。
 *
 * 与正文分段的差别只在"块"与"行"的度量方式：工具结果是纯文本/JSON，没有块结构。
 */
internal const val ToolPageMaxLines = 300

/** 一页最多铺多少字符（超长单行也能被字符闸拦住）。 */
internal const val ToolPageCharBudget = 20_000

/** 超过此字符数才启用分段（低于此整段渲染）。 */
internal const val ToolPagingEnableChars = 20_000

/** 超过此字符数不做 JSON 美化（直接按原文铺，避免大块 parse+重排在后台也无谓地吃掉内存）。 */
internal const val ToolPrettifyMaxChars = 200_000

/**
 * 行起始下标表（长度 = 行数 + 1，末位 = 文本长度）：
 * 一次算好，供分页与切片共用；仅按 `\n` 切（工具结果不涉及 CRLF 语义，`\r` 留在行内不影响切片）。
 */
internal fun toolLineOffsets(text: String): IntArray {
    val offsets = ArrayList<Int>(text.count { it == '\n' } + 2)
    offsets += 0
    for (i in text.indices) if (text[i] == '\n') offsets += i + 1
    if (offsets.last() != text.length) offsets += text.length
    return offsets.toIntArray()
}

/**
 * 从 [fromLine] 起一页的末行（不含）。
 * 行数先到或字符预算先到即收；**第一行无条件入页**（超长单行自成一批，不产生空页）。
 */
internal fun toolPageEnd(offsets: IntArray, fromLine: Int): Int {
    val totalLines = offsets.size - 1
    if (fromLine >= totalLines) return totalLines
    var end = fromLine
    while (end < totalLines) {
        val wouldReach = offsets[end + 1]
        if (end > fromLine &&
            (end - fromLine >= ToolPageMaxLines || wouldReach - offsets[fromLine] > ToolPageCharBudget)
        ) break
        end++
    }
    return end
}

/** [pages] 页对应的已铺末行（超页数夹到末尾，永不超过总行数）。 */
internal fun toolVisibleEnd(offsets: IntArray, pages: Int): Int {
    val totalLines = offsets.size - 1
    var end = 0
    repeat(pages.coerceAtLeast(1)) {
        if (end < totalLines) end = toolPageEnd(offsets, end)
    }
    return end
}
