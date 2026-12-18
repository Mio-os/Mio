package com.mine.mio.core.highlight.languages

import com.mine.mio.core.highlight.core.Syntax
import com.mine.mio.core.highlight.core.scoped
import com.mine.mio.core.highlight.core.syntax

// Rust 词法：注释 → 属性宏 #[…] → 原始串/普通串/字符 → 生命周期 → 宏调用 → 数字 → 字面量 → 类型声明头 → 关键字 → 基础类型 → 函数名 → 操作符。
internal val RUST: Syntax = syntax("rust", setOf("rs")) {
    multilineRule("block-comment", """/\*[\s\S]*?\*/""", """/\*""", """\*/""", "comment")
    rule("""//[^\n]*""", "comment")
    rule("""#!?\[[^\]]*\]""", "meta")
    multilineRule(
        id = "raw-string",
        fullPattern = """r(#*)"[\s\S]*?"\1""",
        openPattern = """r#*"""",
        closePattern = """"""",
        scope = "string",
        dynamicCloseRegexFor = { open ->
            val hashes = (open.length - 2).coerceAtLeast(0)
            "\"" + "#".repeat(hashes)
        },
    )
    rule("""b?["](?:[^"\\\n]|\\.)*["]""", "string")
    rule("""b?['](?:[^'\\\n]|\\.)[']""", "string")
    rule("""'[A-Za-z_]\w*\b""", "symbol")
    rule("""\b[A-Za-z_]\w*!""", "built_in")
    rule("""\b(?:0[xX][\da-fA-F_]+|0[bB][01_]+|0[oO][0-7_]+|\d[\d_]*(?:\.\d[\d_]*)?(?:[eE][+-]?\d+)?(?:[iu](?:8|16|32|64|128|size)|f(?:32|64))?)\b""", "number")
    rule("""\b(?:true|false)\b""", "literal")
    rule("""((?:struct|enum|trait|union|type)\s+)([A-Za-z_]\w*)""", scoped("keyword"), scoped("title.class"))
    rule(
        """\b(?:as|async|await|break|const|continue|crate|dyn|else|enum|extern|fn|for|if|impl|in|let|loop|match|mod|move|mut|pub|ref|return|self|Self|static|struct|super|trait|type|union|unsafe|use|where|while)\b""",
        "keyword",
    )
    rule("""\b(?:bool|char|str|i8|i16|i32|i64|i128|isize|u8|u16|u32|u64|u128|usize|f32|f64|Option|Result|Some|None|Ok|Err|String|Vec|Box|Rc|Arc)\b""", "type")
    rule("""\b[A-Z]\w*\b""", "type")
    rule("""\b[A-Za-z_]\w*(?=\s*\()""", "title.function")
    rule("""(?:==|!=|<=|>=|=>|->|::|\.\.=|\.\.|&&|\|\||<<|>>)""", "operator")
}
