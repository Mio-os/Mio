package com.mine.minechat.core.domain.prompt.macro.engine

import java.util.regex.Matcher

// 手写多模式词法器：ST MacroLexer.js（chevrotain 9 模式）纯 Kotlin 移植，零第三方依赖。
// 模式内按声明序首个命中即胜；PUSH/POP 模式栈（先弹后推）；失配逐字符跳过并合并为一条错误。
object MacroLexer {

    // ST tokenize：产出非 SKIPPED token 序列 + 词法错误。
    fun tokenize(input: String): MacroLexResult {
        val tokens = ArrayList<MacroToken>()
        val errors = ArrayList<MacroLexerError>()
        val matchers = HashMap<MacroTokenType, Matcher>()
        for (spec in MacroLexerSpec.allSpecs()) {
            spec.pattern?.let { matchers[spec.type] = it.matcher(input) }
        }
        val modeStack = ArrayDeque<MacroLexerMode>()
        modeStack.addLast(MacroLexerMode.PLAINTEXT)
        var line = 1
        var lineStart = 0
        // 行跟踪同步：region [from, to) 被消费后推进。
        val syncLines = { from: Int, to: Int ->
            var i = from
            while (i < to) {
                if (input[i] == '\n') {
                    line++
                    lineStart = i + 1
                }
                i++
            }
        }
        var pos = 0
        while (pos < input.length) {
            val specs = MacroLexerSpec.specsOf(modeStack.last())
            val match = firstMatch(specs, matchers, input, pos)
            if (match == null) {
                val errStart = pos
                val first = input[pos]
                while (pos < input.length && firstMatch(specs, matchers, input, pos) == null) pos++
                val skipped = pos - errStart
                errors += MacroLexerError(
                    offset = errStart,
                    line = line,
                    column = errStart - lineStart + 1,
                    length = skipped,
                    message = "unexpected character: ->$first<- at offset: $errStart, skipped $skipped characters.",
                )
                syncLines(errStart, pos)
                continue
            }
            val (spec, end) = match
            if (spec.popMode) modeStack.removeLast()
            spec.pushMode?.let { modeStack.addLast(it) }
            val startLine = line
            val startColumn = pos - lineStart + 1
            syncLines(pos, end)
            if (!spec.skipped) {
                tokens += MacroToken(
                    type = spec.type,
                    text = input.substring(pos, end),
                    startOffset = pos,
                    endOffset = end - 1,
                    startLine = startLine,
                    startColumn = startColumn,
                    endLine = line,
                    endColumn = (end - 1) - lineStart + 1,
                )
            }
            pos = end
        }
        return MacroLexResult(tokens, errors)
    }

    // 当前模式内按声明序找首个命中；返回 (spec, 匹配结束偏移)。
    private fun firstMatch(
        specs: List<MacroTokenSpec>,
        matchers: Map<MacroTokenType, Matcher>,
        input: String,
        pos: Int,
    ): Pair<MacroTokenSpec, Int>? {
        for (spec in specs) {
            if (spec.emptyMatch) return spec to pos
            val scan = spec.scan
            if (scan != null) {
                // 手写扫描器（Plaintext）：迭代等价正则，免 java.util.regex 量词组递归爆栈
                val end = scan(input, pos)
                if (end > pos) return spec to end
                continue
            }
            val matcher = matchers.getValue(spec.type)
            matcher.region(pos, input.length)
            if (matcher.lookingAt()) return spec to matcher.end()
        }
        return null
    }
}
