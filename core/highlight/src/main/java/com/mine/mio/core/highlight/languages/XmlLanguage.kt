package com.mine.mio.core.highlight.languages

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
    rule("""<!--[\s\S]*?-->""", "comment")
    rule("""<!\[CDATA\[[\s\S]*?\]\]>""", "string")
    rule(
        """(<script\b[^>]*>)([\s\S]*?)(</script[^>]*>)""",
        scoped("tag"), sub("javascript"), scoped("tag"),
    )
    rule(
        """(<style\b[^>]*>)([\s\S]*?)(</style[^>]*>)""",
        scoped("tag"), sub("css"), scoped("tag"),
    )
    rule("""<!DOCTYPE[^>]*>""", "meta")
    rule("""<\?[\s\S]*?\?>""", "meta")
    rule("""(</?)([\w:.-]+)""", scoped("tag"), scoped("name"))
    rule("""[\w:.-]+(?=\s*=)""", "attr")
    rule("""["][^"]*["]|['][^']*[']""", "string")
    rule("""&\w+;|&#\d+;|&#x[0-9a-fA-F]+;""", "symbol")
    rule("""/?>""", "tag")
}
