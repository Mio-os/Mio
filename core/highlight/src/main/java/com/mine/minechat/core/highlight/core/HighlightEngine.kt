package com.mine.minechat.core.highlight.core

import com.mine.minechat.core.highlight.HighlightToken
import java.util.regex.Matcher

/**
 * 无状态线性扫描器：一门语法一张有序规则表，从左到右逐位置锚定试规则——
 * 命中即发射 token 并跳过命中段；全不命中则该字符并入纯文本段（相邻合并成一个 token）。
 *
 * 线程安全靠**构造**而非锁：每次调用自建 [Matcher]（[java.util.regex.Pattern] 本身线程
 * 安全且只读），不存在任何跨调用共享的可变状态——旧引擎 `passLock` 防的那类
 * 「共享匹配器状态被并发踩踏」竞态在这里结构性不存在。
 *
 * 流式友好是自然性质：任意前缀都是合法输入——未闭合的字符串 / 注释 / 标签匹配不到
 * 终结符，就整体落回纯文本，下一帧闭合后自然着色，不需要任何特判。
 */
internal object HighlightEngine {

    /** 子语言递归深度上限：防语法定义意外成环把栈打穿。 */
    private const val MaxSubDepth = 3

    /**
     * [resolve] 把子语言名（内部名或注册名）翻译成 [Syntax]；查不到则该组退纯文本
     * （永不抛——流式路径上任何输入都不允许炸）。
     */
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

        val out = ArrayList<HighlightToken>(32)
        val matchers = Array(syntax.rules.size) { i -> syntax.rules[i].pattern.matcher(code) }
        var plainStart = -1
        var i = 0
        scan@ while (i < code.length) {
            for (r in syntax.rules.indices) {
                val m = matchers[r]
                m.region(i, code.length)
                // 透明边界：\b / lookbehind 要能看见区域外的真实前字符——否则扫描器落在
                // 词中间时（如 "xreturn" 的 r），词边界会把后半误判成关键字。
                m.useTransparentBounds(true)
                if (m.lookingAt() && m.end() > i) {
                    if (plainStart >= 0) {
                        out.add(fallbackToken(code.substring(plainStart, i), fallbackScope))
                        plainStart = -1
                    }
                    emitMatch(m, syntax.rules[r], code, out, fallbackScope, depth, resolve)
                    i = m.end()
                    continue@scan
                }
            }
            // 本位置无规则命中：并入纯文本段。
            if (plainStart < 0) plainStart = i
            i++
        }
        if (plainStart >= 0) out.add(fallbackToken(code.substring(plainStart, code.length), fallbackScope))
        return out
    }

    private fun emitMatch(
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
                // 「拼回原文」不变式由构造保证：组间/组尾未覆盖的缝一律兜底发射，
                // 零宽、未参与、非单调（防御 lookaround 捕获组）的组直接跳过。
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

    private fun fallbackToken(text: String, fallbackScope: String?): HighlightToken =
        if (fallbackScope == null) HighlightToken.Plain(text)
        else HighlightToken.Styled(text, fallbackScope)
}
