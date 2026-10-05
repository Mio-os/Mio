package com.mine.minechat.core.domain.prompt.macro

import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale

/**
 * `{{datetimeformat::格式}}` 的 strftime 格式渲染（对照 Python `now.strftime(fmt)`）。
 *
 * 支持的转换码按 CPython C-locale 语义实现；未识别的 `%x` 原样保留（含 `%`），
 * 与 Python 在多数平台上的行为一致。星期/月份名固定英文（Python C-locale 输出英文，
 * 不能跟设备 Locale 走）。
 */
internal object Strftime {

    fun format(now: ZonedDateTime, pattern: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < pattern.length) {
            val ch = pattern[i]
            if (ch == '%' && i + 1 < pattern.length) {
                val rep = token(now, pattern[i + 1])
                if (rep != null) {
                    sb.append(rep)
                    i += 2
                    continue
                }
            }
            sb.append(ch)
            i++
        }
        return sb.toString()
    }

    /** 单个转换码 → 文本；null = 未识别（调用方原样保留 `%x`）。 */
    private fun token(now: ZonedDateTime, t: Char): String? = when (t) {
        'Y' -> pad(now.year, 4)
        'y' -> pad(now.year % 100, 2)
        'm' -> pad(now.monthValue, 2)
        'd' -> pad(now.dayOfMonth, 2)
        'e' -> now.dayOfMonth.toString()
        'H' -> pad(now.hour, 2)
        'M' -> pad(now.minute, 2)
        'S' -> pad(now.second, 2)
        'I' -> pad((now.hour + 11) % 12 + 1, 2)
        'p' -> if (now.hour < 12) "AM" else "PM"
        'j' -> pad(now.dayOfYear, 3)
        'f' -> pad(now.nano / 1000, 6)
        'A' -> now.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
        'a' -> now.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
        'B' -> now.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
        'b' -> now.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
        'z' -> now.offset.id.replace(":", "")
        '%' -> "%"
        else -> null
    }

    private fun pad(value: Int, width: Int): String = value.toString().padStart(width, '0')
}
