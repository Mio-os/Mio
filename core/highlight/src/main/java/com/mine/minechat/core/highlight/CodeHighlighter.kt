package com.mine.minechat.core.highlight

import com.mine.minechat.core.highlight.core.HighlightEngine
import com.mine.minechat.core.highlight.languages.Languages

// 语法高亮门面（本模块唯一公开入口）：整段代码 → token 序列。
// 未收录语言退纯文本；scope 词表沿用 highlight.js 习惯，颜色映射在消费方 feature:chat。
class CodeHighlighter {

    // code 按语言分词；未收录语言返回单个纯文本 token。
    fun highlight(code: String, language: String): List<HighlightToken> {
        if (code.isEmpty()) return emptyList()
        val syntax = Languages.resolve(language) ?: return listOf(HighlightToken.Plain(code))
        return HighlightEngine.tokenize(code, syntax, Languages::resolveForSub)
    }

    // language（本名或别名）是否已收录。
    fun supports(language: String): Boolean = Languages.resolve(language) != null
}
