package com.mine.minechat.core.workenv.filecore

/**
 * glob → Regex 翻译器（Kotlin 回退引擎用；ripgrep 在场时 glob 原样交给 rg 的 gitignore 语义）。
 *
 * 支持：`**`（跨 `/` 任意深度）、`*`（段内任意）、`?`（段内单字符）。
 * **不支持** `{a,b}` 花括号展开——遇到即抛可读错误（rg 在场时用户可用 rg 语义，回退时明确拒绝，不静默错配）。
 *
 * 匹配目标口径（与 rg 的 gitignore 语义对齐）：
 * - 模式**不含** `/` → 匹配相对路径的**文件名**（basename），任意深度命中（`*.kt` ≡ 所有层的 .kt）；
 * - 模式**含** `/` → 匹配完整相对路径（`src/` 加双星只命中 src 下；KDoc 里不写连体形式——`/` 紧跟 `*` 会开嵌套块注释吞掉整个文件）。
 * [targetFor] 按此口径选出应参与匹配的那一段字符串。
 */
object GlobMatcher {

    /** 模式是否走 basename 匹配（不含未转义 `/`）。 */
    fun matchesBasename(pattern: String): Boolean = !pattern.contains('/')

    /** 按模式口径选出参与匹配的目标串。 */
    fun targetFor(pattern: String, relPath: String): String =
        if (matchesBasename(pattern)) relPath.substringAfterLast('/') else relPath

    /** glob → 锚定 Regex；空模式 / 含 `{`/`}` 抛 [WorkEnvFileException]。 */
    fun toRegex(pattern: String): Regex {
        if (pattern.isBlank()) throw WorkEnvFileException("glob 模式不能为空")
        if (pattern.contains('{') || pattern.contains('}')) {
            throw WorkEnvFileException("glob 暂不支持花括号展开 {a,b}：请拆成多次搜索")
        }
        val sb = StringBuilder()
        var i = 0
        while (i < pattern.length) {
            when (val c = pattern[i]) {
                '*' -> {
                    var stars = 0
                    while (i < pattern.length && pattern[i] == '*') { stars++; i++ }
                    if (stars >= 2) {
                        // `**/` = 任意深度（含零层）；裸 `**` = 任意字符跨段
                        if (i < pattern.length && pattern[i] == '/') {
                            sb.append("(?:.*/)?")
                            i++
                        } else {
                            sb.append(".*")
                        }
                    } else {
                        sb.append("[^/]*")
                    }
                }
                '?' -> { sb.append("[^/]"); i++ }
                else -> { sb.append(Regex.escape(c.toString())); i++ }
            }
        }
        return Regex("^$sb$")
    }
}
