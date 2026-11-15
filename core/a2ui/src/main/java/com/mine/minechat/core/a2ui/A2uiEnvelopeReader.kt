package com.mine.minechat.core.a2ui

import com.mine.minechat.core.model.A2uiProtocol.CLOSE_TAG
import com.mine.minechat.core.model.A2uiProtocol.OPEN_TAG
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// A2UI 信封读取器：块体（标签之间的 JSON 数组，可能仍在增长/被截断）→ 已闭合信封的规范 JSON 串。
// 移植自官方 TS Agent SDK json-reader.js 的语义，按「整块重读」形态裁剪（渲染端每次 raw 变化重派生，
// 无跨 chunk 缓存必要——块体 KB 级，重读成本 µs 级）：
// - 半截元素（字符串/数字/字面量没吐完）丢弃，已闭合元素照收——信封级渐进的派生源；
// - 愈合规则（对齐 TS）：尾逗号、字符串内裸换行/Tab（按内容收下，重发射时转义）、弯引号拉直重读；
// - 元素级隔离：烂元素截停，前面照收；拉直重读比严格段收得多才采用（两段取优）；
// - 单对象形态（数组省略）兼容。
// 产物 = 规范 strict JSON 串（kotlinx JsonElement.toString），可直接喂渲染器。
object A2uiEnvelopeReader {

    data class Result(val envelopes: List<String>, val complete: Boolean)

    /** 流式可使用已闭合的信封；complete 表示整个 JSON 块已读完。 */
    fun read(body: String): Result {
        val trimmed = body.trimStart()
        val strict = Reader(trimmed)
        val result = strict.read()
        if (!strict.stoppedAtMalformed) return result
        // 弯引号愈合：严格段读了烂元素 → 拉直重读一次，两段取优（TS 同款两段式）
        val straightened = straightenQuotes(trimmed)
        if (straightened == trimmed) return result
        val healed = Reader(straightened).read()
        return if (healed.envelopes.size >= result.envelopes.size) healed else result
    }

    fun readClosed(body: String): List<String> = read(body).envelopes

    /** part.raw → 块体（标签之间；开标签残缺时从 0 起，闭标签在场时截到其前） */
    fun blockBodyOf(raw: String): String {
        val start = raw.indexOf(OPEN_TAG)
        val from = if (start >= 0) start + OPEN_TAG.length else 0
        val end = raw.lastIndexOf(CLOSE_TAG)
        return if (end >= from) raw.substring(from, end) else raw.substring(from)
    }

    private fun straightenQuotes(text: String): String = text
        .replace('“', '"')
        .replace('”', '"')
        .replace('‘', '\'')
        .replace('’', '\'')

    internal class Malformed : RuntimeException()
    private class Unfinished : RuntimeException()

    /** 递归下降读「近乎 JSON」的块体；未完成/烂元素都在元素边界截停（前面照收） */
    private class Reader(private val text: String) {
        private var i = 0
        var stoppedAtMalformed = false
            private set

        /** 截停时返回已闭合前缀，并保留整个块的结束状态。 */
        fun read(): Result {
            skipSpace()
            if (atEnd()) return Result(emptyList(), complete = false)
            if (peek() == '[') {
                i++
                val out = mutableListOf<String>()
                while (true) {
                    skipSpace()
                    when {
                        atEnd() -> return Result(out, complete = false)
                        peek() == ']' -> {
                            i++
                            skipSpace()
                            return Result(out, complete = atEnd())
                        }
                        peek() == ',' -> i++ // 愈合：元素间/尾逗号
                        else -> {
                            val elem = readElement() ?: return Result(out, complete = false)
                            out += elem
                        }
                    }
                }
            }
            // 单对象形态
            val elem = readElement() ?: return Result(emptyList(), complete = false)
            skipSpace()
            return if (atEnd()) Result(listOf(elem), complete = true) else Result(emptyList(), complete = false)
        }

        /** 读一个完整信封元素；未完成/烂 → null（截停，前面已收的由调用方保留） */
        private fun readElement(): String? = try {
            value().toString()
        } catch (e: Unfinished) {
            null
        } catch (e: Malformed) {
            stoppedAtMalformed = true
            null
        }

        private fun atEnd() = i >= text.length
        private fun peek() = text[i]
        private fun skipSpace() {
            while (!atEnd() && text[i] in " \t\r\n") i++
        }

        private fun value(): JsonElement {
            if (atEnd()) throw Unfinished()
            return when (val c = text[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> JsonPrimitive(string())
                '-', in '0'..'9' -> number()
                else -> literal()
            }
        }

        private fun obj(): JsonObject {
            i++
            val map = LinkedHashMap<String, JsonElement>()
            while (true) {
                skipSpace()
                if (atEnd()) throw Unfinished()
                when (peek()) {
                    '}' -> {
                        i++
                        return JsonObject(map)
                    }
                    ',' -> {
                        i++ // 愈合：尾逗号——吞掉后回到循环顶重查键
                        continue
                    }
                }
                if (peek() != '"') throw Malformed()
                val key = string()
                skipSpace()
                if (atEnd()) throw Unfinished()
                if (peek() != ':') throw Malformed()
                i++
                skipSpace()
                map[key] = value()
            }
        }

        private fun arr(): JsonArray {
            i++
            val list = mutableListOf<JsonElement>()
            while (true) {
                skipSpace()
                when {
                    atEnd() -> throw Unfinished()
                    peek() == ']' -> {
                        i++
                        return JsonArray(list)
                    }
                    peek() == ',' -> i++ // 愈合：尾逗号
                    else -> list += value()
                }
            }
        }

        /** 字符串（裸换行/Tab 按内容收下；转义处理对齐 JSON） */
        private fun string(): String {
            i++ // 开引号
            val sb = StringBuilder()
            while (!atEnd()) {
                val c = text[i]
                when {
                    c == '"' -> {
                        i++
                        return sb.toString()
                    }
                    c == '\\' -> {
                        if (i + 1 >= text.length) throw Unfinished() // 转义符被截
                        when (val esc = text[i + 1]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 6 > text.length) throw Unfinished()
                                sb.appendCodePoint(hex4(text.substring(i + 2, i + 6)))
                                i += 4
                            }
                            else -> throw Malformed()
                        }
                        i += 2
                    }
                    // 裸换行/Tab：模型常吐，按内容收下（canonical 发射时自动转义回 \n/\t）
                    else -> {
                        sb.append(c)
                        i++
                    }
                }
            }
            throw Unfinished() // 字符串没闭合
        }

        private fun number(): JsonPrimitive {
            val start = i
            if (peek() == '-') i++
            while (!atEnd() && text[i] in "0123456789+-.eE") i++
            if (atEnd()) throw Unfinished() // 数字被截
            val literal = text.substring(start, i)
            if (!numberRegex.matches(literal)) throw Malformed()
            return JsonPrimitive(literal.toDouble())
        }

        /** true/false/null（部分前缀 = 未完成；都不像 = 烂） */
        private fun literal(): JsonElement {
            for ((word, value) in literals) {
                if (i + word.length <= text.length && text.startsWith(word, i)) {
                    i += word.length
                    return value
                }
                if (text.length - i < word.length && word.startsWith(text.substring(i))) {
                    throw Unfinished()
                }
            }
            throw Malformed()
        }

        private fun hex4(digits: String): Int {
            if (!digits.matches(Regex("[0-9a-fA-F]{4}"))) throw Malformed()
            return Integer.parseInt(digits, 16)
        }

        private companion object {
            val numberRegex = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")
            val literals = listOf(
                "true" to JsonPrimitive(true),
                "false" to JsonPrimitive(false),
                "null" to JsonNull,
            )
        }
    }
}
