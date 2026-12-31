package com.mine.mio.core.highlight.core

import com.mine.mio.core.highlight.HighlightState
import com.mine.mio.core.highlight.HighlightToken
import com.mine.mio.core.highlight.HighlightedCodeLines
import com.mine.mio.core.highlight.LineHighlightResult
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Matcher
import java.util.regex.Pattern

// 行级状态机增量词法引擎（对齐 VS Code TextMate / CodeMirror 范式）：
// tokenizeLine(prevState, line) -> (nextState, tokens)
// 1) 单行内扫描 O(lineLen)，首字符快筛跳过绝大多数无效规则；
// 2) 跨行构造（块注释/多行串/模板串/<script>/<style>）通过不可变 HighlightState 跨行传递，未闭合时即实时着色；
// 3) updateLines 复用前序未变行原对象引用（流式追加 O(delta)），中间编辑状态收敛时即短路 bail-out。
internal object LineHighlightEngine {

    private const val MaxSubDepth = 3
    private const val MaxDynamicPatterns = 256
    private val dynamicPatternCache = ConcurrentHashMap<String, Pattern>()

    fun tokenizeLine(
        line: String,
        syntax: Syntax,
        startState: HighlightState,
        resolve: (String) -> Syntax?,
        fallbackScope: String? = null,
        depth: Int = 0,
    ): LineHighlightResult {
        if (line.isEmpty()) return LineHighlightResult(emptyList(), startState)
        if (depth > MaxSubDepth) {
            return LineHighlightResult(listOf(HighlightEngine.fallbackToken(line, fallbackScope)), startState)
        }

        val entries = syntax.lineEntries
        val out = ArrayList<HighlightToken>(16)
        val matchers = arrayOfNulls<Matcher>(entries.size)
        var state = if (startState.syntaxName == syntax.name) startState else HighlightState.Initial
        var plainStart = -1
        var i = 0
        val len = line.length

        scan@ while (i < len) {
            if (!state.isInitial) {
                val activeSpan = syntax.multilineById[state.spanId]
                if (activeSpan == null) {
                    state = HighlightState.Initial
                    continue@scan
                }
                val closePattern = if (state.dynamicCloseRegex.isNotEmpty()) {
                    if (dynamicPatternCache.size >= MaxDynamicPatterns) dynamicPatternCache.clear()
                    dynamicPatternCache.computeIfAbsent(state.dynamicCloseRegex) { Pattern.compile(it) }
                } else {
                    activeSpan.closePattern
                }
                val closeMatch = findCloseMatch(line, i, closePattern, activeSpan.allowEscapeInClose)
                if (closeMatch == null) {
                    val body = line.substring(i, len)
                    val nextSub = emitMultilineBody(body, activeSpan, state.subState, out, resolve, depth)
                    return LineHighlightResult(out, state.copy(subState = nextSub))
                }
                if (closeMatch.first > i) {
                    val body = line.substring(i, closeMatch.first)
                    emitMultilineBody(body, activeSpan, state.subState, out, resolve, depth)
                }
                val closeText = line.substring(closeMatch.first, closeMatch.second)
                if (closeText.isNotEmpty()) {
                    out.add(HighlightToken.Styled(closeText, activeSpan.closeScope))
                }
                i = closeMatch.second
                state = HighlightState.Initial
                continue@scan
            }

            val ch = line[i]
            for (r in entries.indices) {
                val entry = entries[r]
                if (!entry.firstChar.accepts(ch)) continue
                when (entry) {
                    is LineRuleEntry.Multiline -> {
                        val span = entry.span
                        val m = matchers[r] ?: span.openPattern.matcher(line).also {
                            it.useTransparentBounds(true)
                            matchers[r] = it
                        }
                        m.region(i, len)
                        if (m.lookingAt() && m.end() > i) {
                            if (plainStart >= 0) {
                                out.add(HighlightEngine.fallbackToken(line.substring(plainStart, i), fallbackScope))
                                plainStart = -1
                            }
                            val openText = line.substring(i, m.end())
                            out.add(HighlightToken.Styled(openText, span.openScope))
                            val dynClose = span.dynamicCloseRegexFor?.invoke(openText).orEmpty()
                            state = HighlightState(
                                syntaxName = syntax.name,
                                spanId = span.id,
                                dynamicCloseRegex = dynClose,
                                subState = null,
                            )
                            i = m.end()
                            continue@scan
                        }
                    }

                    is LineRuleEntry.Single -> {
                        val rule = entry.rule
                        val m = matchers[r] ?: rule.pattern.matcher(line).also {
                            it.useTransparentBounds(true)
                            matchers[r] = it
                        }
                        m.region(i, len)
                        if (m.lookingAt() && m.end() > i) {
                            if (plainStart >= 0) {
                                out.add(HighlightEngine.fallbackToken(line.substring(plainStart, i), fallbackScope))
                                plainStart = -1
                            }
                            HighlightEngine.emitMatch(m, rule, line, out, fallbackScope, depth, resolve)
                            i = m.end()
                            continue@scan
                        }
                    }
                }
            }
            if (plainStart < 0) plainStart = i
            i++
        }

        if (plainStart >= 0) {
            out.add(HighlightEngine.fallbackToken(line.substring(plainStart, len), fallbackScope))
        }
        return LineHighlightResult(out, state)
    }

    fun updateLines(
        previous: HighlightedCodeLines?,
        code: String,
        language: String,
        syntax: Syntax?,
        resolve: (String) -> Syntax?,
    ): HighlightedCodeLines {
        if (code.isEmpty()) return HighlightedCodeLines(language, emptyList(), emptyList(), emptyList())
        val newLines = splitLinesPreservingCount(code)
        if (syntax == null) {
            val tokens = newLines.map { line -> if (line.isEmpty()) emptyList() else listOf(HighlightToken.Plain(line)) }
            val states = List(newLines.size) { HighlightState.Initial }
            return HighlightedCodeLines(language, newLines, tokens, states)
        }

        val canReuse = previous != null && previous.language == language && previous.lineCount > 0
        var commonPrefix = 0
        if (canReuse) {
            val prev = previous
            val maxCheck = minOf(prev.lineCount, newLines.size)
            while (commonPrefix < maxCheck && prev.lines[commonPrefix] == newLines[commonPrefix]) {
                commonPrefix++
            }
            // 完全一致：零拷贝直接复用旧快照
            if (commonPrefix == newLines.size && prev.lineCount == newLines.size) {
                return prev
            }
        }

        val outTokens = ArrayList<List<HighlightToken>>(newLines.size)
        val outStates = ArrayList<HighlightState>(newLines.size)
        for (idx in 0 until commonPrefix) {
            outTokens.add(previous!!.tokensByLine[idx])
            outStates.add(previous.endStates[idx])
        }

        var state = if (commonPrefix == 0) HighlightState.Initial else outStates[commonPrefix - 1]
        for (idx in commonPrefix until newLines.size) {
            val line = newLines[idx]
            // 中间编辑后状态收敛 bail-out：若行文与入栈状态均与旧版一致，直接复用剩余全部历史行
            if (canReuse && idx < previous.lineCount && previous.lines[idx] == line) {
                val prevEntryState = if (idx == 0) HighlightState.Initial else previous.endStates[idx - 1]
                if (state == prevEntryState) {
                    outTokens.add(previous.tokensByLine[idx])
                    outStates.add(previous.endStates[idx])
                    state = previous.endStates[idx]
                    continue
                }
            }
            val res = tokenizeLine(line, syntax, state, resolve)
            outTokens.add(res.tokens)
            outStates.add(res.endState)
            state = res.endState
        }

        return HighlightedCodeLines(language, newLines, outTokens, outStates)
    }

    private fun emitMultilineBody(
        body: String,
        span: MultilineSpanRule,
        subState: HighlightState?,
        out: MutableList<HighlightToken>,
        resolve: (String) -> Syntax?,
        depth: Int,
    ): HighlightState? {
        if (body.isEmpty()) return subState
        val subName = span.subLanguage
        val subSyntax = if (subName != null) resolve(subName) else null
        if (subSyntax == null) {
            out.add(HighlightEngine.fallbackToken(body, span.bodyScope))
            return subState
        }
        val res = tokenizeLine(
            line = body,
            syntax = subSyntax,
            startState = subState ?: HighlightState.Initial,
            resolve = resolve,
            fallbackScope = span.bodyScope,
            depth = depth + 1,
        )
        out.addAll(res.tokens)
        return res.endState
    }

    private fun findCloseMatch(
        line: String,
        from: Int,
        closePattern: Pattern,
        allowEscape: Boolean,
    ): Pair<Int, Int>? {
        val m = closePattern.matcher(line)
        var searchFrom = from
        while (searchFrom <= line.length && m.find(searchFrom)) {
            val start = m.start()
            val end = m.end()
            if (!allowEscape || !isEscaped(line, start)) {
                return start to end
            }
            searchFrom = if (end > start) end else start + 1
        }
        return null
    }

    private fun isEscaped(line: String, pos: Int): Boolean {
        var slashes = 0
        var k = pos - 1
        while (k >= 0 && line[k] == '\\') {
            slashes++
            k--
        }
        return (slashes and 1) == 1
    }

    internal fun splitLinesPreservingCount(code: String): List<String> {
        val out = ArrayList<String>(16)
        var start = 0
        var i = 0
        val len = code.length
        while (i < len) {
            if (code[i] == '\n') {
                out.add(code.substring(start, i))
                start = i + 1
            }
            i++
        }
        out.add(code.substring(start, len))
        return out
    }
}
