package com.mine.mio.core.highlight.languages

import com.mine.mio.core.highlight.core.Emission
import com.mine.mio.core.highlight.core.Syntax
import com.mine.mio.core.highlight.core.scoped
import com.mine.mio.core.highlight.core.sub
import com.mine.mio.core.highlight.core.syntax

// Bash / Shell 词法：shebang → 注释 → 单引号/双引号串（双引号内变量走内部子语法）→ 变量 → 赋值键
// → 关键字 → 常见内建命令 → 命令行选项 → 数字 → 重定向/逻辑操作符。
internal val BASH: Syntax = syntax("bash", setOf("sh", "shell", "zsh")) {
    rule("""(?<!.)#![^\n]*""", "meta")
    rule("""#[^\n]*""", "comment")
    multilineRule("single-quote", """'[^']*'""", """'""", """'""", "string")
    multilineRule(
        id = "double-quote",
        fullPattern = """(["])((?:[^"\\]|\\.)*)(["])""",
        openPattern = """"""",
        closePattern = """"""",
        scope = "string",
        subLanguage = "bash-string",
        allowEscapeInClose = true,
        fullEmission = Emission.Groups(listOf(scoped("string"), sub("bash-string", "string"), scoped("string"))),
    )
    rule("""\$\{[^}\n]*\}|\$[A-Za-z_]\w*|\$[0-9?#@*$!-]""", "variable")
    rule("""\b([A-Za-z_]\w*)(=)""", scoped("attr"), scoped("operator"))
    rule(
        """\b(?:if|then|else|elif|fi|for|while|until|do|done|in|case|esac|function|select|time|coproc)\b""",
        "keyword",
    )
    rule(
        """\b(?:echo|printf|cd|pwd|ls|cat|grep|sed|awk|find|xargs|export|unset|local|readonly|declare|typeset|return|exit|shift|source|eval|exec|set|trap|read|test|true|false)\b""",
        "built_in",
    )
    rule("""(?<=[\s(])--?[A-Za-z0-9][\w-]*""", "attr")
    rule("""\b\d+\b""", "number")
    rule("""(?:&&|\|\||;;|<<-|<<|>>|2>&1|[|&<>])""", "operator")
}

// Bash 双引号内文（内部语法，不对外注册）：${…} 与 $VAR 发 variable，其余保持 string。
internal val BASH_STRING: Syntax = syntax("bash-string") {
    rule("""(?<!\\)\$\{[^}\n]*\}""", "variable")
    rule("""(?<!\\)\$[A-Za-z_]\w*""", "variable")
}
