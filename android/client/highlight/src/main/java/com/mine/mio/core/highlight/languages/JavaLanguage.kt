package com.mine.mio.core.highlight.languages

import com.mine.mio.core.highlight.core.Syntax
import com.mine.mio.core.highlight.core.scoped
import com.mine.mio.core.highlight.core.syntax

// Java 词法：块/行注释 → 文本块 → 字符串/字符 → 数字 → 字面量 → 类/接口/记录声明头 → 关键字 → 注解 → 类型 → 函数名 → 操作符。
internal val JAVA: Syntax = syntax("java", setOf("jsp")) {
    multilineRule("block-comment", """/\*[\s\S]*?\*/""", """/\*""", """\*/""", "comment")
    rule("""//[^\n]*""", "comment")
    multilineRule("text-block", """["]{3}[\s\S]*?["]{3}""", """["]{3}""", """["]{3}""", "string")
    rule("""["](?:[^"\\\n]|\\.)*["]|['](?:[^'\\\n]|\\.)[']""", "string")
    rule("""\b(?:0[xX][\da-fA-F_]+|0[bB][01_]+|\d[\d_]*(?:\.\d[\d_]*)?(?:[eE][+-]?\d+)?[fFdDlL]?)\b""", "number")
    rule("""\b(?:true|false|null)\b""", "literal")
    rule("""((?:class|interface|enum|record)\s+)([A-Za-z_$][\w$]*)""", scoped("keyword"), scoped("title.class"))
    rule(
        """\b(?:abstract|assert|boolean|break|byte|case|catch|char|class|const|continue|default|do|double|else|enum|extends|final|finally|float|for|if|implements|import|instanceof|int|interface|long|native|new|non-sealed|package|permits|private|protected|public|record|return|sealed|short|static|strictfp|super|switch|synchronized|this|throw|throws|transient|try|var|void|volatile|while|yield)\b""",
        "keyword",
    )
    rule("""@[A-Za-z_]\w*""", "meta")
    rule("""\b[A-Z]\w*\b""", "type")
    rule("""\b[A-Za-z_$][\w$]*(?=\s*\()""", "title.function")
    rule("""(?:==|!=|<=|>=|->|::|&&|\|\||<<|>>|>>>)""", "operator")
}
