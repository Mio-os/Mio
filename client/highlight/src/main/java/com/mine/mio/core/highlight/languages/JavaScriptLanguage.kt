package com.mine.mio.core.highlight.languages

import com.mine.mio.core.highlight.core.Emission
import com.mine.mio.core.highlight.core.Syntax
import com.mine.mio.core.highlight.core.scoped
import com.mine.mio.core.highlight.core.sub
import com.mine.mio.core.highlight.core.syntax

// JavaScript 词法：字符串（模板串插值走内部语法）→ 注释 → 数字/字面量 → 关键字 → 内建
// → 函数名/属性/类型/操作符，规则顺序即优先级。有意取舍：正则字面量不着色。
internal val JAVASCRIPT: Syntax = syntax("javascript", setOf("js", "jsx", "mjs", "cjs")) {
    rule("""["](?:[^"\\\n]|\\.)*["]""", "string")
    rule("""['](?:[^'\\\n]|\\.)*[']""", "string")
    multilineRule(
        id = "template",
        fullPattern = """([`])((?:[^`\\]|\\[\s\S])*)([`])""",
        openPattern = """`""",
        closePattern = """`""",
        scope = "string",
        subLanguage = "js-template",
        allowEscapeInClose = true,
        fullEmission = Emission.Groups(listOf(scoped("string"), sub("js-template", "string"), scoped("string"))),
    )
    multilineRule("block-comment", """/\*[\s\S]*?\*/""", """/\*""", """\*/""", "comment")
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

// JS 模板串内文（内部语法，不对外注册）：只认 ${…} 插值段发 subst，其余按兜底 scope（string）着色。
internal val JS_TEMPLATE: Syntax = syntax("js-template") {
    rule("""\$\{[^}\n]*\}""", "subst")
}
