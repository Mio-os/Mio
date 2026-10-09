package com.mine.minechat.core.domain.variable

/**
 * 路径规范化（MVU `pathFix`，`update_variables.ts:687-763`）—— 把作者写的路径改写成 lodash 路径。
 *
 * 两趟，顺序与 MVU 一致：
 *  1. **方括号内**：去引号判定 + 数字/字符串键区分
 *     - 纯数字且**无引号** → `[3]`（数组下标）
 *     - 纯数字但**有引号** → `["3"]`（字符串键）
 *     - 含空白 → `["..."]`；否则 → `[裸内容]`（中文键常走这条，lodash 与 [LodashPath] 都按字符串键解释）
 *  2. **点分段里被整体引号包裹的字段**：简单标识符去引号保留点（`foo."武器栏"` → `foo.武器栏`），
 *     含空白或 `.`/`[`/`]` 的改写为 `["..."]`（`foo."a b".c` → `foo["a b"].c`）
 *
 * ⚠ 与 MVU 的差异：MVU 的替换回调直接把内容拼进结果串（`$1` 之类），本端用 Kotlin 的
 * `Regex.replace { }` 手工拼，语义逐条对齐；`[` 不闭合等畸形输入按 MVU 原样（不额外兜底）。
 */
internal object PathFix {

    /** `/\[([^\]]*)\]/g` */
    private val BRACKET = Regex("""\[([^\]]*)]""")

    /** `/(^|\.)(["'])([^"']*)\2(?=\.|\[|$)/g` —— `\2` 是回引用，两处引号必须同类。 */
    private val QUOTED_DOT_SEGMENT = Regex("""(^|\.)(["'])([^"']*)\2(?=\.|\[|$)""")

    private const val ESCAPED_QUOTE = "\\\""

    fun fix(path: String): String {
        if (path.isEmpty()) return path
        val bracketFixed = BRACKET.replace(path) { fixBracket(it.groupValues[1]) }
        return QUOTED_DOT_SEGMENT.replace(bracketFixed) { match ->
            val prefix = match.groupValues[1]
            val name = match.groupValues[3]
            val hasWhitespace = name.any { it.isWhitespace() }
            val hasSpecial = name.any { it == '.' || it == '[' || it == ']' }
            if (!hasWhitespace && !hasSpecial) {
                prefix + name
            } else {
                val escaped = name.replace("\"", ESCAPED_QUOTE)
                if (prefix == ".") "[\"$escaped\"]" else "$prefix[\"$escaped\"]"
            }
        }
    }

    private fun fixBracket(rawInner: String): String {
        var inner = rawInner.trim()
        if (inner.isEmpty()) return "[]"

        var wasQuoted = false
        if (
            inner.length >= 2 &&
            (inner.first() == '"' || inner.first() == '\'') &&
            inner.first() == inner.last()
        ) {
            wasQuoted = true
            inner = inner.substring(1, inner.length - 1)
        }

        val isPureDigits = inner.isNotEmpty() && inner.all { it.isDigit() }
        if (isPureDigits) {
            return if (wasQuoted) "[\"${inner.replace("\"", ESCAPED_QUOTE)}\"]" else "[$inner]"
        }
        return if (inner.any { it.isWhitespace() }) {
            "[\"${inner.replace("\"", ESCAPED_QUOTE)}\"]"
        } else {
            "[$inner]"
        }
    }
}