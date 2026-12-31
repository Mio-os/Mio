package com.mine.mio.core.highlight.languages

import com.mine.mio.core.highlight.core.Emission
import com.mine.mio.core.highlight.core.Syntax
import com.mine.mio.core.highlight.core.scoped
import com.mine.mio.core.highlight.core.sub
import com.mine.mio.core.highlight.core.syntax

// XML / HTML 词法：注释 → CDATA → <script>（JS 子语言）→ <style>（CSS 子语言）→ 声明 → 标签头
// → 属性名/值 → 实体 → 收尾，规则顺序即优先级。
internal val XML: Syntax = syntax(
    "xml",
    setOf("html", "htm", "xhtml", "rss", "atom", "xjb", "xsd", "xsl", "plist", "wsf", "svg"),
) {
    multilineRule("xml-comment", """<!--[\s\S]*?-->""", """<!--""", """-->""", "comment")
    multilineRule("cdata", """<!\[CDATA\[[\s\S]*?\]\]>""", """<!\[CDATA\[""", """\]\]>""", "string")
    multilineRule(
        id = "script",
        fullPattern = """(<script\b[^>]*>)([\s\S]*?)(</script[^>]*>)""",
        openPattern = """<script\b[^>]*>""",
        closePattern = """</script[^>]*>""",
        scope = null,
        subLanguage = "javascript",
        openScope = "tag",
        closeScope = "tag",
        fullEmission = Emission.Groups(listOf(scoped("tag"), sub("javascript"), scoped("tag"))),
    )
    multilineRule(
        id = "style",
        fullPattern = """(<style\b[^>]*>)([\s\S]*?)(</style[^>]*>)""",
        openPattern = """<style\b[^>]*>""",
        closePattern = """</style[^>]*>""",
        scope = null,
        subLanguage = "css",
        openScope = "tag",
        closeScope = "tag",
        fullEmission = Emission.Groups(listOf(scoped("tag"), sub("css"), scoped("tag"))),
    )
    rule("""<!DOCTYPE[^>]*>""", "meta")
    multilineRule("pi", """<\?[\s\S]*?\?>""", """<\?""", """\?>""", "meta")
    rule("""(</?)([\w:.-]+)""", scoped("tag"), scoped("name"))
    rule("""[\w:.-]+(?=\s*=)""", "attr")
    rule("""["][^"]*["]|['][^']*[']""", "string")
    rule("""&\w+;|&#\d+;|&#x[0-9a-fA-F]+;""", "symbol")
    rule("""/?>""", "tag")
}
