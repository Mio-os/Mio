package com.mine.minechat.core.tools.local.webgrab

// 抓取结果的纯 Kotlin 后处理：Markdown 排版修正、第 3 参截取、第 4 参脚本筛选。
// 解析失败一律抛 IllegalArgumentException（可读中文原因），绝不静默返回半截结果。
internal object WebGrabFilter {

    // 1. Markdown 排版修正

    // Markdown 轻量排版修正：删行首/行尾空白（含全角/不换行空格）、折叠连续空行；不碰围栏代码块内部。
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

    // 列表/有序列表/引用行的缩进有语法含义，保留行首空白。
    private fun keepsIndent(trimmed: String): Boolean {
        if (trimmed.isEmpty()) return false
        val c = trimmed[0]
        if (c == '-' || c == '*' || c == '+' || c == '>') return true
        var i = 0
        while (i < trimmed.length && trimmed[i].isDigit()) i++
        return i > 0 && i < trimmed.length && (trimmed[i] == '.' || trimmed[i] == ')')
    }

    // 按需去掉行首/行尾空白（ASCII 空白 + 全角/不换行空格 + BOM）。
    private fun stripEdge(line: String, stripLead: Boolean, stripTrail: Boolean): String {
        var start = 0
        var end = line.length
        if (stripLead) while (start < end && isStrippable(line[start])) start++
        if (stripTrail) while (end > start && isStrippable(line[end - 1])) end--
        return line.substring(start, end)
    }

    private fun isStrippable(c: Char): Boolean =
        c == ' ' || c == '\t' || c == '\r' || c == '\u3000' || c == '\u00A0' || c == '\uFEFF'

    // 是否为围栏代码块的结束行（仅由 3 个以上同种围栏字符组成）。
    private fun isFenceClose(trimmed: String, fenceChar: Char): Boolean {
        if (trimmed.length < 3) return false
        return trimmed.all { it == fenceChar }
    }

    // 2. 第 3 参：截取范围

    // 截取区间（startInclusive 起、endExclusive 止；null = 到末尾）。
    data class Slice(val startInclusive: Int, val endExclusive: Int?)

    // 解析第 3 参：空白 = 全文（null）；纯数字 N = 从头取 N；`start-end` = 区间（end 可省）。非法抛可读异常。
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

    // 按区间取子串；越界自动夹紧（起点超长 = 空串，不抛）。
    fun slice(text: String, slice: Slice?): Pair<String, Boolean> {
        if (slice == null) return text to false
        if (slice.startInclusive >= text.length) return "" to true
        val end = (slice.endExclusive ?: text.length).coerceAtMost(text.length)
        val start = slice.startInclusive.coerceAtLeast(0)
        return text.substring(start, end) to (end < text.length || start > 0)
    }

    // 3. 第 4 参：脚本（行区间 / 正则）

    // 解析并执行第 4 参：`line:a-b` 取行区间；`/正则/`、`regex:` 或裸正则多行匹配（有捕获组取第 1 组）。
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

    // 剥掉 `regex:` 前缀与 `/.../` 包裹；裸正则原样返回。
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
