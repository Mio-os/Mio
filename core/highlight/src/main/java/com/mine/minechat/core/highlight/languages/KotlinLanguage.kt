package com.mine.minechat.core.highlight.languages

import com.mine.minechat.core.highlight.core.Syntax
import com.mine.minechat.core.highlight.core.scoped
import com.mine.minechat.core.highlight.core.sub
import com.mine.minechat.core.highlight.core.syntax

/**
 * Kotlin 词法（规则顺序 = 优先级，自上而下）：
 * 注释（块 → 行）→ 三引号原始串 → 普通串（`$` 插值内文走内部语法 [KOTLIN_TEMPLATE]）
 * → 字符字面量 → 数字 → 字面量 → 类声明头（`class X` 拆成关键字 + title.class，必须排在
 * 普通关键字前，否则名字吃不到上下文）→ 关键字 → 注解 → 类型（大写开头标识符）
 * → 函数名（后跟 `(`）→ 多字符操作符。
 */
internal val KOTLIN: Syntax = syntax("kotlin", setOf("kt", "kts")) {
    rule("""/\*[\s\S]*?\*/""", "comment")
    rule("""//[^\n]*""", "comment")
    rule("""["]{3}[\s\S]*?["]{3}""", "string")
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

/**
 * Kotlin 字符串模板内文（内部语法，不对外注册）：`${…}` 与 `$name` 发 variable；
 * 其余由引擎按调用方给的兜底 scope（string）着色。`(?<!\\)` 排除被转义的 `\$`。
 */
internal val KOTLIN_TEMPLATE: Syntax = syntax("kotlin-template") {
    rule("""(?<!\\)\$\{[^}\n]*\}""", "variable")
    rule("""(?<!\\)\$[A-Za-z_]\w*""", "variable")
}
