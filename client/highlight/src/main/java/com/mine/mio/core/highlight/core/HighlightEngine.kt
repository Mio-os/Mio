package com.mine.mio.core.highlight.core

import com.mine.mio.core.highlight.HighlightToken
import java.util.regex.Matcher

// 无状态线性扫描器：按规则表从左到右逐位置锚定试规则（带首字符快筛门），命中发 token，未命中并纯文本段。
// 每次调用自建 Matcher，无共享可变状态，天然线程安全；任意前缀都是合法输入（流式友好）。
internal object HighlightEngine {

    private const val MaxSubDepth = 3

    internal fun tokenize(
        code: String,
        syntax: Syntax,
        resolve: (String) -> Syntax?,
    ): List<HighlightToken> = scan(code, syntax, fallbackScope = null, depth = 0, resolve = resolve)

    private fun scan(
        code: String,
        syntax: Syntax,
        fallbackScope: String?,
        depth: Int,
        resolve: (String) -> Syntax?,
    ): List<HighlightToken> {
        if (code.isEmpty()) return emptyList()
        if (depth > MaxSubDepth) return listOf(fallbackToken(code, fallbackScope))

        val rules = syntax.rules
        val out = ArrayList<HighlightToken>(32)
        val matchers = arrayOfNulls<Matcher>(rules.size)
        var plainStart = -1
        var i = 0
        val len = code.length
        scan@ while (i < len) {
            val ch = code[i]
            for (r in rules.indices) {
                val rule = rules[r]
                if (!rule.firstChar.accepts(ch)) continue
                val m = matchers[r] ?: rule.pattern.matcher(code).also {
                    it.useTransparentBounds(true)
                    matchers[r] = it
                }
                m.region(i, len)
                if (m.lookingAt() && m.end() > i) {
                    if (plainStart >= 0) {
                        out.add(fallbackToken(code.substring(plainStart, i), fallbackScope))
                        plainStart = -1
                    }
                    emitMatch(m, rule, code, out, fallbackScope, depth, resolve)
                    i = m.end()
                    continue@scan
                }
            }
            if (plainStart < 0) plainStart = i
            i++
        }
        if (plainStart >= 0) out.add(fallbackToken(code.substring(plainStart, len), fallbackScope))
        return out
    }

    internal fun emitMatch(
        m: Matcher,
        rule: SyntaxRule,
        code: String,
        out: MutableList<HighlightToken>,
        fallbackScope: String?,
        depth: Int,
        resolve: (String) -> Syntax?,
    ) {
        when (val emission = rule.emission) {
            is Emission.Single -> out.add(HighlightToken.Styled(m.group(), emission.scope))

            is Emission.Groups -> {
                var covered = m.start()
                for (g in 1..m.groupCount()) {
                    val gs = m.start(g)
                    val ge = m.end(g)
                    if (gs == -1 || gs >= ge || gs < covered) continue
                    if (gs > covered) out.add(fallbackToken(code.substring(covered, gs), fallbackScope))
                    val text = code.substring(gs, ge)
                    when (val spec = emission.groupSpecs.getOrNull(g - 1)) {
                        is GroupSpec.Scoped -> out.add(HighlightToken.Styled(text, spec.scope))

                        is GroupSpec.Sub -> {
                            val subSyntax = resolve(spec.language)
                            if (subSyntax == null) {
                                out.add(fallbackToken(text, fallbackScope))
                            } else {
                                out.addAll(scan(text, subSyntax, spec.fallbackScope, depth + 1, resolve))
                            }
                        }

                        null -> out.add(fallbackToken(text, fallbackScope))
                    }
                    covered = ge
                }
                if (covered < m.end()) out.add(fallbackToken(code.substring(covered, m.end()), fallbackScope))
            }
        }
    }

    internal fun fallbackToken(text: String, fallbackScope: String?): HighlightToken =
        if (fallbackScope == null) HighlightToken.Plain(text)
        else HighlightToken.Styled(text, fallbackScope)
}
