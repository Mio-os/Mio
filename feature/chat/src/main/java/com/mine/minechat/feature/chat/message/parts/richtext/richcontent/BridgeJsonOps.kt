package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * 桥侧 JSON 路径原语（台账 T12）：lodash 风格路径的**渲染 / 解析 / 存在性走查** + 深合并展平。
 *
 * 与 `core:domain/variable/LodashPath` 的关系 = **语义对齐、双内聚**：那边是 `internal`
 * （core:domain 公开面按设计只收 `VariableEngine` 一个对象，不为其扩桥），这边是桥命令
 * 的合成面自己一份。两处若改动须同拍（坑点纪律：改一处查另一处）。
 *
 * 展平口径（JSR `insertOrAssignVariables` = lodash `mergeWith` 自定义器「数组整体替换」）：
 * **纯对象递归展开；数组 / 标量 / null 一律当叶子**——MVU 的 `[值, 更新条件]` 二元组是数组，
 * 恰好整叶替换，语义正好对上。
 */
internal object BridgeJsonOps {

    /** 展平成 (段路径, 叶子值) 列表；空对象 → 空（= 无命令 = JSR 无操作语义）。 */
    fun flattenForMerge(tree: JsonObject): List<Pair<List<String>, JsonElement>> {
        val out = mutableListOf<Pair<List<String>, JsonElement>>()
        fun walk(node: JsonObject, prefix: List<String>) {
            for ((key, value) in node) {
                val path = prefix + key
                if (value is JsonObject) walk(value, path) else out += path to value
            }
        }
        walk(tree, emptyList())
        return out
    }

    /** 段路径 → lodash 路径文本：干净标识段点接，脏段（点/括号/引号）方括号引号接（可逆）。 */
    fun renderPath(segments: List<String>): String {
        val sb = StringBuilder()
        for (segment in segments) {
            if (PLAIN_SEGMENT.matches(segment)) {
                if (sb.isNotEmpty()) sb.append('.')
                sb.append(segment)
            } else {
                sb.append("[\"").append(escapeKey(segment)).append("\"]")
            }
        }
        return sb.toString()
    }

    /**
     * lodash 路径文本 → 段列表（core:domain `LodashPath.segments` 的对齐实现）：
     * `.` 分点、`[...]` 去引号取内文、`[` 不闭合退化字面、空段忽略。
     */
    fun parsePath(path: String): List<String> {
        val out = mutableListOf<String>()
        val plain = StringBuilder()
        fun flushPlain() {
            if (plain.isNotEmpty()) {
                out += plain.toString()
                plain.clear()
            }
        }
        var i = 0
        while (i < path.length) {
            when (val c = path[i]) {
                '.' -> flushPlain()
                '[' -> {
                    val close = path.indexOf(']', startIndex = i + 1)
                    if (close < 0) {
                        plain.append(c)
                    } else {
                        flushPlain()
                        val inner = unquote(path.substring(i + 1, close).trim())
                        if (inner.isNotEmpty()) out += inner
                        i = close
                    }
                }
                else -> plain.append(c)
            }
            i++
        }
        flushPlain()
        return out
    }

    /** 段路径在文档上是否存在（`_.has` 口径：末值 null 也算存在；数组段按整数下标）。 */
    fun contains(root: JsonElement, segments: List<String>): Boolean {
        var current: JsonElement = root
        for (segment in segments) {
            current = when (val node = current) {
                is JsonObject -> node[segment] ?: return false
                is JsonArray -> node.elementAtOrNull(segment.toIntOrNull() ?: return false) ?: return false
                else -> return false
            }
        }
        return true
    }

    private val PLAIN_SEGMENT = Regex("""^[^.\[\]"']+$""")

    private fun escapeKey(raw: String): String = raw.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun unquote(raw: String): String {
        val stripped = if (
            raw.length >= 2 &&
            (raw.first() == '"' || raw.first() == '\'') &&
            raw.last() == raw.first()
        ) {
            raw.substring(1, raw.length - 1)
        } else {
            raw
        }
        return stripped.replace("\\\"", "\"").replace("\\\\", "\\")
    }
}
