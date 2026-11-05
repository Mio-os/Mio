package com.mine.minechat.core.designsystem.format

// 数字缩写（k / m 单位），UI 层共享格式化：<1000 原样；≥1000 用 k、≥100 万用 m，
// 四舍五入保留一位小数，尾数 .0 省略（如 1200 → "1.2k"）
fun Long.compactNumber(): String = when {
    this >= 1_000_000L -> compact(this, 1_000_000L, "m")
    this >= 1_000L -> compact(this, 1_000L, "k")
    else -> toString()
}

// Int 重载（宽化委托）
fun Int.compactNumber(): String = toLong().compactNumber()

// 四舍五入到一位小数后拼单位；.0 尾数省略
private fun compact(n: Long, divisor: Long, unit: String): String {
    // + divisor/2 = 加半个单位，实现四舍五入；先 ×10 再除，保住那一位小数
    val tenths = (n * 10L + divisor / 2) / divisor
    val whole = tenths / 10
    val frac = (tenths % 10).toInt()
    return if (frac == 0) "${whole}$unit" else "$whole.$frac$unit"
}