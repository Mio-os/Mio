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

/** CommonMark "type 1" raw-text 引导标签：块止于自身闭合标签（不是空行），不参与「吞围栏」判定。 */
private val HtmlRawTextTags = setOf("script", "pre", "style", "textarea")

/**
 * 围栏行保护（2026-10-12 真机实证，症状：`<maintext>` 包裹 + ```html 整份文档的消息被解析成
 * 「前段纯文本 + 中段无语言代码块 + 尾部围栏字面量」）：
 *
 * **真正原因 = 整份 HTML 没被装进代码块**：CommonMark 的 HTML 块 **止于空行**（type 6 = 名册块
 * 标签开头；type 7 = 任意标签独占一行），块内一切都是裸 HTML——**包括紧随其后的围栏行**。真机形态
 * `…\n</maintext>\n```html\n<!DOCTYPE…`：`</maintext>` 独占一行 = type 7 块开头，于是 ```html 围栏行
 * 被吞掉、**围栏从未开启** ⇒ 文档头（`<!DOCTYPE>`/`<head>`/外链/`<style>`）连同 yaml 段全部留在块外，
 * 没被一起装进那个代码块：文档头外泄成 jsoup 顶层元素、yaml 段变纯文本、body（4 空格缩进）降级成
 * **无语言缩进代码块**（真机日志 `top=[maintext,pre] lang=[] head=[</script>…]` 逐项吻合；
 * `head` 落在那行缩进的 `</script>` 上正是「yaml 段留在块外 + body 缩进降级」的合成结果）。
 *
 * 治法 = 在「会被吞掉的围栏行」前补一个空行：空行终止 HTML 块，围栏随即正常开启、整份文档装回块内。
 * 补空行是**纯结构**操作——段落与围栏之间插空行在 CommonMark 下同义（围栏本就可打断段落），故对既有
 * 正确内容零影响；反过来，行内 HTML（如 `<maintext>` 续在段落后）因 type 7 不能打断段落，本不吞围栏，
 * 此处多补的空行也不改变围栏开启结果（保守多补 = 安全，见变体扫描 MarkdownFenceProtectTest）。
 *
 * 扫描规则（单遍、行级、零正则回溯）：
 *  - 已在围栏内（``` / ~~~ 配对未闭合）⇒ 原样透传，绝不改动代码内容；
 *  - 已在未闭合的 raw-text 块内（`<script>`/`<style>`/`<pre>`/`<textarea>`）⇒ 原样透传
 *    （其内的 ``` 是字面文本；这类块止于自身闭合标签而非空行，补空行无效）；
 *  - 空行 ⇒ 清 HTML 块态（type 6/7 止于空行）；
 *  - 缩进 ≤3 的围栏行且处于 HTML 块态 ⇒ **先补空行再放行**（本函数唯一改动点）；
 *  - 缩进 ≤3 的独占/名册标签行 ⇒ 置 HTML 块态（可同时是 type 6 与 type 7，取并集）。
 *
 * **边界（诚实交代）**：覆盖面 = 「止于空行」的 HTML 块（type 6/7）——**真机案的全部成因即此**。
 * 若源文本身含**未闭合**的 `<script>`/`<style>` 且其后接围栏，该块按规范止于自身闭合标签、会吞到
 * 文末；本函数**不臆造闭合标签**（改内容违「宁缺勿假」）⇒ 此类**人工构造**变体不在覆盖内，且真机
 * 四件套卡片不产生该形态。⚠ 本案 yaml 段的 `<script id="yaml-data-source">` 是**正常闭合**的
 * （`</script>` 行只是被 4 空格缩进）——早前把它误读成「源残缺」属误判，已更正：症状与未闭合标签无关。
 *
 * 纯函数、JVM 可测。
 */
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

/**
 * 该行是否开启一个**止于空行**的 HTML 块（type 6 ∪ type 7，取并集保守判真）：
 *  - type 7：整行只有单个标签（闭合尖括号后无任何非空白内容）——任意非 raw-text 标签名；
 *  - type 6：名册标签开头且标签名后接空白 / `>` / 行尾（**允许本行还有别的内容**，如 `<div>x</div>`）。
 */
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

/** 行首围栏标记（3 个及以上 ``` 或 ~~~，其后只准跟 info 串）；非围栏行返回 null。 */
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

/** 未闭合的 type 1 raw-text 开启标签（`<script …>` 且本行无 `</`）；否则 null。 */
private fun rawTextOpener(line: String): String? {
    if (!line.startsWith("<") || line.contains("</")) return null
    val name = line.substring(1).takeWhile { it.isLetterOrDigit() }.lowercase()
    if (name !in HtmlRawTextTags) return null
    val after = line.substring(1 + name.length)
    return name.takeIf { after.isEmpty() || after[0].isWhitespace() || after[0] == '>' }
}
