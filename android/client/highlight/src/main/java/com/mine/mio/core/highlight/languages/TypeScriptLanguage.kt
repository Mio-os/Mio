package com.mine.mio.core.highlight.languages

import com.mine.mio.core.highlight.core.Emission
import com.mine.mio.core.highlight.core.Syntax
import com.mine.mio.core.highlight.core.scoped
import com.mine.mio.core.highlight.core.sub
import com.mine.mio.core.highlight.core.syntax

// TypeScript 词法：复用 js-template 内部子语法，在 JS 基础上补齐 TS 类型关键字、原始类型与装饰器。
internal val TYPESCRIPT: Syntax = syntax("typescript", setOf("ts", "tsx", "mts", "cts")) {
    multilineRule("block-comment", """/\*[\s\S]*?\*/""", """/\*""", """\*/""", "comment")
    rule("""//[^\n]*""", "comment")
    multilineRule(
        id = "template",
        fullPattern = """(`)((?:[^`\\]|\\.)*)(`)""",
        openPattern = """`""",
        closePattern = """`""",
        scope = "string",
        subLanguage = "js-template",
        allowEscapeInClose = true,
        fullEmission = Emission.Groups(listOf(scoped("string"), sub("js-template", "string"), scoped("string"))),
    )
    rule("""["](?:[^"\\\n]|\\.)*["]|['](?:[^'\\\n]|\\.)*[']""", "string")
    rule("""\b(?:0[xX][\da-fA-F_]+|0[bB][01_]+|0[oO][0-7_]+|\d[\d_]*(?:\.\d[\d_]*)?(?:[eE][+-]?\d+)?n?)\b""", "number")
    rule("""\b(?:true|false|null|undefined)\b""", "literal")
    rule("""((?:class|interface|type|enum|namespace)\s+)([A-Za-z_$][\w$]*)""", scoped("keyword"), scoped("title.class"))
    rule(
        """\b(?:abstract|as|asserts|async|await|break|case|catch|class|const|continue|debugger|declare|default|delete|do|else|enum|export|extends|finally|for|from|function|get|if|implements|import|in|infer|instanceof|interface|is|keyof|let|module|namespace|new|of|override|private|protected|public|readonly|return|satisfies|set|static|super|switch|this|throw|try|type|typeof|var|void|while|with|yield)\b""",
        "keyword",
    )
    rule("""\b(?:any|bigint|boolean|never|number|object|string|symbol|unknown)\b""", "type")
    rule("""@[A-Za-z_$][\w$]*""", "meta")
    rule("""\b(?:console|Math|JSON|Object|Array|String|Number|Boolean|Promise|Map|Set|Record|Partial|Required|Readonly|Pick|Omit|Date|Error|RegExp)\b""", "built_in")
    rule("""\b([A-Za-z_$][\w$]*)(?=\s*=\s*(?:async\s+)?(?:\([^)]*\)|[A-Za-z_$][\w$]*)\s*=>)""", "title.function")
    rule("""\b[A-Za-z_$][\w$]*(?=\s*(?:<[^>\n]+>)?\s*\()""", "title.function")
    rule("""(\.)([A-Za-z_$][\w$]*)""", scoped("punctuation"), scoped("property"))
    rule("""\b[A-Z]\w*\b""", "type")
    rule("""(?:===|!==|==|!=|<=|>=|=>|\.\.\.|&&|\|\||\?\?|\?\.)""", "operator")
}
