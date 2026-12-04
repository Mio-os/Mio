package com.mine.mio.core.highlight.languages

import com.mine.mio.core.highlight.core.Emission
import com.mine.mio.core.highlight.core.Syntax
import com.mine.mio.core.highlight.core.scoped
import com.mine.mio.core.highlight.core.syntax

// Markdown 词法：围栏代码块 → 标题 → 分隔线 → 引用 → 列表项 → 图片/链接 → 行内代码 → 粗体/斜体。
// 规则保持单行或明确闭合定界符，防止流式半截输入引发回溯。
internal val MARKDOWN: Syntax = syntax("markdown", setOf("md", "mkdown", "mkd")) {
    multilineRule(
        id = "fence",
        fullPattern = """(?<!.)(`{3,}|~{3,})([^\n]*\n)([\s\S]*?)((?<=\n)\1[ \t]*(?=\n|$))""",
        openPattern = """(?<!.)(?:`{3,}|~{3,})[^\n]*""",
        closePattern = """(?<!.)`{3,}[ \t]*$""",
        scope = "string",
        openScope = "meta",
        closeScope = "meta",
        fullEmission = Emission.Groups(listOf(scoped("meta"), scoped("meta"), scoped("string"), scoped("meta"))),
        dynamicCloseRegexFor = { open ->
            val ch = open[0]
            var n = 0
            while (n < open.length && open[n] == ch) n++
            """(?<!.)$ch{$n,}[ \t]*$"""
        },
    )
    rule("""(?<!.)#{1,6}[ \t]+[^\n]+""", "section")
    rule("""(?<!.)[ \t]*(?:[-*_][ \t]*){3,}(?=\n|$)""", "meta")
    rule("""(?<!.)[ \t]*>[ \t]?[^\n]*""", "quote")
    rule("""(?<!.)([ \t]*(?:[-*+]|\d+\.)[ \t]+)""", scoped("bullet"))
    rule("""(!?\[)([^\]\n]*)(\]\()([^)\n]+)(\))""", scoped("punctuation"), scoped("string"), scoped("punctuation"), scoped("link"), scoped("punctuation"))
    rule("""`[^`\n]+`""", "string")
    rule("""\*\*[^*\n]+\*\*|__[^_\n]+__""", "strong")
    rule("""\*[^*\n]+\*|_[^_\n]+_""", "emphasis")
    rule("""https?://[^\s)\]>]+""", "link")
}
