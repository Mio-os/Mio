package com.mine.minechat.core.memory.store

// 记忆文件 frontmatter 纯函数（content = frontmatter + 正文全文）。
// 最小子集：key: value 单行键值 + aliases 列表；围栏残缺时整段原文算正文（宽容解析不丢数据）。
internal object MemoryFrontmatter {

    private const val FENCE = "---"
    internal const val KEY_DESCRIPTION = "description"
    internal const val KEY_ALIASES = "aliases"
    internal const val KEY_NAME = "name"

    // 全部键值（有序）+ 正文；无合法 frontmatter 时 values 空、body = 原文。
    fun parse(content: String): Parsed {
        val lines = content.split('\n')
        if (lines.isEmpty() || lines[0].trim() != FENCE) return Parsed(emptyMap(), content)
        var end = -1
        for (i in 1 until lines.size) {
            if (lines[i].trim() == FENCE) {
                end = i
                break
            }
        }
        if (end < 0) return Parsed(emptyMap(), content)

        val values = LinkedHashMap<String, String>()
        for (i in 1 until end) {
            val line = lines[i]
            val colon = line.indexOf(':')
            if (colon <= 0) continue // 容错：不匹配的行忽略
            val key = line.substring(0, colon).trim()
            val value = line.substring(colon + 1).trim()
            if (key.isNotEmpty()) values[key] = value
        }
        val body = lines.subList(end + 1, lines.size)
            .joinToString("\n")
            .trim('\n', '\r')
        return Parsed(values, body)
    }

    // 由字段拼装全文：name 恒写，description/aliases 留空不写；extra 携带需保真的其他键。
    fun compose(
        name: String,
        description: String,
        aliases: List<String>,
        body: String,
        extra: Map<String, String> = emptyMap(),
    ): String = buildString {
        appendLine(FENCE)
        appendLine("$KEY_NAME: $name")
        if (description.isNotBlank()) appendLine("$KEY_DESCRIPTION: ${description.singleLine()}")
        if (aliases.isNotEmpty()) appendLine("$KEY_ALIASES: ${aliases.joinToString(", ", "[", "]")}")
        extra.forEach { (key, value) -> appendLine("$key: $value") }
        appendLine(FENCE)
        appendLine()
        append(body)
    }

    // `aliases: [a, b]` 值 → 列表（空/残缺 → 空表）。
    fun parseAliases(value: String): List<String> {
        val inner = value.trim().removePrefix("[").removeSuffix("]").trim()
        if (inner.isEmpty()) return emptyList()
        return inner.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    }

    data class Parsed(val values: Map<String, String>, val body: String)
}

private fun String.singleLine(): String = replace(Regex("\\s+"), " ").trim()
