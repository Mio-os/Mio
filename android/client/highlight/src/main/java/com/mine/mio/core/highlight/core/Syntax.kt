package com.mine.mio.core.highlight.core

import java.util.regex.Pattern

// 一门语法的词法定义：名字、别名、全量规则表与行级状态机有序条目表（顺序即优先级，先注册先命中）。
internal class Syntax internal constructor(
    internal val name: String,
    internal val aliases: Set<String>,
    internal val rules: List<SyntaxRule>,
    internal val lineEntries: List<LineRuleEntry>,
    internal val multilineById: Map<String, MultilineSpanRule>,
)

// 行级状态机中的有序规则槽：普通单行规则或跨行定界开启规则，按声明顺序竞争优先级。
internal sealed interface LineRuleEntry {
    val firstChar: FirstCharGate

    class Single(val rule: SyntaxRule) : LineRuleEntry {
        override val firstChar: FirstCharGate get() = rule.firstChar
    }

    class Multiline(val span: MultilineSpanRule) : LineRuleEntry {
        override val firstChar: FirstCharGate get() = span.firstChar
    }
}

// 跨行定界规则：支持跨任意多行保持状态（如 /*...*/、"""..."""、`...`、<script>...</script>），
// 同时支持流式未闭合时实时上色，彻底消灭「未闭合全素色、闭合一帧整块跳色」闪烁。
internal class MultilineSpanRule internal constructor(
    val id: String,
    val openPattern: Pattern,
    val closePattern: Pattern,
    val bodyScope: String?,
    val openScope: String,
    val closeScope: String,
    val subLanguage: String? = null,
    val allowEscapeInClose: Boolean = false,
    val dynamicCloseRegexFor: ((String) -> String)? = null,
    val firstChar: FirstCharGate = FirstCharGate.fromPattern(openPattern.pattern()),
)

// 单条词法规则：当前位置锚定尝试的正则 + 命中后的发射方式 + 保守首字符快筛门。
internal class SyntaxRule internal constructor(
    internal val pattern: Pattern,
    internal val emission: Emission,
    internal val firstChar: FirstCharGate = FirstCharGate.fromPattern(pattern.pattern()),
)

// 命中的文本怎么变成 token。
internal sealed interface Emission {
    class Single(val scope: String) : Emission
    class Groups(val groupSpecs: List<GroupSpec>) : Emission
}

// 单个捕获组的发射规格。
internal sealed interface GroupSpec {
    class Scoped(val scope: String) : GroupSpec
    class Sub(val language: String, val fallbackScope: String?) : GroupSpec
}

// 保守首字符快筛门（零假阴性）：仅在能静态确定首字符集合时剪枝，复杂/模糊模式恒放行，
// 避免每字符位置对全部 15~20 条正则做无意义的 Matcher.region/lookingAt 调用。
internal class FirstCharGate private constructor(
    private val acceptAll: Boolean,
    private val asciiLo: Long,
    private val asciiHi: Long,
    private val acceptNonAscii: Boolean,
) {
    fun accepts(ch: Char): Boolean {
        if (acceptAll) return true
        val code = ch.code
        if (code >= 128) return acceptNonAscii
        return if (code < 64) (asciiLo and (1L shl code)) != 0L
        else (asciiHi and (1L shl (code - 64))) != 0L
    }

    companion object {
        val Any = FirstCharGate(true, 0L, 0L, true)

        fun fromPattern(raw: String): FirstCharGate {
            var p = raw
            var caseInsensitive = false
            // 剥离已知无宽前缀：(?i) / \b
            while (true) {
                p = when {
                    p.startsWith("(?i)") -> {
                        caseInsensitive = true
                        p.substring(4)
                    }
                    p.startsWith("\\b") -> p.substring(2)
                    else -> break
                }
            }
            if (p.isEmpty()) return Any
            // 含后行断言或难以静态推导的分支一律保守放行
            if (p.startsWith("(?") && !p.startsWith("(?:")) return Any
            if (hasTopLevelAlternation(p)) return Any
            val c = p[0]
            return when {
                c == '(' -> Any
                c == '[' -> if (caseInsensitive) Any else (parseSingleCharClassGate(p) ?: Any)
                c == '\\' -> if (caseInsensitive) Any else (parseEscapeGate(p) ?: Any)
                c in ".^$*+?{|" -> Any
                // 后接 ? 或 * 表示首字符可选，保守放行
                p.length > 1 && (p[1] == '?' || p[1] == '*') -> Any
                else -> {
                    if (caseInsensitive && c.isLetter()) chars(c.lowercaseChar(), c.uppercaseChar())
                    else single(c)
                }
            }
        }

        private fun hasTopLevelAlternation(p: String): Boolean {
            var depth = 0
            var inClass = false
            var i = 0
            while (i < p.length) {
                val ch = p[i]
                if (ch == '\\') { i += 2; continue }
                if (inClass) {
                    if (ch == ']') inClass = false
                } else {
                    when (ch) {
                        '[' -> inClass = true
                        '(' -> depth++
                        ')' -> depth = (depth - 1).coerceAtLeast(0)
                        '|' -> if (depth == 0) return true
                    }
                }
                i++
            }
            return false
        }

        private fun parseSingleCharClassGate(p: String): FirstCharGate? {
            if (p.startsWith("[^")) return null
            var end = 1
            while (end < p.length) {
                if (p[end] == '\\') { end += 2; continue }
                if (p[end] == ']') break
                end++
            }
            if (end >= p.length) return null
            // 字符类后跟 ? 或 * 表示可选
            if (end + 1 < p.length && (p[end + 1] == '?' || p[end + 1] == '*')) return null
            val body = p.substring(1, end)
            var lo = 0L
            var hi = 0L
            var nonAscii = false
            fun add(ch: Char) {
                val code = ch.code
                if (code >= 128) nonAscii = true
                else if (code < 64) lo = lo or (1L shl code)
                else hi = hi or (1L shl (code - 64))
            }
            var i = 0
            while (i < body.length) {
                val cur = body[i]
                if (cur == '\\' && i + 1 < body.length) {
                    when (val esc = body[i + 1]) {
                        'd' -> for (d in '0'..'9') add(d)
                        'w' -> {
                            for (d in '0'..'9') add(d)
                            for (a in 'A'..'Z') add(a)
                            for (a in 'a'..'z') add(a)
                            add('_')
                        }
                        's' -> { add(' '); add('\t'); add('\r'); add('\n') }
                        else -> add(esc)
                    }
                    i += 2
                } else if (i + 2 < body.length && body[i + 1] == '-' && body[i + 2] != ']') {
                    val to = body[i + 2]
                    if (cur <= to) for (ch in cur..to) add(ch) else return null
                    i += 3
                } else {
                    add(cur)
                    i++
                }
            }
            return FirstCharGate(false, lo, hi, nonAscii)
        }

        private fun parseEscapeGate(p: String): FirstCharGate? {
            if (p.length < 2) return null
            if (p.length > 2 && (p[2] == '?' || p[2] == '*')) return null
            return when (val esc = p[1]) {
                'w' -> parseSingleCharClassGate("[\\w]")
                'd' -> parseSingleCharClassGate("[\\d]")
                's' -> parseSingleCharClassGate("[\\s]")
                'b', 'B', 'A', 'Z', 'z', 'G', 'W', 'D', 'S', 'p', 'P' -> null
                else -> single(esc)
            }
        }

        private fun single(c: Char): FirstCharGate = chars(c)

        private fun chars(vararg cs: Char): FirstCharGate {
            var lo = 0L
            var hi = 0L
            var nonAscii = false
            for (c in cs) {
                val code = c.code
                if (code >= 128) nonAscii = true
                else if (code < 64) lo = lo or (1L shl code)
                else hi = hi or (1L shl (code - 64))
            }
            return FirstCharGate(false, lo, hi, nonAscii)
        }
    }
}

// DSL：语言文件用它声明规则。
internal class SyntaxBuilder internal constructor(
    private val name: String,
    private val aliases: Set<String>,
) {
    private val rules = ArrayList<SyntaxRule>()
    private val lineEntries = ArrayList<LineRuleEntry>()
    private val multilineById = LinkedHashMap<String, MultilineSpanRule>()

    // 整段命中发成一个带 scope 的 token。
    internal fun rule(pattern: String, scope: String) {
        val r = SyntaxRule(Pattern.compile(pattern), Emission.Single(scope))
        rules += r
        lineEntries += LineRuleEntry.Single(r)
    }

    // 按捕获组发射：groupSpecs 第 i 项作用于第 i+1 组（用 scoped / sub 构造）。
    internal fun rule(pattern: String, vararg groupSpecs: GroupSpec) {
        val r = SyntaxRule(Pattern.compile(pattern), Emission.Groups(groupSpecs.toList()))
        rules += r
        lineEntries += LineRuleEntry.Single(r)
    }

    // 声明式跨行构造：全量模式走 fullPattern（保持既有 golden 零变化），行状态机走 open/close 定界切换。
    internal fun multilineRule(
        id: String,
        fullPattern: String,
        openPattern: String,
        closePattern: String,
        scope: String? = null,
        subLanguage: String? = null,
        openScope: String = scope ?: "",
        closeScope: String = scope ?: "",
        allowEscapeInClose: Boolean = false,
        fullEmission: Emission = Emission.Single(requireNotNull(scope) { "multilineRule 缺少 scope/fullEmission" }),
        dynamicCloseRegexFor: ((String) -> String)? = null,
    ) {
        rules += SyntaxRule(Pattern.compile(fullPattern), fullEmission)
        val span = MultilineSpanRule(
            id = id,
            openPattern = Pattern.compile(openPattern),
            closePattern = Pattern.compile(closePattern),
            bodyScope = scope,
            openScope = openScope,
            closeScope = closeScope,
            subLanguage = subLanguage,
            allowEscapeInClose = allowEscapeInClose,
            dynamicCloseRegexFor = dynamicCloseRegexFor,
        )
        multilineById[id] = span
        lineEntries += LineRuleEntry.Multiline(span)
    }

    internal fun build(): Syntax = Syntax(name, aliases, rules.toList(), lineEntries.toList(), multilineById.toMap())
}

// 语言文件入口：声明名字、别名、规则。
internal fun syntax(name: String, aliases: Set<String> = emptySet(), build: SyntaxBuilder.() -> Unit): Syntax =
    SyntaxBuilder(name, aliases).apply(build).build()

// 组文本带 scope（配合捕获组重载）。
internal fun scoped(scope: String): GroupSpec = GroupSpec.Scoped(scope)

// 组文本交给子语言递归分词。
internal fun sub(language: String, fallbackScope: String? = null): GroupSpec = GroupSpec.Sub(language, fallbackScope)
