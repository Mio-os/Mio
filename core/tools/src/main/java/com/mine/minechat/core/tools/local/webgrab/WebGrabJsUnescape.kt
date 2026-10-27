package com.mine.minechat.core.tools.local.webgrab

/**
 * `evaluateJavascript` 回调的 JSON 字符串字面量解包（纯 Kotlin，零 Android ⇒ JVM 可测）。
 *
 * 为什么必须自己解：WebView 的回执是**JS 字符串的 JSON 字面量**（`"a\nb\u4e2d"`），
 * 直接当文本用会把 `\n` 留成两个字符、把中文留成 `\u4e2d` 六个字符。
 * 逐块解包比整串 `JSONTokener` 便宜（一块 10 万字符，抓一次可能几十块）。
 */
internal object WebGrabJsUnescape {

    /** 解包：非字符串字面量原样返回（`null` / 数字 / 异常回执都能安全通过）。 */
    fun decode(json: String): String {
        if (json.length < 2 || json[0] != '"') return json
        val sb = StringBuilder(json.length)
        var i = 1
        val end = json.length - 1
        while (i < end) {
            val c = json[i]
            if (c == '\\' && i + 1 < end) {
                when (val e = json[i + 1]) {
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'b' -> sb.append('\b')
                    'f' -> sb.append('\u000C')
                    'u' -> {
                        // 不完整的 \u 转义（截断在块边界 / 非法十六进制）保持字面量，
                        // 宁可留下「\u12」也不静默吞字符——吞掉会让正文缺字且无从察觉
                        val hex = if (i + 5 < end) json.substring(i + 2, i + 6) else null
                        val code = hex?.toIntOrNull(16)
                        if (code != null) {
                            sb.append(code.toChar())
                            i += 4
                        } else {
                            sb.append("\\u")
                        }
                    }
                    '"' -> sb.append('"')
                    '\\' -> sb.append('\\')
                    '/' -> sb.append('/')
                    else -> sb.append(e)
                }
                i += 2
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }
}
