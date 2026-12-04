package com.mine.mio.core.highlight

import com.mine.mio.core.highlight.core.HighlightEngine
import com.mine.mio.core.highlight.core.LineHighlightEngine
import com.mine.mio.core.highlight.languages.Languages

// 语法高亮门面（本模块唯一公开入口）：
// 1) highlight：兼容全量整段分词；
// 2) highlightLine / highlightLines / updateLines：行级状态机增量分词（O(delta) 复用未变行，跨行状态准确且零闪烁）。
class CodeHighlighter {

    // code 按语言全量分词；未收录语言返回单个纯文本 token。
    fun highlight(code: String, language: String): List<HighlightToken> {
        if (code.isEmpty()) return emptyList()
        val syntax = Languages.resolve(language) ?: return listOf(HighlightToken.Plain(code))
        return HighlightEngine.tokenize(code, syntax, Languages::resolveForSub)
    }

    // 单行状态机分词：接受上一行结束状态，返回本行非跨行 token 与本行结束状态。
    fun highlightLine(
        line: String,
        language: String,
        startState: HighlightState = HighlightState.Initial,
    ): LineHighlightResult {
        if (line.isEmpty()) return LineHighlightResult(emptyList(), startState)
        val syntax = Languages.resolve(language)
            ?: return LineHighlightResult(listOf(HighlightToken.Plain(line)), HighlightState.Initial)
        return LineHighlightEngine.tokenizeLine(line, syntax, startState, Languages::resolveForSub)
    }

    // 多行顺序状态机分词（用于大文档查看器或编辑器可见块初始化）。
    fun highlightLines(
        lines: List<String>,
        language: String,
        startState: HighlightState = HighlightState.Initial,
    ): List<LineHighlightResult> {
        if (lines.isEmpty()) return emptyList()
        val syntax = Languages.resolve(language)
        if (syntax == null) {
            return lines.map { line ->
                val tokens = if (line.isEmpty()) emptyList() else listOf(HighlightToken.Plain(line))
                LineHighlightResult(tokens, HighlightState.Initial)
            }
        }
        val out = ArrayList<LineHighlightResult>(lines.size)
        var state = startState
        for (line in lines) {
            val res = LineHighlightEngine.tokenizeLine(line, syntax, state, Languages::resolveForSub)
            out.add(res)
            state = res.endState
        }
        return out
    }

    // 完整源码按行状态机一次性分词，返回不可变行级快照（大文档查看器 / 首次渲染通用入口）。
    fun highlightLines(code: String, language: String): HighlightedCodeLines =
        updateLines(previous = null, code = code, language = language)

    // 增量更新行级高亮快照：与 previous 相同的已闭合前序行直接复用原引用（零重扫），仅扫描变化/新增尾行。
    fun updateLines(
        previous: HighlightedCodeLines?,
        code: String,
        language: String,
    ): HighlightedCodeLines {
        val syntax = Languages.resolve(language)
        return LineHighlightEngine.updateLines(previous, code, language, syntax, Languages::resolveForSub)
    }

    // language（本名或别名）是否已收录。
    fun supports(language: String): Boolean = Languages.resolve(language) != null
}
