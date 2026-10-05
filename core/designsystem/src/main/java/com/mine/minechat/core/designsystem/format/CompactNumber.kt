package com.mine.minechat.core.designsystem.format

/**
 * 数字缩写（k / m 单位），UI 层共享格式化。
 *
 * 2026-09-22 自 `feature/chat/message/MessageStatsLine.kt` 上提：主页统计面板成为**第二个消费方**
 * （今日/累计 token、消息数），触发 `design/claude/ui-rules.md` §1 两次法则 ⇒ 上提为单一权威实现，
 * 避免同一条缩写规则两处维护后漂移。
 *
 * 规则：<1000 原样；≥1000 用 k、≥100 万用 m，四舍五入保留一位小数，尾数 `.0` 省略。
 * 例：`1000 → "1k"`、`1200 → "1.2k"`、`1035 → "1k"`、`1096 → "1.1k"`、`1000000 → "1m"`。
 * 负数与非十进制单位不入本函数语义（调用方均为计数/用量，恒非负）。
 */
fun Long.compactNumber(): String = when {
    this >= 1_000_000L -> compact(this, 1_000_000L, "m")
    this >= 1_000L -> compact(this, 1_000L, "k")
    else -> toString()
}

/** [Int] 重载（宽化委托）：调用方持有 Int 的计数/用量时免去显式 `toLong()`。 */
fun Int.compactNumber(): String = toLong().compactNumber()

/** 四舍五入到一位小数后拼单位；`.0` 尾数省略。[divisor] 为 1000 / 1000000。 */
private fun compact(n: Long, divisor: Long, unit: String): String {
    // + divisor/2 = 加半个单位，实现四舍五入；先 ×10 再除，保住那一位小数
    val tenths = (n * 10L + divisor / 2) / divisor
    val whole = tenths / 10
    val frac = (tenths % 10).toInt()
    return if (frac == 0) "${whole}$unit" else "$whole.$frac$unit"
}