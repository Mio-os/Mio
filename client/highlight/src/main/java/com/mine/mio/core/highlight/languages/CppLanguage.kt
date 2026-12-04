package com.mine.mio.core.highlight.languages

import com.mine.mio.core.highlight.core.Syntax
import com.mine.mio.core.highlight.core.scoped
import com.mine.mio.core.highlight.core.syntax

// C / C++ 词法：注释 → 预处理指令 → 字符串/字符 → 数字 → 字面量 → 类/结构体声明头 → 关键字 → 常见类型 → 函数名 → 操作符。
internal val CPP: Syntax = syntax("cpp", setOf("c", "cc", "cxx", "c++", "h", "hh", "hpp", "hxx")) {
    multilineRule("block-comment", """/\*[\s\S]*?\*/""", """/\*""", """\*/""", "comment")
    rule("""//[^\n]*""", "comment")
    rule("""(?<!.)[ \t]*#\s*\w+[^\n]*""", "meta")
    rule("""(?:u8|u|U|L)?["](?:[^"\\\n]|\\.)*["]|(?:u8|u|U|L)?['](?:[^'\\\n]|\\.)[']""", "string")
    rule("""\b(?:0[xX][\da-fA-F']+|\d[\d']*(?:\.\d[\d']*)?(?:[eE][+-]?\d+)?[uUlLfF]*)\b""", "number")
    rule("""\b(?:true|false|nullptr|NULL)\b""", "literal")
    rule("""((?:class|struct|enum(?:\s+class)?|union|namespace)\s+)([A-Za-z_]\w*)""", scoped("keyword"), scoped("title.class"))
    rule(
        """\b(?:alignas|alignof|asm|auto|break|case|catch|class|concept|const|consteval|constexpr|constinit|const_cast|continue|co_await|co_return|co_yield|decltype|default|delete|do|dynamic_cast|else|enum|explicit|export|extern|final|for|friend|goto|if|inline|mutable|namespace|new|noexcept|operator|override|private|protected|public|register|reinterpret_cast|requires|return|sizeof|static|static_assert|static_cast|struct|switch|template|this|thread_local|throw|try|typedef|typeid|typename|union|using|virtual|volatile|while)\b""",
        "keyword",
    )
    rule(
        """\b(?:bool|char|char8_t|char16_t|char32_t|double|float|int|long|short|signed|unsigned|void|wchar_t|size_t|ssize_t|ptrdiff_t|int8_t|int16_t|int32_t|int64_t|uint8_t|uint16_t|uint32_t|uint64_t|std|string|vector|map|unordered_map|set|unique_ptr|shared_ptr|optional)\b""",
        "type",
    )
    rule("""\b[A-Za-z_]\w*(?=\s*\()""", "title.function")
    rule("""(?:==|!=|<=|>=|->|::|&&|\|\||<<|>>|\.\.\.)""", "operator")
}
