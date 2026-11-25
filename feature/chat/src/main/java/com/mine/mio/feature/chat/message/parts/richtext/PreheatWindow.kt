package com.mine.mio.feature.chat.message.parts.richtext

// 视口窗跨度与上方余量：供 RichContentPreheat 与 PreparedChatContent 共用窗口优先顺序。
private const val VISIBLE_SPAN = 8
private const val HEADROOM = 2

// 预热顺序：anchor 无效（null/负数〔含 Bottom 哨兵 -1〕/越界）⇒ 整窗新者先行；有效 ⇒ 视口窗优先，其余新者先行。
internal fun preheatIndices(size: Int, anchor: Int?): List<Int> {
    if (size <= 0) return emptyList()
    if (anchor == null || anchor < 0 || anchor >= size) return (size - 1 downTo 0).toList()
    val bottom = (anchor + VISIBLE_SPAN).coerceAtMost(size - 1)
    val top = (anchor - HEADROOM).coerceAtLeast(0)
    return (bottom downTo top).toList() + (size - 1 downTo 0).filter { it < top || it > bottom }
}

// 首帧覆盖窗：有效锚 ⇒ 视口窗；无效锚（含 Bottom 哨兵）⇒ 链尾一窗（初始视口在链尾）。
internal fun preheatWindowIndices(size: Int, anchor: Int?): List<Int> {
    if (size <= 0) return emptyList()
    if (anchor == null || anchor < 0 || anchor >= size) {
        val top = (size - VISIBLE_SPAN - HEADROOM).coerceAtLeast(0)
        return (size - 1 downTo top).toList()
    }
    val bottom = (anchor + VISIBLE_SPAN).coerceAtMost(size - 1)
    val top = (anchor - HEADROOM).coerceAtLeast(0)
    return (bottom downTo top).toList()
}
