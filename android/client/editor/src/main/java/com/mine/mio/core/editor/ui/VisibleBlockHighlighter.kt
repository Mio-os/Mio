package com.mine.mio.core.editor.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import com.mine.mio.core.designsystem.format.codeSpanStyleFor
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.highlight.CodeHighlighter
import com.mine.mio.core.highlight.HighlightToken

// 可见块着色器：把一段文本的 token 流切成「不跨行的」样式区间。
//
// 硬约束（有出处，非推测）：TextFieldBuffer 的 style 区间跨越 '\n' 会着色不均或整段丢失
// （SyntaxMP 编辑器构建文档明确记录），所以每个区间必须落在单行内。
// 着色只改外观不改内容，因此「只染可见块」与「染全文」排版等价，不会导致光标/滚动跳动——
// 这正是分块虚拟化能在 10MB 上成立的前提。
object VisibleBlockHighlighter {

    // 一个样式区间：相对块内文本的 [start, end)，保证同一行内（不含换行符）
    data class Span(val start: Int, val end: Int, val style: SpanStyle)

    private val engine by lazy { CodeHighlighter() }

    // 该语言是否可着色（false = 纯文本，不染色但内容照常可编辑）
    fun supports(language: String?): Boolean = language != null && engine.supports(language)

    // 计算块着色区间；language 为 null / 未收录 → 空列表（纯文本）。
    // 直接走行级状态机（单行内 token 永不跨 '\n'），天然满足 TextFieldBuffer 不跨行区间约束，
    // 且块内多行注释/多行串在未闭合时也能实时着色。
    fun spans(text: String, language: String?, colors: CodeHighlightColors): List<Span> {
        if (language.isNullOrEmpty() || text.isEmpty() || !engine.supports(language)) return emptyList()
        val highlighted = engine.highlightLines(text, language)
        if (highlighted.lineCount == 0) return emptyList()

        val out = ArrayList<Span>((highlighted.lineCount * 4).coerceAtMost(256))
        var cursor = 0
        for (lineIdx in 0 until highlighted.lineCount) {
            if (lineIdx > 0) cursor++ // 跳过 '\n'
            for (token in highlighted.tokensByLine[lineIdx]) {
                val len = token.content.length
                if (token is HighlightToken.Styled && len > 0) {
                    out += Span(cursor, cursor + len, codeSpanStyleFor(token.type, colors))
                }
                cursor += len
            }
        }
        return out
    }

    // 把区间应用到文本，产出带样式的 AnnotatedString（BasicTextField 的 VisualTransformation 输出）
    fun annotate(text: String, spans: List<Span>): AnnotatedString = buildAnnotatedString {
        append(text)
        spans.forEach { span ->
            val start = span.start.coerceIn(0, text.length)
            val end = span.end.coerceIn(start, text.length)
            if (end > start) addStyle(span.style, start, end)
        }
    }
}
