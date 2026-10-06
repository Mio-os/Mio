package com.mine.minechat.core.highlight

import com.mine.minechat.core.highlight.core.HighlightEngine
import com.mine.minechat.core.highlight.languages.Languages

/**
 * 语法高亮门面（本模块唯一公开入口）：整段代码 → token 序列。
 *
 * - 空代码 → 空列表；未收录语言 → 单个 [HighlightToken.Plain]（等价纯文本渲染）。
 * - 语言名容忍大小写与首尾空白，走别名表（`py` = `python`、`js` = `javascript`…）。
 * - token 的 scope 词表沿用 highlight.js 习惯（`keyword` / `string` / `title.function`…），
 *   scope → 颜色映射在消费方（feature:chat），本模块不碰颜色。
 * - 引擎无共享可变状态（每次调用自建 Matcher），任意线程并发调用天然安全，无需锁。
 */
class CodeHighlighter {

    /** [code] 按语言 [language] 分词；未收录语言返回单个纯文本 token。 */
    fun highlight(code: String, language: String): List<HighlightToken> {
        if (code.isEmpty()) return emptyList()
        val syntax = Languages.resolve(language) ?: return listOf(HighlightToken.Plain(code))
        return HighlightEngine.tokenize(code, syntax, Languages::resolveForSub)
    }

    /** [language]（本名或别名）是否已收录。 */
    fun supports(language: String): Boolean = Languages.resolve(language) != null
}
