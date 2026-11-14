package com.mine.minechat.core.designsystem.format

import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.mine.minechat.core.designsystem.theme.CodeHighlightColors

// scope → SpanStyle 的唯一映射表（2026-11-14 自 feature:chat 上提）：
// 出现第二个消费方（core:editor 编辑面）后触发"两次法则"，映射必须唯一的住在这里，
// 否则配色一改就要改两处、必然漂移。
//
// 住 core:designsystem 的理由：CodeHighlightColors（色板）本来就在本模块 theme/ 下，
// 配色与映射同处一地；feature:chat 与 core:editor 都依赖本模块，不存在反向依赖。
//
// scope 词表沿用 highlight.js 习惯（含层级如 title.function），
// 槽位分配与 Atom One 官方主题的 class→色分组一致，溯源见 core/highlight/NOTICE.md。

// token 的 scope 解析成 SpanStyle：scope 可带层级，先整串查表，未命中逐层回退到父 scope，
// 耗尽则用 fallback 色
fun codeSpanStyleFor(scope: String, colors: CodeHighlightColors): SpanStyle {
    var current = scope
    while (true) {
        codeSpanStyleOf(current, colors)?.let { return it }
        val separator = current.lastIndexOf('.')
        if (separator == -1) return SpanStyle(color = colors.fallback)
        current = current.substring(0, separator)
    }
}

// scope → 样式表；若干 scope 刻意共用一个色槽，是官方主题的既定映射
private fun codeSpanStyleOf(scope: String, colors: CodeHighlightColors): SpanStyle? = when (scope) {
    "comment", "quote" -> SpanStyle(color = colors.comment, fontStyle = FontStyle.Italic)

    "keyword", "doctag", "formula" -> SpanStyle(color = colors.keyword)

    "string", "regexp", "addition" -> SpanStyle(color = colors.string)

    "attribute" -> SpanStyle(color = colors.attrValue)

    "attr", "template-variable" -> SpanStyle(color = colors.attrName)

    "number", "type", "selector-class", "selector-attr", "selector-pseudo" ->
        SpanStyle(color = colors.number)

    "literal", "char", "operator" -> SpanStyle(color = colors.operator)

    "built_in" -> SpanStyle(color = colors.className)

    "title", "function", "symbol", "bullet", "link", "meta", "selector-id" ->
        SpanStyle(color = colors.function)

    "section", "name", "selector-tag", "deletion", "subst", "property" ->
        SpanStyle(color = colors.property)

    "tag" -> SpanStyle(color = colors.tag)

    "variable" -> SpanStyle(color = colors.variable)

    "punctuation", "params" -> SpanStyle(color = colors.punctuation)

    "emphasis" -> SpanStyle(color = colors.fallback, fontStyle = FontStyle.Italic)

    "strong" -> SpanStyle(color = colors.fallback, fontWeight = FontWeight.Bold)

    else -> null
}

// 纯文本兜底色（未收录语言 / 非 Styled token）
fun plainSpanStyle(colors: CodeHighlightColors): SpanStyle = SpanStyle(color = colors.fallback)

// 某 scope（含逐层回退）是否有显式映射；false = 会落到 fallback
fun hasCodeSpanStyle(scope: String, colors: CodeHighlightColors): Boolean {
    var current = scope
    while (true) {
        if (codeSpanStyleOf(current, colors) != null) return true
        val separator = current.lastIndexOf('.')
        if (separator == -1) return false
        current = current.substring(0, separator)
    }
}
