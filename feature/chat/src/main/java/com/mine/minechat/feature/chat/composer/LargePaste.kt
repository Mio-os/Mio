package com.mine.minechat.feature.chat.composer

// 超长粘贴自动转文件：单次变更插入超过此字符数即落盘成待发文件附件，输入框只留其余内容。
internal const val LargePasteThreshold = 50_000

// 计算 next 相对 prev 的纯插入段（前后缀对齐法）；返回含首含尾的插入区间，非纯插入返回 null。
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
