package com.mine.minechat.core.tools.local.webgrab

/**
 * 抓取结果的**纯 Kotlin 后处理**（零 Android 依赖 ⇒ 全部可 JVM 单测）。
 *
 * 三件事，对应工具参数 3/4：
 *  - [tidyMarkdown]：Turndown 产出的 Markdown 排版修正（无损，不碰围栏代码块内部）；
 *  - [parseSlice] + [slice]：第 3 参「截取前多少个」——纯数字 = 从头取 N 个，`start-end` = 区间；
 *  - [applyScript]：第 4 参「脚本」——`line:a-b` 取行区间，`/正则/` 或 `regex:` 取正则匹配。
 *
 * 铁律：所有解析失败都抛 [IllegalArgumentException]（可读中文原因），由工具层接住转 isError 文本，
 * 绝不静默返回半截结果——模型拿到空字符串会当成「页面没内容」而误判。
 */
internal object WebGrabFilter {

    // ════════════════════════════════════════════
    //  1. Markdown 排版修正
    // ════════════════════════════════════════════

    /**
     * Markdown 轻量排版修正（无损，不碰围栏代码块内部）：
     *  - 删行首/行尾多余空白，含全角空格 U+3000、不换行空格 U+00A0（中文页面刚需，Turndown 不处理）；
     *  - 折叠连续空行为单个空行；
     *  - 列表/有序列表/引用行的行首缩进承载嵌套语义，原样保留。
     */
    fun tidyMarkdown(md: String): String {
        if (md.isEmpty()) return md
        val lines = md.split("\n")
        val sb = StringBuilder(md.length + 16)
        var inFence = false
        var fenceChar = '`'
        var prevBlank = false
        for (line in lines) {
            if (inFence) {
                // 代码块内部逐字保留，只识别结束围栏
                sb.append(line).append('\n')
                if (isFenceClose(stripEdge(line, true, true), fenceChar)) inFence = false
                prevBlank = false
                continue
            }
            val trimmed = line.trim()
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                inFence = true
                fenceChar = trimmed[0]
                sb.append(line).append('\n')
                prevBlank = false
                continue
            }
            val keepIndent = keepsIndent(trimmed)
            val t = stripEdge(line, !keepIndent, true)
            val blank = t.isEmpty()
            if (blank && prevBlank) continue // 折叠连续空行
            sb.append(t).append('\n')
            prevBlank = blank
        }
        return sb.toString().trim('\n')
    }

    /** 列表（- * +）、有序列表（1. / 1)）、引用（>）行的缩进有语法含义，保留行首空白。 */
    private fun keepsIndent(trimmed: String): Boolean {
        if (trimmed.isEmpty()) return false
        val c = trimmed[0]
        if (c == '-' || c == '*' || c == '+' || c == '>') return true
        var i = 0
        while (i < trimmed.length && trimmed[i].isDigit()) i++
        return i > 0 && i < trimmed.length && (trimmed[i] == '.' || trimmed[i] == ')')
    }

    /** 按需去掉行首/行尾的空白字符（ASCII 空白 + 全角/不换行空格 + BOM）。 */
    private fun stripEdge(line: String, stripLead: Boolean, stripTrail: Boolean): String {
        var start = 0
        var end = line.length
        if (stripLead) while (start < end && isStrippable(line[start])) start++
        if (stripTrail) while (end > start && isStrippable(line[end - 1])) end--
        return line.substring(start, end)
    }

    private fun isStrippable(c: Char): Boolean =
        c == ' ' || c == '\t' || c == '\r' || c == '\u3000' || c == '\u00A0' || c == '\uFEFF'

    /** 是否为围栏代码块的结束行（仅由 3 个以上同种围栏字符组成）。 */
    private fun isFenceClose(trimmed: String, fenceChar: Char): Boolean {
        if (trimmed.length < 3) return false
        return trimmed.all { it == fenceChar }
    }

    // ════════════════════════════════════════════
    //  2. 第 3 参：截取范围
    // ════════════════════════════════════════════

    /** 截取区间（[startInclusive] 起、[endExclusive] 止；[endExclusive] = null 表示到末尾）。 */
    data class Slice(val startInclusive: Int, val endExclusive: Int?)

    /**
     * 解析第 3 参：空白/省略 = 全文（返回 null）；纯数字 `N` = 从头取 N 个；
     * `start-end` = 区间（`end` 可省，如 `1000-`）。非法输入抛可读异常，不静默忽略。
     */
    fun parseSlice(spec: String?): Slice? {
        val s = spec?.trim().orEmpty()
        if (s.isEmpty()) return null
        val m = Regex("^(\\d+)\\s*(?:-\\s*(\\d*))?$").matchEntire(s)
            ?: throw IllegalArgumentException("第 3 参格式无法识别：$spec（应为 2000 或 1000-3000）")
        val a = m.groupValues[1].toIntOrNull() ?: throw IllegalArgumentException("第 3 参数字过大：$spec")
        if (m.groupValues[2].isEmpty()) {
            // 纯数字 N 或 `start-`：前者 = 从头取 N，后者 = 从 start 到末尾
            return if (s.contains("-")) Slice(a, null) else Slice(0, a)
        }
        val b = m.groupValues[2].toIntOrNull() ?: throw IllegalArgumentException("第 3 参数字过大：$spec")
        if (b < a) throw IllegalArgumentException("第 3 参区间颠倒：$spec（起点应小于终点）")
        return Slice(a, b)
    }

    /** 按区间取子串；区间越界自动夹紧（起点超长 = 空串，不抛）。 */
    fun slice(text: String, slice: Slice?): Pair<String, Boolean> {
        if (slice == null) return text to false
        if (slice.startInclusive >= text.length) return "" to true
        val end = (slice.endExclusive ?: text.length).coerceAtMost(text.length)
        val start = slice.startInclusive.coerceAtLeast(0)
        return text.substring(start, end) to (end < text.length || start > 0)
    }

    // ════════════════════════════════════════════
    //  3. 第 4 参：脚本（行区间 / 正则）
    // ════════════════════════════════════════════

    /**
     * 解析并执行第 4 参，返回「命中的片段」用换行拼接（无命中 = 空串，由调用方判定）。
     *
     * 语法（按顺序判定，均可选）：
     *  - `line:10` / `line:10-20` / `lines:10-20` —— **1 起计的行号区间**（闭区间）；
     *  - `/正则/flags` 或 `regex:正则` 或裸正则 —— **多行匹配**，全部命中按出现顺序拼接；
     *    正则含捕获组时取**第 1 组**（便于从 `<title>(.*?)</title>` 这类模式里只取内容）。
     */
    fun applyScript(text: String, script: String?): String {
        val s = script?.trim().orEmpty()
        if (s.isEmpty()) return text
        lineSpec(s)?.let { return selectLines(text, it) }
        return selectByRegex(text, regexBody(s))
    }

    private fun lineSpec(s: String): String? {
        val m = Regex("^(?:lines?|行)\\s*[:：]\\s*(.*)$", RegexOption.IGNORE_CASE).matchEntire(s) ?: return null
        val spec = m.groupValues[1].trim()
        if (spec.isEmpty()) throw IllegalArgumentException("行号为空：$s（应为 line:10 或 line:10-20）")
        return spec
    }

    private fun selectLines(text: String, spec: String): String {
        val m = Regex("^(\\d+)\\s*(?:-\\s*(\\d+))?$").matchEntire(spec)
            ?: throw IllegalArgumentException("行号格式无法识别：$spec（应为 10 或 10-20）")
        val from = m.groupValues[1].toIntOrNull()?.coerceAtLeast(1)
            ?: throw IllegalArgumentException("行号过大：$spec")
        val to = m.groupValues[2].toIntOrNull() ?: from
        if (to < from) throw IllegalArgumentException("行号区间颠倒：$spec")
        val lines = text.split("\n")
        if (from > lines.size) return ""
        return lines.subList(from - 1, to.coerceAtMost(lines.size)).joinToString("\n")
    }

    /** 剥掉 `regex:` 前缀与 `/.../<flags>` 包裹；裸正则原样返回。 */
    private fun regexBody(s: String): String {
        val prefixed = Regex("^regex\\s*[:：]\\s*(.+)$", RegexOption.IGNORE_CASE).matchEntire(s)
        if (prefixed != null) return prefixed.groupValues[1]
        if (s.length >= 2 && s.startsWith("/") && s.lastIndexOf('/') > 0) {
            return s.substring(1, s.lastIndexOf('/'))
        }
        return s
    }

    private fun selectByRegex(text: String, pattern: String): String {
        val regex = try {
            Regex(pattern, setOf(RegexOption.MULTILINE, RegexOption.DOT_MATCHES_ALL))
        } catch (e: Exception) {
            throw IllegalArgumentException("正则无法编译：${e.message}")
        }
        val hits = regex.findAll(text).map { m ->
            // 有捕获组就取第 1 组（groups[0] = 整段匹配，故 ≥2 表示至少一个捕获组）
            if (m.groups.size >= 2 && m.groups[1] != null) m.groupValues[1] else m.value
        }.toList()
        return hits.joinToString("\n")
    }
}
