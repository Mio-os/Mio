package com.mine.mio.core.highlight.languages

import com.mine.mio.core.highlight.core.Syntax
import com.mine.mio.core.highlight.core.scoped
import com.mine.mio.core.highlight.core.sub
import com.mine.mio.core.highlight.core.syntax

// Python 词法：注释 → 各类字符串（f-string 插值走内部语法）→ 数字 → 字面量 → 关键字
// → 内建 → 装饰器 → 类型 → 函数名 → 多字符操作符，规则顺序即优先级。
internal val PYTHON: Syntax = syntax("python", setOf("py", "gyp", "ipython")) {
    rule("""#[^\n]*""", "comment")
    multilineRule(
        id = "triple-dq",
        fullPattern = """(?:[fFrRbB]{0,3})["]{3}[\s\S]*?["]{3}""",
        openPattern = """(?:[fFrRbB]{0,3})["]{3}""",
        closePattern = """["]{3}""",
        scope = "string",
        allowEscapeInClose = true,
    )
    multilineRule(
        id = "triple-sq",
        fullPattern = """(?:[fFrRbB]{0,3})[']{3}[\s\S]*?[']{3}""",
        openPattern = """(?:[fFrRbB]{0,3})[']{3}""",
        closePattern = """[']{3}""",
        scope = "string",
        allowEscapeInClose = true,
    )
    rule(
        """([fF]["])((?:[^"\\\n]|\\.)*)(["])""",
        scoped("string"), sub("python-fstring", "string"), scoped("string"),
    )
    rule(
        """([fF]['])((?:[^'\\\n]|\\.)*)(['])""",
        scoped("string"), sub("python-fstring", "string"), scoped("string"),
    )
    rule("""["](?:[^"\\\n]|\\.)*["]""", "string")
    rule("""['](?:[^'\\\n]|\\.)*[']""", "string")
    rule("""\b(?:0[xX][\da-fA-F_]+|\d[\d_]*(?:\.\d[\d_]*)?)(?:[eE][+-]?\d+)?\b""", "number")
    rule("""\b(?:None|True|False|Ellipsis|NotImplemented)\b""", "literal")
    rule(
        """\b(?:and|as|assert|async|await|break|class|continue|def|del|elif|else|except|finally|for|from|global|if|import|in|is|lambda|match|case|nonlocal|not|or|pass|raise|return|try|while|with|yield)\b""",
        "keyword",
    )
    rule(
        """\b(?:abs|all|any|bin|bool|bytes|callable|chr|dict|dir|enumerate|filter|float|format|frozenset|getattr|hasattr|hex|id|input|int|isinstance|issubclass|iter|len|list|map|max|min|next|object|oct|open|ord|pow|print|range|repr|reversed|round|set|setattr|sorted|str|sum|super|tuple|type|zip)\b""",
        "built_in",
    )
    rule("""@\w[\w.]*""", "meta")
    rule("""\b[A-Z]\w*\b""", "type")
    rule("""\w+(?=\s*\()""", "title.function")
    rule("""(?:==|!=|<=|>=|<>|:=|->|\*\*|//|\*=|//=|\*\*=)""", "operator")
}

// f-string 内文（内部语法，不对外注册）：只认插值段 {…} 发 subst，其余按兜底 scope（string）着色。
internal val PYTHON_FSTRING: Syntax = syntax("python-fstring") {
    rule("""\{[^}\n]*\}""", "subst")
}
