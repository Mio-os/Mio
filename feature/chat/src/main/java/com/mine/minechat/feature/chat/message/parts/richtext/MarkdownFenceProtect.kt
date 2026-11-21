package com.mine.minechat.feature.chat.message.parts.richtext

// CommonMark "type 6" HTML 块名册：行首 `<名册标签` 后接空白 / `>` / 行尾即开启，
// **止于空行**，块内一切都是裸 HTML。type 1 的 raw-text 四件（script/pre/style/textarea）刻意不入本表。
private val HtmlBlockSwallowTags = setOf(
    "address", "article", "aside", "base", "basefont", "blockquote", "body", "caption", "center",
    "col", "colgroup", "dd", "details", "dialog", "dir", "div", "dl", "dt", "fieldset", "figcaption",
    "figure", "footer", "form", "frame", "frameset", "h1", "h2", "h3", "h4", "h5", "h6", "head",
    "header", "hr", "html", "iframe", "legend", "li", "link", "main", "menu", "menuitem", "nav",
    "noframes", "ol", "optgroup", "option", "p", "param", "section", "source", "summary", "table",
    "tbody", "td", "tfoot", "th", "thead", "title", "tr", "track", "ul",
)

// CommonMark "type 1" raw-text 引导标签：块止于自身闭合标签，不参与「吞围栏」判定。
private val HtmlRawTextTags = setOf("script", "pre", "style", "textarea")

// 围栏行保护：在会被「止于空行」的 HTML 块吞掉的围栏行前补一个空行，使整份 HTML 文档正常装进代码块。
// 围栏内与 raw-text 块内原样透传，绝不改动代码内容；纯函数、JVM 可测。
internal fun protectFenceLines(content: String): String {
    if (!content.contains("```") && !content.contains("~~~")) return content
    val lines = content.split('\n')
    val out = ArrayList<String>(lines.size + 4)
    var fenceRun: String? = null // 非空 = 围栏已开（存开启围栏的标记串，含长度与字符）
    var rawTag: String? = null // 非空 = 处于未闭合的 type 1 raw-text 块内
    var htmlBlock = false
    for (line in lines) {
        val trimmed = line.trimStart()
        val indent = line.length - trimmed.length
        if (rawTag != null) {
            if (trimmed.contains("</$rawTag", ignoreCase = true)) rawTag = null
            out.add(line)
            continue
        }
        val run = fenceMarker(trimmed)
        if (fenceRun != null) {
            // 围栏内：只判闭合，内容一律原样
            if (run != null && run[0] == fenceRun[0] && run.length >= fenceRun.length &&
                trimmed.trimEnd() == run
            ) {
                fenceRun = null
            }
            out.add(line)
            continue
        }
        if (trimmed.isBlank()) {
            htmlBlock = false
        } else if (run != null && indent <= 3) {
            if (htmlBlock) {
                out.add("") // 断块：空行终止 HTML 块，围栏随即正常开启
                htmlBlock = false
            }
            fenceRun = run
        } else if (indent <= 3) {
            // trimEnd 统一吸收行尾空格 / CRLF 的 \r（否则标签判定全线漏检，见变体扫描）
            val body = trimmed.trimEnd()
            val rawOpen = rawTextOpener(body)
            if (rawOpen != null) rawTag = rawOpen else if (opensBlankTerminatedBlock(body)) htmlBlock = true
        }
        out.add(line)
    }
    return out.joinToString("\n")
}

// 该行是否开启「止于空行」的 HTML 块：type 7 独占标签 ∪ type 6 名册标签开头，保守取并集。
private fun opensBlankTerminatedBlock(line: String): Boolean {
    if (!line.startsWith("<") || !line.endsWith(">")) return false
    val closing = line.startsWith("</")
    val name = line.substring(1).trimStart('/').takeWhile { it.isLetterOrDigit() }.lowercase()
    if (name.isEmpty() || name in HtmlRawTextTags) return false
    // type 7：整行就这一个标签
    if (line.count { it == '<' } == 1 && line.indexOf('>') == line.length - 1) return true
    // type 6：名册标签 + 名后分隔符
    if (name !in HtmlBlockSwallowTags) return false
    val afterName = line.substring(1 + (if (closing) 1 else 0) + name.length)
    return afterName.isEmpty() || afterName[0].isWhitespace() || afterName[0] == '>'
}

// 行首围栏标记（3 个及以上 ``` 或 ~~~，其后只准跟 info 串）；非围栏行返回 null。
private fun fenceMarker(trimmed: String): String? {
    val ch = trimmed.firstOrNull() ?: return null
    if (ch != '`' && ch != '~') return null
    val n = trimmed.takeWhile { it == ch }.length
    if (n < 3) return null
    val info = trimmed.substring(n)
    // 反引号围栏的 info 串不得含反引号（CommonMark）；波浪线无此限制
    if (ch == '`' && info.contains('`')) return null
    return trimmed.substring(0, n)
}

// 未闭合的 type 1 raw-text 开启标签（`<script …>` 且本行无 `</`）；否则 null。
private fun rawTextOpener(line: String): String? {
    if (!line.startsWith("<") || line.contains("</")) return null
    val name = line.substring(1).takeWhile { it.isLetterOrDigit() }.lowercase()
    if (name !in HtmlRawTextTags) return null
    val after = line.substring(1 + name.length)
    return name.takeIf { after.isEmpty() || after[0].isWhitespace() || after[0] == '>' }
}
