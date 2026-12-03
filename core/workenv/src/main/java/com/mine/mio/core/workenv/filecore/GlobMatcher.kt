package com.mine.mio.core.workenv.filecore

// glob → Regex 翻译器（Kotlin 回退引擎用）：支持 **、*、? 与 {a,b} 花括号多选；
// 口径与 rg gitignore 对齐：模式不含 / 匹配 basename 任意深度；含 / 匹配完整相对路径。
object GlobMatcher {

    // 模式是否走 basename 匹配（不含未转义 /）
    fun matchesBasename(pattern: String): Boolean = !pattern.contains('/')

    // 按模式口径选出参与匹配的目标串
    fun targetFor(pattern: String, relPath: String): String =
        if (matchesBasename(pattern)) relPath.substringAfterLast('/') else relPath

    // glob → 锚定 Regex；空模式 / 未闭合花括号抛可读异常
    fun toRegex(pattern: String): Regex {
        if (pattern.isBlank()) throw WorkEnvFileException("glob 模式不能为空")
        val regexBody = translate(pattern)
        return Regex("^$regexBody$")
    }

    private fun translate(pattern: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < pattern.length) {
            when (val c = pattern[i]) {
                '*' -> {
                    var stars = 0
                    while (i < pattern.length && pattern[i] == '*') { stars++; i++ }
                    if (stars >= 2) {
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
                '{' -> {
                    val closeIdx = findMatchingBrace(pattern, i)
                    if (closeIdx < 0) throw WorkEnvFileException("glob 花括号未闭合: $pattern")
                    val inner = pattern.substring(i + 1, closeIdx)
                    val alts = splitTopLevelCommas(inner)
                    if (alts.isEmpty() || alts.any { it.isEmpty() }) {
                        throw WorkEnvFileException("glob 花括号分支不能为空: $pattern")
                    }
                    sb.append("(?:")
                    alts.forEachIndexed { idx, alt ->
                        if (idx > 0) sb.append('|')
                        sb.append(translate(alt))
                    }
                    sb.append(')')
                    i = closeIdx + 1
                }
                '}' -> throw WorkEnvFileException("glob 存在多余的闭合花括号: $pattern")
                else -> { sb.append(Regex.escape(c.toString())); i++ }
            }
        }
        return sb.toString()
    }

    private fun findMatchingBrace(pattern: String, openIdx: Int): Int {
        var depth = 0
        for (i in openIdx until pattern.length) {
            when (pattern[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return -1
    }

    private fun splitTopLevelCommas(inner: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var depth = 0
        for (ch in inner) {
            when (ch) {
                '{' -> { depth++; cur.append(ch) }
                '}' -> { depth--; cur.append(ch) }
                ',' -> if (depth == 0) {
                    out += cur.toString()
                    cur.clear()
                } else {
                    cur.append(ch)
                }
                else -> cur.append(ch)
            }
        }
        out += cur.toString()
        return out
    }
}
