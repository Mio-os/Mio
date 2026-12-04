package com.mine.mio.core.designsystem.format

import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.mine.mio.core.designsystem.theme.CodeHighlightColors

// scope → SpanStyle 的唯一映射表（全仓 6 处高亮消费点共用，零漂移）：
// 按 CodeHighlightColors 预建固定 17 槽位 SpanStyle 缓存，热路径零对象分配。
fun codeSpanStyleFor(scope: String, colors: CodeHighlightColors): SpanStyle {
    val palette = CodeSpanStylePalette.forColors(colors)
    var current = scope
    while (true) {
        palette.lookup(current)?.let { return it }
        val separator = current.lastIndexOf('.')
        if (separator == -1) return palette.fallback
        current = current.substring(0, separator)
    }
}

private class CodeSpanStylePalette(colors: CodeHighlightColors) {
    val comment = SpanStyle(color = colors.comment, fontStyle = FontStyle.Italic)
    val keyword = SpanStyle(color = colors.keyword)
    val string = SpanStyle(color = colors.string)
    val attrValue = SpanStyle(color = colors.attrValue)
    val attrName = SpanStyle(color = colors.attrName)
    val number = SpanStyle(color = colors.number)
    val boolean = SpanStyle(color = colors.boolean)
    val operator = SpanStyle(color = colors.operator)
    val className = SpanStyle(color = colors.className)
    val function = SpanStyle(color = colors.function)
    val property = SpanStyle(color = colors.property)
    val tag = SpanStyle(color = colors.tag)
    val variable = SpanStyle(color = colors.variable)
    val punctuation = SpanStyle(color = colors.punctuation)
    val emphasis = SpanStyle(color = colors.fallback, fontStyle = FontStyle.Italic)
    val strong = SpanStyle(color = colors.fallback, fontWeight = FontWeight.Bold)
    val fallback = SpanStyle(color = colors.fallback)

    fun lookup(scope: String): SpanStyle? = when (scope) {
        "comment", "quote" -> comment
        "keyword", "doctag", "formula" -> keyword
        "string", "regexp", "addition" -> string
        "attribute" -> attrValue
        "attr", "template-variable" -> attrName
        "number", "type", "selector-class", "selector-attr", "selector-pseudo" -> number
        "boolean" -> boolean
        "literal", "char", "operator" -> operator
        "built_in" -> className
        "title", "function", "symbol", "bullet", "link", "meta", "selector-id" -> function
        "section", "name", "selector-tag", "deletion", "subst", "property" -> property
        "tag" -> tag
        "variable" -> variable
        "punctuation", "params" -> punctuation
        "emphasis" -> emphasis
        "strong" -> strong
        else -> null
    }

    companion object {
        private const val MaxPalettes = 8
        private val lock = Any()
        private val cache = LinkedHashMap<CodeHighlightColors, CodeSpanStylePalette>(MaxPalettes, 0.75f, true)

        fun forColors(colors: CodeHighlightColors): CodeSpanStylePalette = synchronized(lock) {
            cache[colors] ?: CodeSpanStylePalette(colors).also {
                cache[colors] = it
                if (cache.size > MaxPalettes) {
                    val eldest = cache.entries.iterator().next().key
                    cache.remove(eldest)
                }
            }
        }
    }
}
