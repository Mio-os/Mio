package com.mine.minechat.core.domain.prompt.macro.engine

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.floor

// moment().format() 移植（moment 2.x en locale，正则/locale 数据逐字节对照）。
// 逐 token 查表渲染，未实现 token 原样输出；显示字段读 MomentTime.display。
internal object MomentFormat {

    // ST format：空格式 → defaultFormat；expandFormat 后逐 token 拼接。
    fun format(m: MomentTime, inputPattern: String): String {
        val pattern = if (inputPattern.isEmpty()) DEFAULT_FORMAT else inputPattern
        val expanded = expandFormat(pattern)
        val sb = StringBuilder()
        for (match in FORMATTING_TOKENS.findAll(expanded)) {
            val token = match.value
            val rendered = renderToken(m, token)
            sb.append(rendered ?: removeFormattingTokens(token))
        }
        return sb.toString()
    }

    // en locale 数据（moment.js 逐字节）。

    private val MONTHS = listOf(
        "January", "February", "March", "April", "May", "June",
        "July", "August", "September", "October", "November", "December",
    )
    private val MONTHS_SHORT = listOf(
        "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec",
    )
    private val WEEKDAYS = listOf(
        "Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday",
    )
    private val WEEKDAYS_SHORT = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
    private val WEEKDAYS_MIN = listOf("Su", "Mo", "Tu", "We", "Th", "Fr", "Sa")

    private val LONG_DATE_FORMAT = mapOf(
        "LTS" to "h:mm:ss A",
        "LT" to "h:mm A",
        "L" to "MM/DD/YYYY",
        "LL" to "MMMM D, YYYY",
        "LLL" to "MMMM D, YYYY h:mm A",
        "LLLL" to "dddd, MMMM D, YYYY h:mm A",
    )

    // longDateFormat 派生缓存（小写 l 系 → 大写形剥 M/D 派生）。
    private val longDateFormatCache = ConcurrentHashMap<String, String>()

    private fun longDateFormat(key: String): String? {
        LONG_DATE_FORMAT[key]?.let { return it }
        longDateFormatCache[key]?.let { return it }
        val formatUpper = LONG_DATE_FORMAT[key.uppercase()] ?: return null
        val derived = FORMATTING_TOKENS.findAll(formatUpper)
            .map { tok ->
                when (tok.value) {
                    "MMMM", "MM", "DD", "dddd" -> tok.value.substring(1)
                    else -> tok.value
                }
            }
            .joinToString("")
        longDateFormatCache[key] = derived
        return derived
    }

    // 正则（moment.js 逐字节）。

    private val FORMATTING_TOKENS = Regex(
        "(\\[[^\\[]*\\])|(\\\\)?([Hh]mm(ss)?|Mo|MM?M?M?|Do|DDDo|DD?D?D?|ddd?d?|do?|w[o|w]?|" +
            "W[o|W]?|Qo?|N{1,5}|YYYYYY|YYYYY|YYYY|YY|y{2,4}|yo?|gg(ggg?)?|GG(GGG?)?|e|E|a|A|" +
            "hh?|HH?|kk?|mm?|ss?|S{1,9}|x|X|zz?|ZZ?|.)",
    )
    private val LOCAL_FORMATTING_TOKENS = Regex("(\\[[^\\[]*\\])|(\\\\)?(LTS|LT|LL?L?L?|l{1,4})")

    private const val DEFAULT_FORMAT = "YYYY-MM-DDTHH:mm:ssZ"

    // ST expandFormat：至多 6 轮局部格式替换。
    private fun expandFormat(format: String): String {
        var result = format
        var i = 5
        while (i >= 0 && LOCAL_FORMATTING_TOKENS.containsMatchIn(result)) {
            result = LOCAL_FORMATTING_TOKENS.replace(result) { match -> longDateFormat(match.value) ?: match.value }
            i--
        }
        return result
    }

    // ST removeFormattingTokens：`[` 后随字符 → 剥首尾方括号；否则剥除全部反斜杠。
    private fun removeFormattingTokens(input: String): String {
        if (BRACKET_START.containsMatchIn(input)) return BRACKET_EDGES.replace(input, "")
        return input.replace("\\", "")
    }

    private val BRACKET_START = Regex("\\[[\\s\\S]")
    private val BRACKET_EDGES = Regex("^\\[|\\]$")

    // token 渲染（null = 未实现 → 原样输出）。

    private fun renderToken(m: MomentTime, token: String): String? {
        val d = m.display
        val hour = d.hour
        val minute = d.minute
        val second = d.second
        val milli = d.nano / 1_000_000
        val h12 = hour % 12
        val h12v = if (h12 == 0) 12 else h12
        val dow = d.dayOfWeek.value % 7 // java MON=1..SUN=7 → JS day() SUN=0..SAT=6
        return when (token) {
            // 单字 'Y'（moment '.' 通配注册）：y<=9999 → zeroFill(y,4)；否则 '+'+y
            "Y" -> if (d.year <= 9999) zeroFill(d.year.toLong(), 4) else "+" + d.year
            "YYYY" -> zeroFill(d.year.toLong(), 4)
            "YY" -> zeroFill((d.year % 100).toLong(), 2)
            "M" -> d.monthValue.toString()
            "MM" -> zeroFill(d.monthValue.toLong(), 2)
            "MMM" -> MONTHS_SHORT[d.monthValue - 1]
            "MMMM" -> MONTHS[d.monthValue - 1]
            "D" -> d.dayOfMonth.toString()
            "DD" -> zeroFill(d.dayOfMonth.toLong(), 2)
            "Do" -> ordinal(d.dayOfMonth.toLong())
            "d" -> dow.toString()
            "dd" -> WEEKDAYS_MIN[dow]
            "ddd" -> WEEKDAYS_SHORT[dow]
            "dddd" -> WEEKDAYS[dow]
            "H" -> hour.toString()
            "HH" -> zeroFill(hour.toLong(), 2)
            "h" -> h12v.toString()
            "hh" -> zeroFill(h12v.toLong(), 2)
            "m" -> minute.toString()
            "mm" -> zeroFill(minute.toLong(), 2)
            "s" -> second.toString()
            "ss" -> zeroFill(second.toLong(), 2)
            "S" -> (milli / 100).toString()
            "SS" -> zeroFill((milli / 10).toLong(), 2)
            "SSS" -> zeroFill(milli.toLong(), 3)
            "SSSS" -> zeroFill(milli * 10L, 4)
            "SSSSS" -> zeroFill(milli * 100L, 5)
            "SSSSSS" -> zeroFill(milli * 1000L, 6)
            "SSSSSSS" -> zeroFill(milli * 10000L, 7)
            "SSSSSSSS" -> zeroFill(milli * 100000L, 8)
            "SSSSSSSSS" -> zeroFill(milli * 1000000L, 9)
            "A" -> meridiem(hour, isLower = false)
            "a" -> meridiem(hour, isLower = true)
            "Z" -> offsetString(m, ":")
            "ZZ" -> offsetString(m, "")
            "X" -> floor(m.epochMillis.toDouble() / 1000.0).toLong().toString() // Math.floor(valueOf()/1000)
            "x" -> m.epochMillis.toString()
            else -> null
        }
    }

    // ST zeroFill：符号 + 补零 + 绝对值。
    private fun zeroFill(number: Long, targetLength: Int): String {
        val absNumber = abs(number).toString()
        val zerosToFill = maxOf(0, targetLength - absNumber.length)
        val sign = if (number >= 0) "" else "-"
        return sign + "0".repeat(zerosToFill) + absNumber
    }

    // ST en locale ordinal：%100/10==1 → th；%10 → st/nd/rd；余 th。
    private fun ordinal(number: Long): String {
        val b = number % 10
        val output = if ((number % 100) / 10 == 1L) "th" else when (b) {
            1L -> "st"
            2L -> "nd"
            3L -> "rd"
            else -> "th"
        }
        return "$number$output"
    }

    // ST localeMeridiem：hour>11 → PM/pm，否则 AM/am。
    private fun meridiem(hour: Int, isLower: Boolean): String = when {
        hour > 11 && isLower -> "pm"
        hour > 11 -> "PM"
        isLower -> "am"
        else -> "AM"
    }

    // ST offset('Z',':') / offset('ZZ','')：负偏移先取反再拆时/分。
    private fun offsetString(m: MomentTime, separator: String): String {
        var offset = m.offsetMinutes
        var sign = "+"
        if (offset < 0) {
            offset = -offset
            sign = "-"
        }
        return sign + zeroFill((offset / 60).toLong(), 2) + separator + zeroFill((offset % 60).toLong(), 2)
    }
}
