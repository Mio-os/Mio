package com.mine.minechat.core.tools.local.webgrab

// evaluateJavascript 回执的 JSON 字符串字面量解包：把 `\n`/`\u4e2d` 还原成真实字符。
internal object WebGrabJsUnescape {

    // 解包：非字符串字面量原样返回（null / 数字 / 异常回执都能安全通过）。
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
                        // 不完整的 \u 转义保持字面量，不静默吞字符（吞掉会让正文缺字且无从察觉）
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
