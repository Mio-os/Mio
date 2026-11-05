package com.mine.minechat.core.highlight.languages

import com.mine.minechat.core.highlight.core.Syntax
import com.mine.minechat.core.highlight.core.syntax

// JSON 词法：键（后跟冒号的串）发 attr，值串发 string，规则顺序即优先级。
internal val JSON: Syntax = syntax("json", setOf("jsonc", "json5")) {
    rule("""["](?:[^"\\\n]|\\.)*["](?=\s*:)""", "attr")
    rule("""["](?:[^"\\\n]|\\.)*["]""", "string")
    rule("""\b(?:true|false|null)\b""", "keyword")
    rule("""-?\b\d+(?:\.\d+)?(?:[eE][+-]?\d+)?\b""", "number")
    rule("""[{}\[\],:]""", "punctuation")
}
