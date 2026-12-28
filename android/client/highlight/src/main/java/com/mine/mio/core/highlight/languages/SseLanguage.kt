package com.mine.mio.core.highlight.languages

import com.mine.mio.core.highlight.core.Syntax
import com.mine.mio.core.highlight.core.scoped
import com.mine.mio.core.highlight.core.sub
import com.mine.mio.core.highlight.core.syntax

// SSE / JSON 抓包原始报文词法：专供网络抓包原始查看器（兼顾 SSE 事件流与裸 JSON 行）。
// - `:comment` 整行注释
// - `data: <json>` 前缀关键字 + 载荷走 sse-json 子语法（保留 boolean 与 null 区分着色）
// - `event:/id:/retry: <val>` 前缀关键字 + 字符串值
// - 其余非 SSE 行直接按 sse-json 着色，使单行/多行 JSON 请求体与 SSE 响应流共用同一入口。
internal val SSE: Syntax = syntax("sse") {
    rule("""(?<!.):[^\n]*""", "comment")
    rule("""(?<!.)(data:)[ \t]*([^\n]*)""", scoped("keyword"), sub("sse-json"))
    rule("""(?<!.)(event:|id:|retry:)[ \t]*([^\n]*)""", scoped("keyword"), scoped("string"))
    rule("""["](?:[^"\\\n]|\\.)*["](?=\s*:)""", "property")
    rule("""["](?:[^"\\\n]|\\.)*["]""", "string")
    rule("""\b(?:true|false)\b""", "boolean")
    rule("""\bnull\b""", "keyword")
    rule("""-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?""", "number")
    rule("""[{}\[\],:]""", "punctuation")
}

// SSE data 载荷用 JSON 内部子语法（不对外部注册）：区分 boolean 与 null 颜色。
internal val SSE_JSON: Syntax = syntax("sse-json") {
    rule("""["](?:[^"\\\n]|\\.)*["](?=\s*:)""", "property")
    rule("""["](?:[^"\\\n]|\\.)*["]""", "string")
    rule("""\b(?:true|false)\b""", "boolean")
    rule("""\bnull\b""", "keyword")
    rule("""-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?""", "number")
    rule("""[{}\[\],:]""", "punctuation")
}
