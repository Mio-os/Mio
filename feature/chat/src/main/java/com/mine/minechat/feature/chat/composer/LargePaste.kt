package com.mine.minechat.feature.chat.composer

/**
 * 超长粘贴自动转文件（2026-10-23 用户口径）：输入框里**一次性塞进超过 [LargePasteThreshold] 字符**时，
 * 立刻落盘成待发文件附件（与「选文件」同族），输入框只留其余内容；连粘多次 = 多个文件。
 *
 * 判定只认**单次变更的插入段长度**，不看输入框总长——用户先打两行再粘 6 万字，插入段仍是 6 万字。
 */
internal const val LargePasteThreshold = 50_000

/**
 * 计算 [next] 相对 [prev] 的**纯插入段**（前后缀对齐法，插入 = 中间新增的那一段）。
 *
 * @return 插入段区间（含首含尾，可直接 `substring(range.first, range.last + 1)`）；
 *         null = 不是纯插入（等长/缩短/首尾同时改动且无法用一条插入解释）。
 */
internal fun insertedSpan(prev: String, next: String): IntRange? {
    if (next.length <= prev.length) return null
    var prefix = 0
    val maxPrefix = prev.length
    while (prefix < maxPrefix && prev[prefix] == next[prefix]) prefix++
    var suffix = 0
    val maxSuffix = minOf(prev.length - prefix, next.length - prefix)
    while (suffix < maxSuffix &&
        prev[prev.length - 1 - suffix] == next[next.length - 1 - suffix]
    ) {
        suffix++
    }
    val endExclusive = next.length - suffix
    return if (endExclusive > prefix) prefix..(endExclusive - 1) else null
}
