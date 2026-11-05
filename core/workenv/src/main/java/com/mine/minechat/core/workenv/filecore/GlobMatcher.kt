package com.mine.minechat.core.workenv.filecore

// glob → Regex 翻译器（Kotlin 回退引擎用）：支持 **、*、?；花括号展开遇到即抛可读错误。
// 口径与 rg gitignore 对齐：模式不含 / 匹配 basename 任意深度；含 / 匹配完整相对路径。
object GlobMatcher {

    // 模式是否走 basename 匹配（不含未转义 /）
    fun matchesBasename(pattern: String): Boolean = !pattern.contains('/')

    // 按模式口径选出参与匹配的目标串
    fun targetFor(pattern: String, relPath: String): String =
        if (matchesBasename(pattern)) relPath.substringAfterLast('/') else relPath

    // glob → 锚定 Regex；空模式 / 含花括号抛可读异常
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
