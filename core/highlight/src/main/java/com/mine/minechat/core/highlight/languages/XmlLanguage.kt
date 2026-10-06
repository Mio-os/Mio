package com.mine.minechat.core.highlight.languages

import com.mine.minechat.core.highlight.core.Syntax
import com.mine.minechat.core.highlight.core.scoped
import com.mine.minechat.core.highlight.core.sub
import com.mine.minechat.core.highlight.core.syntax

/**
 * XML 词法（规则顺序 = 优先级，自上而下）：
 * 注释 → CDATA → `<script>` **整块**（开合标签发 tag，内文走 [JAVASCRIPT] 子语言——
 * 结构性判定，不做旧引擎那套 relevance 竞争）→ DOCTYPE / XML 声明 → 开闭标签头
 * （`<` 或 `</` + 名字）→ 属性名（后跟 `=` 的标识符）→ 属性值（带引号串）→ 实体
 * → 收尾 `>` / `/>`。
 *
 * 已知退化（与旧引擎行为基线一致）：`<style>` 内文不着色（css 未收录）；
 * 流式期 `<script>` 未闭合时整块退普通标签着色，闭合后内文才按 JS 着色。
 */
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
