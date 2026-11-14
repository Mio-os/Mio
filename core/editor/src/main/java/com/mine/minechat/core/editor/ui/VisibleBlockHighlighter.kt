package com.mine.minechat.core.editor.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import com.mine.minechat.core.designsystem.format.codeSpanStyleFor
import com.mine.minechat.core.designsystem.theme.CodeHighlightColors
import com.mine.minechat.core.highlight.CodeHighlighter
import com.mine.minechat.core.highlight.HighlightToken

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

    // 计算块着色区间；language 为 null / 未收录 → 空列表（纯文本）
    fun spans(text: String, language: String?, colors: CodeHighlightColors): List<Span> {
        if (language.isNullOrEmpty() || text.isEmpty() || !engine.supports(language)) return emptyList()
        val tokens = engine.highlight(text, language)
        if (tokens.isEmpty()) return emptyList()

        val out = ArrayList<Span>(tokens.size.coerceAtMost(256))
        var cursor = 0
        tokens.forEach { token ->
            val content = token.content
            if (token is HighlightToken.Styled && content.isNotEmpty()) {
                val style = codeSpanStyleFor(token.type, colors)
                // 逐行切：遇 '\n' 收口当前区间，下一行从换行符之后重新起
                var runStart = cursor
                var i = 0
                while (i < content.length) {
                    if (content[i] == '\n') {
                        if (cursor + i > runStart) out += Span(runStart, cursor + i, style)
                        runStart = cursor + i + 1
                    }
                    i++
                }
                if (cursor + content.length > runStart) out += Span(runStart, cursor + content.length, style)
            }
            cursor += content.length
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
