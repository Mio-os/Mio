package com.mine.mio.core.highlight.languages

import com.mine.mio.core.highlight.core.Syntax
import com.mine.mio.core.highlight.core.scoped
import com.mine.mio.core.highlight.core.syntax

// CSS / SCSS 词法：注释 → 字符串 → @规则 → !important → 变量 → 颜色与带单位数值 → 属性名 → 伪类/类/ID 选择器 → 函数 → 标点。
internal val CSS: Syntax = syntax("css", setOf("scss", "less")) {
    multilineRule("block-comment", """/\*[\s\S]*?\*/""", """/\*""", """\*/""", "comment")
    rule("""//[^\n]*""", "comment")
    rule("""["](?:[^"\\\n]|\\.)*["]|['](?:[^'\\\n]|\\.)*[']""", "string")
    rule("""@[A-Za-z-]+""", "keyword")
    rule("""!important\b""", "meta")
    rule("""--[A-Za-z0-9_-]+|\$[A-Za-z0-9_-]+""", "variable")
    rule("""#(?:[0-9a-fA-F]{3,4}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})\b""", "number")
    rule("""-?(?:\d+\.\d+|\d+|\.\d+)(?:%|px|rem|em|vh|vw|vmin|vmax|ch|ex|dp|sp|deg|rad|turn|ms|s|fr)?\b""", "number")
    rule("""([A-Za-z-]+)(\s*:(?!:))""", scoped("attribute"), scoped("punctuation"))
    rule("""(?:::?[A-Za-z-]+)""", "selector-pseudo")
    rule("""\.[A-Za-z_-][A-Za-z0-9_-]*""", "selector-class")
    rule("""#[A-Za-z_-][A-Za-z0-9_-]*""", "selector-id")
    rule("""\b[A-Za-z-]+(?=\()""", "built_in")
    rule("""[{};,()>]""", "punctuation")
}
