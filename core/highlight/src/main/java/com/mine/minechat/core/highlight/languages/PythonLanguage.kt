package com.mine.minechat.core.highlight.languages

import com.mine.minechat.core.highlight.core.Syntax
import com.mine.minechat.core.highlight.core.scoped
import com.mine.minechat.core.highlight.core.sub
import com.mine.minechat.core.highlight.core.syntax

/**
 * Python 词法（规则顺序 = 优先级，自上而下）：
 * 注释 → 三引号串（含 r/b/f 前缀）→ f-string（插值内文走内部语法 [PYTHON_FSTRING]）
 * → 普通串 → 数字 → 字面量 → 关键字 → 内建 → 装饰器 → 类型（大写开头标识符）
 * → 函数名（后跟 `(` 的标识符）→ 多字符操作符。
 *
 * 参数表不着色（普通文本色）；未闭合串在流式期落回纯文本，闭合后自然着色。
 */
internal val PYTHON: Syntax = syntax("python", setOf("py", "gyp", "ipython")) {
    rule("""#[^\n]*""", "comment")
    rule("""(?:[fFrRbB]{0,3})["]{3}[\s\S]*?["]{3}""", "string")
    rule("""(?:[fFrRbB]{0,3})[']{3}[\s\S]*?[']{3}""", "string")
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

/**
 * f-string 内文（内部语法，不对外注册）：只认插值段 `{…}`（发 subst），
 * 其余由引擎按调用方给的兜底 scope（string）着色。
 */
internal val PYTHON_FSTRING: Syntax = syntax("python-fstring") {
    rule("""\{[^}\n]*\}""", "subst")
}
