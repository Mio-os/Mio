package com.mine.mio.core.highlight.languages

import com.mine.mio.core.highlight.core.Syntax
import com.mine.mio.core.highlight.core.scoped
import com.mine.mio.core.highlight.core.syntax

// Go 词法：注释 → 原始串/普通串/rune → 数字 → 字面量 → type/func 声明头 → 关键字 → 内建类型/函数 → 函数名 → 操作符。
internal val GO: Syntax = syntax("go", setOf("golang")) {
    multilineRule("block-comment", """/\*[\s\S]*?\*/""", """/\*""", """\*/""", "comment")
    rule("""//[^\n]*""", "comment")
    multilineRule("raw-string", """`[^`]*`""", """`""", """`""", "string")
    rule("""["](?:[^"\\\n]|\\.)*["]|['](?:[^'\\\n]|\\.)[']""", "string")
    rule("""\b(?:0[xX][\da-fA-F_]+|0[bB][01_]+|0[oO][0-7_]+|\d[\d_]*(?:\.\d[\d_]*)?(?:[eE][+-]?\d+)?i?)\b""", "number")
    rule("""\b(?:true|false|nil|iota)\b""", "literal")
    rule("""(type\s+)([A-Za-z_]\w*)""", scoped("keyword"), scoped("title.class"))
    rule(
        """\b(?:break|case|chan|const|continue|default|defer|else|fallthrough|for|func|go|goto|if|import|interface|map|package|range|return|select|struct|switch|type|var)\b""",
        "keyword",
    )
    rule(
        """\b(?:any|bool|byte|comparable|complex64|complex128|error|float32|float64|int|int8|int16|int32|int64|rune|string|uint|uint8|uint16|uint32|uint64|uintptr)\b""",
        "type",
    )
    rule("""\b(?:append|cap|clear|close|complex|copy|delete|imag|len|make|max|min|new|panic|print|println|real|recover)\b""", "built_in")
    rule("""\b[A-Za-z_]\w*(?=\s*\()""", "title.function")
    rule("""(?:==|!=|<=|>=|:=|<-|&&|\|\||<<|>>|\.\.\.)""", "operator")
}
