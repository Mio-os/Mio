package com.mine.mio.core.skill

import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor

// SKILL.md frontmatter 解析与模板（Agent Skills 开放标准的宽容子集）：
// 必填 name + description，支持标准 YAML 多行标量（| / > / 折行 / 引号）与 allowed-tools（列表/空格/逗号形态）；
// 未知字段一律忽略；结构不符 / 缺必填 = 整条丢弃（null），绝不静默放行半残技能。
object SkillFrontmatter {

    const val FILE_NAME = "SKILL.md"
    const val DESCRIPTION_MAX_CHARS = 1024
    private const val MAX_FRONTMATTER_CHARS = 32_768

    data class Parsed(
        val name: String,
        val description: String,
        // 闭合 --- 之后的正文（trim）
        val body: String,
        // 技能声明的允许/建议工具清单（原始条目，保序去重，例如 "workenv_read" 或 "Bash(git:*)"）
        val allowedTools: List<String> = emptyList(),
    )

    // 解析：首行必须恰为 ---（容 \r），到下一条 --- 闭合；闭合后为正文
    fun parse(text: String): Parsed? {
        val lines = text.split("\n")
        if (lines.isEmpty() || lines.first().trimEnd('\r') != "---") return null
        val closeIndex = lines.indexOfFirst { it.trimEnd('\r') == "---" && it !== lines.first() }
        if (closeIndex <= 0) return null
        val headerLines = lines.subList(1, closeIndex).map { it.trimEnd('\r') }
        val headerText = headerLines.joinToString("\n")
        if (headerText.length > MAX_FRONTMATTER_CHARS) return null

        val fields = parseYamlMap(headerText) ?: parseTolerantLines(headerLines)
        val n = fields.name?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val d = fields.description?.trim()?.takeIf { it.isNotEmpty() }?.take(DESCRIPTION_MAX_CHARS) ?: return null
        val body = lines.drop(closeIndex + 1).joinToString("\n").trim()
        return Parsed(n, d, body, fields.allowedTools)
    }

    // 抽出 allowed-tools 条目的基础工具名：如 "workenv_shell(git:*)" → "workenv_shell"
    fun toolNameOf(spec: String): String {
        val trimmed = spec.trim()
        val paren = trimmed.indexOf('(')
        return (if (paren > 0) trimmed.substring(0, paren) else trimmed).trim()
    }

    // 新建模板：frontmatter + 引导正文（用户创建后可自由编辑）
    fun template(name: String, description: String): String = buildString {
        appendLine("---")
        appendLine("name: $name")
        appendLine("description: $description")
        appendLine("---")
        appendLine()
        appendLine("<!-- 在这里写技能指令：什么时候用、怎么做、注意事项。 -->")
        appendLine("<!-- 附属资料放 references/，可运行脚本放 scripts/，模板数据放 assets/。 -->")
    }

    // 编目摘要行（skill_list 输出 + 未来 L1 目录注入共用形态）
    fun catalogLine(name: String, description: String): String = "$name：$description"

    private data class RawFields(
        val name: String?,
        val description: String?,
        val allowedTools: List<String>,
    )

    private fun parseYamlMap(header: String): RawFields? {
        val loaded = runCatching {
            val options = LoaderOptions().apply {
                isAllowDuplicateKeys = true
                maxAliasesForCollections = 20
                nestingDepthLimit = 10
                codePointLimit = MAX_FRONTMATTER_CHARS
            }
            Yaml(SafeConstructor(options)).load<Any?>(header)
        }.getOrNull() as? Map<*, *> ?: return null
        val name = scalarString(loaded["name"])
        val description = scalarString(loaded["description"])
        val rawTools = loaded["allowed-tools"] ?: loaded["allowed_tools"]
        return RawFields(name, description, extractAllowedTools(rawTools))
    }

    // 非严格 YAML 回退（如中文 description 内含未加引号的 ": "）：仍支持多行缩进块与 allowed-tools 块列表
    private fun parseTolerantLines(lines: List<String>): RawFields {
        var name: String? = null
        var description: String? = null
        val tools = mutableListOf<String>()
        var i = 0
        while (i < lines.size) {
            val raw = lines[i]
            if (raw.isBlank() || raw.trimStart().startsWith("#")) {
                i++
                continue
            }
            val colon = raw.indexOf(':')
            if (colon <= 0 || raw.first().isWhitespace()) {
                i++
                continue
            }
            val key = raw.substring(0, colon).trim()
            val rest = raw.substring(colon + 1).trim()
            if (key == "allowed-tools" || key == "allowed_tools") {
                if (rest.isNotEmpty()) {
                    tools += splitToolTokens(stripBrackets(rest))
                    i++
                } else {
                    i++
                    while (i < lines.size && (lines[i].isBlank() || lines[i].first().isWhitespace())) {
                        val trimmed = lines[i].trim()
                        if (trimmed.startsWith("-")) {
                            val item = unquote(trimmed.removePrefix("-").trim())
                            if (item.isNotEmpty()) tools += item
                        }
                        i++
                    }
                }
                continue
            }
            val value = if (isBlockIndicator(rest) || rest.isEmpty()) {
                val folded = rest.startsWith(">")
                val block = mutableListOf<String>()
                i++
                while (i < lines.size && (lines[i].isBlank() || lines[i].first().isWhitespace())) {
                    block += lines[i]
                    i++
                }
                joinBlockLines(block, folded)
            } else {
                val continuation = mutableListOf(unquote(rest))
                i++
                while (i < lines.size && lines[i].isNotEmpty() && lines[i].first().isWhitespace()) {
                    continuation += lines[i].trim()
                    i++
                }
                continuation.joinToString(" ")
            }
            when (key) {
                "name" -> name = value.takeIf { it.isNotEmpty() }
                "description" -> description = value.takeIf { it.isNotEmpty() }
            }
        }
        return RawFields(name, description, tools.map(String::trim).filter(String::isNotEmpty).distinct())
    }

    private fun scalarString(value: Any?): String? = when (value) {
        null -> null
        is String -> value
        is Number, is Boolean -> value.toString()
        else -> null
    }

    private fun extractAllowedTools(raw: Any?): List<String> = when (raw) {
        null -> emptyList()
        is String -> splitToolTokens(raw)
        is Iterable<*> -> raw.mapNotNull { scalarString(it) }.flatMap(::splitToolTokens)
        else -> emptyList()
    }.map(String::trim).filter(String::isNotEmpty).distinct()

    // 括号感知拆分：支持空格 / 逗号分隔，同时保留 "Bash(git diff:*)" 括号内的空格
    private fun splitToolTokens(raw: String): List<String> {
        val out = mutableListOf<String>()
        val buf = StringBuilder()
        var depth = 0
        for (ch in raw) {
            when {
                ch == '(' -> { depth++; buf.append(ch) }
                ch == ')' -> { if (depth > 0) depth--; buf.append(ch) }
                depth == 0 && (ch == ',' || ch.isWhitespace()) -> {
                    val item = unquote(buf.toString().trim())
                    if (item.isNotEmpty()) out += item
                    buf.setLength(0)
                }
                else -> buf.append(ch)
            }
        }
        val tail = unquote(buf.toString().trim())
        if (tail.isNotEmpty()) out += tail
        return out
    }

    private fun isBlockIndicator(s: String): Boolean =
        s == "|" || s == "|-" || s == "|+" || s == ">" || s == ">-" || s == ">+"

    private fun joinBlockLines(lines: List<String>, folded: Boolean): String {
        val minIndent = lines.filter { it.isNotBlank() }.minOfOrNull { it.takeWhile(Char::isWhitespace).length } ?: 0
        val stripped = lines.map { if (it.length >= minIndent) it.substring(minIndent) else "" }
        if (!folded) return stripped.joinToString("\n").trim()
        val sb = StringBuilder()
        for (line in stripped) {
            if (line.isBlank()) {
                if (sb.isNotEmpty() && !sb.endsWith("\n")) sb.append('\n')
            } else {
                if (sb.isNotEmpty() && !sb.endsWith("\n")) sb.append(' ')
                sb.append(line.trim())
            }
        }
        return sb.toString().trim()
    }

    private fun stripBrackets(s: String): String =
        if (s.startsWith("[") && s.endsWith("]") && s.length >= 2) s.substring(1, s.length - 1) else s

    private fun unquote(s: String): String =
        if (s.length >= 2 && ((s.startsWith("\"") && s.endsWith("\"")) || (s.startsWith("'") && s.endsWith("'")))) {
            s.substring(1, s.length - 1)
        } else s
}
