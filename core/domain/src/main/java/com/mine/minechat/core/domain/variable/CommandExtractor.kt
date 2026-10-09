package com.mine.minechat.core.domain.variable

/**
 * 命令提取器：MVU `extractCommands` 的合法命令扫描半边（`update_variables.ts:481-570`）。
 *
 * ## 为什么必须是状态机而不是正则
 * MVU 的源码注释把理由写死了（`update_variables.ts:432-439`）：`/_\.set\(([\s\S]*?)\);/` 这种非贪婪
 * 匹配会在命令值里出现 `);` 时**提前结束**，例如
 * `_.set('path', ["text with _.set('inner',null);//comment"], []);`。
 * ⇒ 本类做的是：**正则只用来定位命令起点**（`_.xxx(`），**结束位置一律靠括号计数**。
 *
 * ## 逐条对齐的规则（每条都有 MVU 行号）
 *  - 扫描目标 = [visible]（把 JSONPatch 块与思考区用等长空格遮蔽后的文本，MVU `legacy_text`）：
 *    防止「补丁里长得像命令的字符串」被当成命令**再执行一遍**；
 *  - 但**定位到起点之后**，配对、切参数、取注释一律读 [original]（MVU 用 `inputText`）——
 *    遮蔽只是等长空格替换，偏移严格对齐，所以两者可以混用；
 *  - 闭括号后**必须紧跟 `;`**，否则该命令无效并跳到闭括号之后（防误吞字符串里的相似结构，`:508-514`）；
 *  - `;` 之后可选的 `//注释` 记为 [VariableCommand.reason]（`:517-524`）；
 *  - 参数个数校验（`:534-548`）：`set`/`assign`/`insert` ≥2、`remove`/`unset`/`delete` ≥1、`add` **=2**；
 *  - 结果按原文出现位置升序（`:566-569`）。
 */
internal object CommandExtractor {

    /** MVU 用 `_\.(set|insert|assign|remove|unset|delete|add)\(` —— 注意**不含 `move`**（那只由 JSONPatch 方言产生）。 */
    private val COMMAND_CALL = Regex("""_\.(set|insert|assign|remove|unset|delete|add)\(""")

    /** `^\s*\/\/(.*)`（JS 的 `.` 不吃换行，Kotlin 默认同样）。 */
    private val TRAILING_COMMENT = Regex("""^\s*//(.*)""")

    /**
     * @param visible 遮蔽掉补丁块与思考区后的文本（与 [original] **等长**）
     * @param original 原文
     */
    fun extract(visible: String, original: String): List<VariableCommand> {
        val found = mutableListOf<Pair<Int, VariableCommand>>()
        var i = 0

        while (i < original.length) {
            val match = COMMAND_CALL.find(visible, i) ?: break
            val start = match.range.first
            // 开括号之后的第一个字符（MVU: openParen = setStart + setMatch[0].length）
            val openParen = match.range.last + 1
            val type = VariableCommandType.of(match.groupValues[1])

            if (type == null) {
                i = openParen
                continue
            }

            val closeParen = findMatchingCloseParen(original, openParen)
            if (closeParen < 0) {
                i = openParen
                continue
            }

            var end = closeParen + 1
            if (end >= original.length || original[end] != ';') {
                i = closeParen + 1
                continue
            }
            end++

            var reason = ""
            TRAILING_COMMENT.find(original.substring(end))?.let { comment ->
                reason = comment.groupValues[1].trim()
                end += comment.value.length
            }

            val args = parseParameters(original.substring(openParen, closeParen))
            if (isValid(type, args)) {
                found += start to VariableCommand(
                    type = type,
                    fullMatch = original.substring(start, end),
                    args = args,
                    reason = reason,
                    sourceIndex = start,
                )
            }
            i = end
        }

        return found.sortedBy { it.first }.map { it.second }
    }

    /** 括号配对（MVU `findMatchingCloseParen`，`:584-620`）：引号内的括号不计，`\'` 之类的转义引号不翻转状态。 */
    private fun findMatchingCloseParen(str: String, startPos: Int): Int {
        var parenCount = 1 // 已经有一个开括号
        var inQuote = false
        var quoteChar = ' '

        for (i in startPos until str.length) {
            val char = str[i]
            val prevChar = if (i > 0) str[i - 1] else ' '

            if ((char == '"' || char == '\'' || char == '`') && prevChar != '\\') {
                if (!inQuote) {
                    inQuote = true
                    quoteChar = char
                } else if (char == quoteChar) {
                    inQuote = false
                }
            }

            if (!inQuote) {
                if (char == '(') {
                    parenCount++
                } else if (char == ')') {
                    parenCount--
                    if (parenCount == 0) return i
                }
            }
        }
        return -1
    }

    /**
     * 参数切分（MVU `parseParameters`，`:624-685`）：**只在四层括号都闭合时**的逗号才是分隔符
     * （引号、圆括号、方括号、花括号各自计数）⇒ `_.set('a', [1,2], {x:1})` 切成 3 段而不是 5 段。
     *
     * 两个易漏口径：逗号处**无条件** push 当前段（可能为空串）；而**最后一段只在非空白时**才 push
     * ⇒ `_.set('a',)` 得到 1 个参数（= 无效命令），不是 2 个。
     */
    fun parseParameters(paramsString: String): List<String> {
        val params = mutableListOf<String>()
        val current = StringBuilder()
        var inQuote = false
        var quoteChar = ' '
        var bracketCount = 0
        var braceCount = 0
        var parenCount = 0

        for (i in paramsString.indices) {
            val char = paramsString[i]

            if ((char == '"' || char == '\'' || char == '`') && (i == 0 || paramsString[i - 1] != '\\')) {
                if (!inQuote) {
                    inQuote = true
                    quoteChar = char
                } else if (char == quoteChar) {
                    inQuote = false
                }
            }

            if (!inQuote) {
                when (char) {
                    '(' -> parenCount++
                    ')' -> parenCount--
                    '[' -> bracketCount++
                    ']' -> bracketCount--
                    '{' -> braceCount++
                    '}' -> braceCount--
                }
            }

            if (char == ',' && !inQuote && parenCount == 0 && bracketCount == 0 && braceCount == 0) {
                params += current.toString().trim()
                current.clear()
                continue
            }

            current.append(char)
        }

        if (current.toString().trim().isNotEmpty()) params += current.toString().trim()
        return params
    }

    private fun isValid(type: VariableCommandType, args: List<String>): Boolean = when (type) {
        VariableCommandType.Set, VariableCommandType.Assign, VariableCommandType.Insert -> args.size >= 2
        VariableCommandType.Remove, VariableCommandType.Unset, VariableCommandType.Delete -> args.size >= 1
        VariableCommandType.Add -> args.size == 2
        VariableCommandType.Move -> args.size >= 2
    }
}