package com.mine.mio.core.highlight.languages

import com.mine.mio.core.highlight.core.Syntax
import com.mine.mio.core.highlight.core.scoped
import com.mine.mio.core.highlight.core.syntax

// YAML 词法：文档起止标记 → 注释 → 锚点/别名 → 显式标签 → 列表横杠 → 键名 → 字符串 → 字面量 → 数字 → 标点。
internal val YAML: Syntax = syntax("yaml", setOf("yml")) {
    rule("""(?<!.)(?:---|\.\.\.)(?=[ \t]*(?:\n|$))""", "meta")
    rule("""(?<![^\s])#[^\n]*""", "comment")
    rule("""[&*][A-Za-z0-9_.-]+""", "symbol")
    rule("""!!?[A-Za-z0-9_./:-]+""", "type")
    rule("""(?<!.)([ \t]*-[ \t]+)""", scoped("bullet"))
    rule("""(?<!.)([ \t]*)([A-Za-z0-9_.-]+|"(?:[^"\\\n]|\\.)*"|'(?:[^'\n]|'')*')([ \t]*:(?=[ \t]|\n|$))""", scoped("punctuation"), scoped("attr"), scoped("punctuation"))
    rule("""["](?:[^"\\\n]|\\.)*["]|'(?:[^'\n]|'')*'""", "string")
    rule("""\b(?:true|false|yes|no|on|off|null|~)\b""", "literal")
    rule("""-?\b(?:0[xX][\da-fA-F]+|0[oO][0-7]+|\d+(?:\.\d+)?(?:[eE][+-]?\d+)?)\b""", "number")
    rule("""[|>][+-]?""", "operator")
    rule("""[\[\]{},]""", "punctuation")
}
