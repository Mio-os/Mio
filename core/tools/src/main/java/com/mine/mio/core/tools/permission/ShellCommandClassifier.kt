package com.mine.mio.core.tools.permission

import com.mine.mio.core.domain.tool.ApprovalRememberOption

// 保守（fail-closed）Shell 命令词法分类器：
// 1. 识别动态结构（命令替换、反引号、进程替换、输出重定向、子 shell、控制流、未闭合引号）→ 一律判非只读且不可记前缀；
// 2. 按顶层连接符（&& / || / ; / | / |& / 换行）拆分全部子命令并提取 argv；
// 3. 所有子命令皆为只读安全 → isReadOnly = true（PLAN 放行、GUARDED 免弹窗）；
// 4. 校验已记前缀集合时，必须所有非只读子命令都被覆盖且无高危/动态子句才放行（防止 `npm test && rm -rf /` 绕过）。
data class ShellCommandClassification(
    val isReadOnly: Boolean,
    val isStaticSafe: Boolean,
    val highRiskReason: String? = null,
    val rememberOption: ApprovalRememberOption? = null,
    internal val nonReadOnlyArgvs: List<List<String>> = emptyList(),
) {
    fun coveredBy(rememberedPrefixes: Set<String>): Boolean {
        if (isReadOnly) return true
        if (!isStaticSafe || highRiskReason != null || rememberedPrefixes.isEmpty()) return false
        if (nonReadOnlyArgvs.isEmpty()) return false
        return nonReadOnlyArgvs.all { argv ->
            rememberedPrefixes.any { pattern -> ReadOnlyCommandPolicy.matchesPrefix(argv, pattern) }
        }
    }
}

object ShellCommandClassifier {

    private const val MAX_CLASSIFY_LENGTH = 8_192

    private val SHELL_CONTROL_KEYWORDS = setOf(
        "if", "then", "else", "elif", "fi", "for", "while", "until", "do", "done", "case", "esac", "function",
    )

    fun classify(command: String): ShellCommandClassification {
        val trimmed = command.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_CLASSIFY_LENGTH) {
            return ShellCommandClassification(isReadOnly = false, isStaticSafe = false)
        }
        val parsed = parseSegments(trimmed)
            ?: return ShellCommandClassification(isReadOnly = false, isStaticSafe = false)
        if (parsed.isEmpty()) {
            return ShellCommandClassification(isReadOnly = false, isStaticSafe = false)
        }

        var allReadOnly = true
        var firstHighRisk: String? = null
        val nonReadOnlyArgvs = mutableListOf<List<String>>()

        for (seg in parsed) {
            if (seg.argv.isEmpty()) {
                return ShellCommandClassification(isReadOnly = false, isStaticSafe = false)
            }
            val firstWord = seg.argv[0]
            if (firstWord in SHELL_CONTROL_KEYWORDS || isEnvAssignment(firstWord)) {
                return ShellCommandClassification(isReadOnly = false, isStaticSafe = false)
            }
            if (firstHighRisk == null) {
                firstHighRisk = ReadOnlyCommandPolicy.highRiskReason(seg.argv)
            }
            val readOnly = ReadOnlyCommandPolicy.isReadOnly(seg.argv, seg.hasUnquotedWildcard)
            if (!readOnly) {
                allReadOnly = false
                nonReadOnlyArgvs += seg.argv
            }
        }

        val remember = if (!allReadOnly && firstHighRisk == null) {
            suggestSingleRememberOption(nonReadOnlyArgvs)
        } else {
            null
        }
        return ShellCommandClassification(
            isReadOnly = allReadOnly,
            isStaticSafe = true,
            highRiskReason = firstHighRisk,
            rememberOption = remember,
            nonReadOnlyArgvs = nonReadOnlyArgvs,
        )
    }

    private fun suggestSingleRememberOption(nonReadOnlyArgvs: List<List<String>>): ApprovalRememberOption? {
        if (nonReadOnlyArgvs.isEmpty()) return null
        val patterns = nonReadOnlyArgvs.mapNotNull { ReadOnlyCommandPolicy.suggestPrefix(it) }.distinct()
        if (patterns.size != 1 || patterns.size != nonReadOnlyArgvs.map { ReadOnlyCommandPolicy.suggestPrefix(it) }.distinct().size) {
            return null
        }
        val pattern = patterns.single()
        val display = pattern.removeSuffix(":*")
        return ApprovalRememberOption(
            pattern = pattern,
            label = "本会话允许 $display",
        )
    }

    private data class ParsedSegment(
        val argv: List<String>,
        val hasUnquotedWildcard: Boolean,
    )

    // 严格词法切分：任何动态求值、重定向写盘、子 shell、花括号、未闭合引号均直接返回 null（fail-closed）。
    private fun parseSegments(input: String): List<ParsedSegment>? {
        val segments = mutableListOf<ParsedSegment>()
        var currentTokens = mutableListOf<String>()
        val tokenBuf = StringBuilder()
        var hasToken = false
        var segWildcard = false
        var inSingle = false
        var inDouble = false
        var i = 0

        fun flushToken() {
            if (hasToken) {
                currentTokens += tokenBuf.toString()
                tokenBuf.clear()
                hasToken = false
            }
        }

        fun flushSegment(): Boolean {
            flushToken()
            if (currentTokens.isEmpty()) return false
            segments += ParsedSegment(currentTokens, segWildcard)
            currentTokens = mutableListOf()
            segWildcard = false
            return true
        }

        while (i < input.length) {
            val c = input[i]
            if (inSingle) {
                if (c == '\'') {
                    inSingle = false
                } else {
                    tokenBuf.append(c)
                }
                hasToken = true
                i++
                continue
            }
            if (inDouble) {
                if (c == '\\' && i + 1 < input.length) {
                    tokenBuf.append(input[i + 1])
                    hasToken = true
                    i += 2
                    continue
                }
                if (c == '"') {
                    inDouble = false
                    hasToken = true
                    i++
                    continue
                }
                // 双引号内命令替换 / 反引号 / 变量展开（防止 `$CMD` 或 `$(rm ...)` 绕过）直接 fail-closed
                if (c == '`' || (c == '$' && i + 1 < input.length && (input[i + 1] == '(' || input[i + 1] == '{' || input[i + 1].isLetter() || input[i + 1] == '_'))) {
                    return null
                }
                tokenBuf.append(c)
                hasToken = true
                i++
                continue
            }

            // 未加引号状态
            when (c) {
                ' ', '\t', '\r' -> {
                    flushToken()
                    i++
                }
                '\'' -> {
                    inSingle = true
                    hasToken = true
                    i++
                }
                '"' -> {
                    inDouble = true
                    hasToken = true
                    i++
                }
                '\\' -> {
                    if (i + 1 >= input.length) return null
                    tokenBuf.append(input[i + 1])
                    hasToken = true
                    i += 2
                }
                '`', '(', ')', '{', '}' -> return null
                '$' -> {
                    // 未加引号的 $() / $VAR 均视作动态结构
                    return null
                }
                '<' -> {
                    // 拒绝进程替换 <(...) 与 here-doc <<
                    return null
                }
                '>' -> {
                    // 仅允许纯 stderr 合流 `2>&1`，其余一切输出重定向（写文件/设备）一律 fail-closed
                    if (tokenBuf.toString() == "2" && input.startsWith(">&1", i)) {
                        val after = i + 3
                        if (after >= input.length || input[after].isWhitespace() || input[after] in ";|&\n") {
                            tokenBuf.clear()
                            hasToken = false
                            i = after
                            continue
                        }
                    }
                    return null
                }
                ';', '\n' -> {
                    if (!flushSegment()) return null
                    i++
                }
                '&' -> {
                    if (i + 1 < input.length && input[i + 1] == '&') {
                        if (!flushSegment()) return null
                        i += 2
                    } else {
                        // 后台符号 & 或 &> 重定向一律保守回审批
                        return null
                    }
                }
                '|' -> {
                    if (!flushSegment()) return null
                    i += if (i + 1 < input.length && (input[i + 1] == '|' || input[i + 1] == '&')) 2 else 1
                }
                '*', '?', '[' -> {
                    segWildcard = true
                    tokenBuf.append(c)
                    hasToken = true
                    i++
                }
                else -> {
                    tokenBuf.append(c)
                    hasToken = true
                    i++
                }
            }
        }
        if (inSingle || inDouble) return null
        if (hasToken || currentTokens.isNotEmpty()) {
            if (!flushSegment()) return null
        }
        return segments
    }

    private fun isEnvAssignment(word: String): Boolean {
        val eq = word.indexOf('=')
        if (eq <= 0) return false
        val name = word.substring(0, eq)
        return (name[0].isLetter() || name[0] == '_') && name.all { it.isLetterOrDigit() || it == '_' }
    }
}
