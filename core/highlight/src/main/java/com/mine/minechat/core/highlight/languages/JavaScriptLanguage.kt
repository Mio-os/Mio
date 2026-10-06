package com.mine.minechat.core.highlight.languages

import com.mine.minechat.core.highlight.core.Syntax
import com.mine.minechat.core.highlight.core.scoped
import com.mine.minechat.core.highlight.core.sub
import com.mine.minechat.core.highlight.core.syntax

/**
 * JavaScript 词法（规则顺序 = 优先级，自上而下）：
 * 普通串 → 模板串（`${…}` 插值走内部语法 [JS_TEMPLATE]）→ 注释（块 → 行）→ 数字
 * → 字面量 → 关键字 → 内建 → 箭头函数名（`= … =>` 左侧的名字）→ 属性访问
 * （`.` 后面的标识符）→ 类型（大写开头）→ 函数调用名（后跟 `(`）→ 多字符操作符。
 *
 * 已知退化（轻量定位下的**有意取舍**，不修）：正则字面量 `/…/` 不着色——它和除法
 * 运算无法在不解析语法树的前提下区分，误判整段除法的代价高于漏判一段正则。
 */
internal val JAVASCRIPT: Syntax = syntax("javascript", setOf("js", "jsx", "mjs", "cjs")) {
    rule("""["](?:[^"\\\n]|\\.)*["]""", "string")
    rule("""['](?:[^'\\\n]|\\.)[']""", "string")
    rule(
        """([`])([\s\S]*?)([`])""",
        scoped("string"), sub("js-template", "string"), scoped("string"),
    )
    rule("""/\*[\s\S]*?\*/""", "comment")
    rule("""//[^\n]*""", "comment")
    rule(
        """\b(?:0[xX][\da-fA-F]+|0[bB][01]+|0[oO][0-7]+|\d[\d_]*(?:\.\d[\d_]*)?)(?:[eE][+-]?\d+)?n?\b""",
        "number",
    )
    rule("""\b(?:true|false|null|undefined|NaN|Infinity)\b""", "literal")
    rule(
        """\b(?:as|async|await|break|case|catch|class|const|continue|debugger|default|delete|do|else|export|extends|finally|for|from|function|if|import|in|instanceof|let|new|of|return|static|super|switch|this|throw|try|typeof|var|void|while|with|yield)\b""",
        "keyword",
    )
    rule(
        """\b(?:console|Math|JSON|Object|Array|String|Number|Boolean|Date|Promise|Map|Set|WeakMap|WeakSet|Symbol|RegExp|Error|TypeError|window|document|globalThis|localStorage|setTimeout|setInterval|clearTimeout|clearInterval|fetch|require|module|exports|process)\b""",
        "built_in",
    )
    rule("""\w+(?=\s*=\s*(?:\([^)\n]*\)|\w+)\s*=>)""", "title.function")
    rule("""(?<=\.)\w+""", "property")
    rule("""\b[A-Z]\w*\b""", "type")
    rule("""\w+(?=\s*\()""", "title.function")
    rule("""(?:===|!==|=>|==|!=|<=|>=|&&|\|\||\?\?|\?\?=|\?\.|\.\.\.)""", "operator")
}

/**
 * JS 模板串内文（内部语法，不对外注册）：只认 `${…}` 插值段（发 subst），
 * 其余由引擎按调用方给的兜底 scope（string）着色。
 */
internal val JS_TEMPLATE: Syntax = syntax("js-template") {
    rule("""\$\{[^}\n]*\}""", "subst")
}
