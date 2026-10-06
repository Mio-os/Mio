package com.mine.minechat.core.highlight.languages

import com.mine.minechat.core.highlight.core.Syntax
import com.mine.minechat.core.highlight.core.syntax

/**
 * JSON 词法（规则顺序 = 优先级）：键（后面跟冒号的串）→ 值串 → 字面量关键字 → 数字
 * → 标点。键与值靠「后面是否跟 `:`」区分——键的串整体发 attr、值的串发 string，
 * 正是消费方配色表里两个不同色槽。
 */
internal val JSON: Syntax = syntax("json", setOf("jsonc", "json5")) {
    rule("""["](?:[^"\\\n]|\\.)*["](?=\s*:)""", "attr")
    rule("""["](?:[^"\\\n]|\\.)*["]""", "string")
    rule("""\b(?:true|false|null)\b""", "keyword")
    rule("""-?\b\d+(?:\.\d+)?(?:[eE][+-]?\d+)?\b""", "number")
    rule("""[{}\[\],:]""", "punctuation")
}
