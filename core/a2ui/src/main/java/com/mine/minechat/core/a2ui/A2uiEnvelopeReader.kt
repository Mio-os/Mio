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

    /** 块体 → 已闭合信封的规范 JSON 串列表（未闭合尾部丢弃；烂元素截停） */
    fun readClosed(body: String): List<String> {
        val trimmed = body.trimStart()
        if (trimmed.isEmpty()) return emptyList()
        val strict = ReadResult(trimmed)
        if (!strict.stoppedAtMalformed) return strict.envelopes
        // 弯引号愈合：严格段读了烂元素 → 拉直重读一次，两段取优（TS 同款两段式）
        val straightened = straightenQuotes(trimmed)
        if (straightened == trimmed) return strict.envelopes
        val healed = ReadResult(straightened)
        return if (healed.envelopes.size >= strict.envelopes.size) healed.envelopes else strict.envelopes
    }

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

    /** 一次读取的产物：已闭合信封串 + 是否截停在烂元素上（截断不算烂） */
    private class ReadResult(text: String) {
        val envelopes: List<String>
        var stoppedAtMalformed: Boolean
            private set

        init {
            val reader = Reader(text)
            envelopes = reader.closedEnvelopes()
            stoppedAtMalformed = reader.stoppedAtMalformed
        }
    }

    /** 递归下降读「近乎 JSON」的块体；未完成/烂元素都在元素边界截停（前面照收） */
    private class Reader(private val text: String) {
        private var i = 0
        var stoppedAtMalformed = false
            private set

        /** 已闭合信封串；截停（未完成或烂元素）即返回已闭合前缀 */
        fun closedEnvelopes(): List<String> {
            skipSpace()
            if (atEnd()) return emptyList()
            if (peek() == '[') {
                i++
                val out = mutableListOf<String>()
                while (true) {
                    skipSpace()
                    when {
                        atEnd() -> return out // 数组未闭合：已闭合元素照收
                        peek() == ']' -> {
                            i++
                            return out
                        }
                        peek() == ',' -> i++ // 愈合：元素间/尾逗号
                        else -> {
                            val elem = readElement() ?: return out
                            out += elem
                        }
                    }
                }
            }
            // 单对象形态
            val elem = readElement() ?: return emptyList()
            skipSpace()
            return if (atEnd()) listOf(elem) else emptyList() // 对象后还有垃圾 → 整体不接受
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
