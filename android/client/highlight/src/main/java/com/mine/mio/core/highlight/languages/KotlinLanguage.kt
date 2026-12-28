package com.mine.mio.core.highlight.languages

import com.mine.mio.core.highlight.core.Syntax
import com.mine.mio.core.highlight.core.scoped
import com.mine.mio.core.highlight.core.sub
import com.mine.mio.core.highlight.core.syntax

// Kotlin 词法：注释 → 字符串（$ 插值内文走内部语法）→ 字符/数字/字面量 → 类声明头
// → 关键字 → 注解 → 类型 → 函数名 → 多字符操作符，规则顺序即优先级。
internal val KOTLIN: Syntax = syntax("kotlin", setOf("kt", "kts")) {
    multilineRule("block-comment", """/\*[\s\S]*?\*/""", """/\*""", """\*/""", "comment")
    rule("""//[^\n]*""", "comment")
    multilineRule("raw-string", """["]{3}[\s\S]*?["]{3}""", """["]{3}""", """["]{3}""", "string")
    rule(
        """(["])((?:[^"\\\n]|\\.)*)(["])""",
        scoped("string"), sub("kotlin-template", "string"), scoped("string"),
    )
    rule("""['](?:[^'\\\n]|\\.)[']""", "string")
    rule("""\b(?:0[xX][\da-fA-F_]+|\d[\d_]*(?:\.\d[\d_]*)?)(?:[eE][+-]?\d+)?[fFlL]?\b""", "number")
    rule("""\b(?:true|false|null)\b""", "keyword")
    rule(
        """((?:class|object|interface)\s+)(\w+)""",
        scoped("keyword"), scoped("title.class"),
    )
    rule(
        """\b(?:as|break|by|catch|companion|const|constructor|continue|crossinline|data|do|dynamic|else|enum|expect|actual|external|finally|for|fun|if|import|in|infix|init|inline|interface|internal|is|lateinit|noinline|object|open|operator|out|override|package|private|protected|public|reified|return|sealed|super|suspend|tailrec|this|throw|try|typealias|val|var|vararg|when|where|while)\b""",
        "keyword",
    )
    rule("""@\w+""", "meta")
    rule("""\b[A-Z]\w*\b""", "type")
    rule("""\w+(?=\s*\()""", "title.function")
    rule("""(?:===|!==|==|!=|<=|>=|->|\.\.|::|&&|\|\||\?:|\?\.)""", "operator")
}

// Kotlin 字符串模板内文（内部语法，不对外注册）：${…} 与 $name 发 variable，其余按兜底 scope（string）着色。
internal val KOTLIN_TEMPLATE: Syntax = syntax("kotlin-template") {
    rule("""(?<!\\)\$\{[^}\n]*\}""", "variable")
    rule("""(?<!\\)\$[A-Za-z_]\w*""", "variable")
}
