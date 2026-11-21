package com.mine.minechat.core.highlight.languages

import com.mine.minechat.core.highlight.core.Syntax
import com.mine.minechat.core.highlight.core.scoped
import com.mine.minechat.core.highlight.core.sub
import com.mine.minechat.core.highlight.core.syntax

// XML 词法：注释 → CDATA → <script> 整块（内文走 JS 子语言）→ 声明 → 标签头
// → 属性名/值 → 实体 → 收尾，规则顺序即优先级。有意取舍：<style> 内文不着色（css 未收录）。
internal val XML: Syntax = syntax(
    "xml",
    setOf("html", "xhtml", "rss", "atom", "xjb", "xsd", "xsl", "plist", "wsf", "svg"),
) {
    rule("""<!--[\s\S]*?-->""", "comment")
    rule("""<!\[CDATA\[[\s\S]*?\]\]>""", "string")
    rule(
        """(<script\b[^>]*>)([\s\S]*?)(</script[^>]*>)""",
        scoped("tag"), sub("javascript"), scoped("tag"),
    )
    rule("""<!DOCTYPE[^>]*>""", "meta")
    rule("""<\?[\s\S]*?\?>""", "meta")
    rule("""(</?)([\w:.-]+)""", scoped("tag"), scoped("name"))
    rule("""[\w:.-]+(?=\s*=)""", "attr")
    rule("""["][^"]*["]|['][^']*[']""", "string")
    rule("""&\w+;|&#\d+;|&#x[0-9a-fA-F]+;""", "symbol")
    rule("""/?>""", "tag")
}
