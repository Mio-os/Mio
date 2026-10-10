package com.mine.minechat.core.domain.variable

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * YAML **块结构**子集解析器：MVU `parseString` 级联里的 YAML 一级（`util/common.ts:31-73`，
 * 只吃块写法；流式 `{}`/`[]` 走 [LenientJson]，见 [YamlScalars.scalarOrNull]）。
 *
 * ## 支持的形状（initvar / YAML 形补丁的实战全集）
 * - 块映射（含嵌套、**值序列与键同缩进**的 YAML 合法写法）、块序列（含 `- key: v` 行内起映射）；
 * - 值：裸标量（打字见 [YamlScalars]）、单/双引号、流式容器、块字面量 `|` / `|-` / `|+`；
 * - 注释 `#`、文档头 `---`、文档尾 `...`、任意一致的根缩进。
 *
 * ## 明确不支持 ⇒ 返回 null（**失败可见**，绝不静默产出半吊子结果）
 * 折叠块 `>`、锚点/别名/标签、`<<:` 合并键、多行裸标量折叠、跨行流式容器、制表符缩进、
 * 解析结束后还剩行（缩进错乱）。
 *
 * ## M1 简化（记方案 §5.9）
 * - 块字面量内的**空行被丢弃**（扫描期统一去空行）、行尾空白与 ` #` 注释照剥
 *   ⇒ 多行字符串的逐字节保真让位给结构简单；`|+` 与默认 clip 因此不可区分，都按 clip 处理；
 * - 重复键**后者覆盖**（严格 YAML 是错误）。
 */
internal object YamlSubset {

    /** 行：注释已剥、右空白已去、空行已除。 */
    private class Line(val indent: Int, val content: String)

    fun parseOrNull(text: String): JsonElement? {
        val lines = scan(text) ?: return null
        if (lines.isEmpty()) return null
        val parser = Parser(lines.toMutableList())
        val root = parser.parseNode(lines.first().indent) ?: return null
        // 剩行 = 缩进错乱/未支持形状 ⇒ 整体失败（宁可 null 也不静默丢内容）
        return if (parser.exhausted()) root else null
    }

    /** 序列行：裸 `-` 或 `- ` 开头。 */
    private fun isDashLine(content: String): Boolean = content == "-" || content.startsWith("- ")

    private fun scan(text: String): List<Line>? {
        val result = mutableListOf<Line>()
        for (raw in text.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
            if (raw.isBlank()) continue
            val indent = raw.indexOfFirst { it != ' ' }
            if (raw.getOrNull(indent) == '\t') return null
            val body = YamlScalars.stripComment(raw).trimEnd()
            if (body.isBlank()) continue
            val content = body.substring(indent)
            when {
                result.isEmpty() && content == "---" -> Unit // 文档头
                content == "..." -> return result            // 文档尾
                else -> result += Line(indent, content)
            }
        }
        return result
    }

    private class Parser(private val lines: MutableList<Line>) {
        private var index = 0

        fun exhausted() = index >= lines.size

        private fun peek() = lines.getOrNull(index)

        /**
         * 解析一个节点（映射/序列/标量）。
         * [blockFloor] = 块字面量内容必须**严格更深**的缩进基准：一般等于本行缩进，
         * 唯独序列重写行（`- key: v` 被改写成缩进 +2 的键行）传序列缩进——YAML 允许
         * `- |` 的内容只比 `-` 深一层、比行内键浅。
         */
        fun parseNode(blockFloor: Int): JsonElement? {
            val line = peek() ?: return null
            return when {
                isDashLine(line.content) -> parseSequence(line.indent)
                YamlScalars.splitKey(line.content) != null -> parseMapping(line.indent, blockFloor)
                else -> {
                    // 裸标量 / `|` 块 / 流式：之后不得出现更深行（不支持多行裸标量折叠）
                    val value = parseValue(line.content, blockFloor) ?: return null
                    val next = peek()
                    if (next != null && next.indent > blockFloor) null else value
                }
            }
        }

        private fun parseSequence(seqIndent: Int): JsonElement? {
            val items = mutableListOf<JsonElement>()
            while (true) {
                val line = peek() ?: break
                if (line.indent != seqIndent) break
                val content = line.content
                when {
                    content == "-" -> {
                        index++
                        val next = peek()
                        items += if (next != null && next.indent > seqIndent) {
                            parseNode(next.indent) ?: return null
                        } else {
                            JsonNull
                        }
                    }

                    content.startsWith("- ") -> {
                        // `- rest` 就地改写成 (seqIndent+2, rest)：后续同缩进的键行天然续上同一项
                        lines[index] = Line(seqIndent + 2, content.substring(2))
                        items += parseNode(seqIndent) ?: return null
                    }

                    else -> break
                }
            }
            return JsonArray(items)
        }

        private fun parseMapping(mapIndent: Int, firstKeyFloor: Int): JsonElement? {
            val entries = LinkedHashMap<String, JsonElement>()
            var first = true
            while (true) {
                val line = peek() ?: break
                if (line.indent != mapIndent) break
                val split = YamlScalars.splitKey(line.content) ?: break
                val key = YamlScalars.decodeKey(split.first) ?: return null
                val floor = if (first) firstKeyFloor else mapIndent
                first = false
                entries[key] = if (split.second.isEmpty()) {
                    index++
                    when (val next = peek()) {
                        null -> JsonNull
                        else -> when {
                            // 值是更深处的块
                            next.indent > mapIndent -> parseNode(next.indent) ?: return null
                            // YAML 合法写法：值序列与键**同缩进**（`items:` 下一行 `- a`）
                            next.indent == mapIndent && isDashLine(next.content) ->
                                parseSequence(mapIndent) ?: return null

                            else -> JsonNull
                        }
                    }
                } else {
                    parseValue(split.second, floor) ?: return null
                }
            }
            return JsonObject(entries)
        }

        /** 行内值：块字面量或标量。**会消费当前行**（`|` 连同其内容行）。 */
        private fun parseValue(text: String, floor: Int): JsonElement? {
            val trimmed = text.trim()
            if (trimmed == "|" || trimmed == "|-" || trimmed == "|+") {
                index++
                return literalBlock(floor, stripTrailing = trimmed == "|-")
            }
            if (trimmed.startsWith(">")) return null // 折叠块不支持 ⇒ 失败可见
            index++
            return YamlScalars.scalarOrNull(trimmed)
        }

        private fun literalBlock(floor: Int, stripTrailing: Boolean): JsonPrimitive {
            val first = peek() ?: return JsonPrimitive("")
            if (first.indent <= floor) return JsonPrimitive("")
            val contentIndent = first.indent
            val collected = mutableListOf<String>()
            while (true) {
                val line = peek() ?: break
                if (line.indent < contentIndent) break
                collected += line.content // 已剥注释/右空白/空行（M1 简化，见类 KDoc）
                index++
            }
            val joined = collected.joinToString("\n")
            // clip（默认/`|+`）补单换行；`|-` strip 不补；`|+` 因空行已丢与 clip 等价（M1 简化）
            return JsonPrimitive(
                when {
                    stripTrailing || joined.isEmpty() -> joined
                    else -> "$joined\n"
                },
            )
        }
    }
}