package com.mine.mio.feature.chat.message.parts.a2ui

import com.mine.mio.core.model.A2uiProtocol.CLOSE_TAG
import com.mine.mio.core.model.A2uiProtocol.OPEN_TAG
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Android 端专属 A2UI 信封读取器与增量游标（原 core:a2ui，归并 A2uiEnvelopeReader + A2uiEnvelopeCursor）：
// 块体（标签之间的 JSON 数组，可能仍在增长/被截断）→ 已闭合信封的规范 JSON 串。
internal object A2uiEnvelopeReader {

    data class Result(val envelopes: List<String>, val complete: Boolean)

    fun read(body: String): Result {
        val trimmed = body.trimStart()
        val strict = Reader(trimmed)
        val result = strict.read()
        if (!strict.stoppedAtMalformed) return result
        val straightened = straightenQuotes(trimmed)
        if (straightened == trimmed) return result
        val healed = Reader(straightened).read()
        return if (healed.envelopes.size >= result.envelopes.size) healed else result
    }

    fun readClosed(body: String): List<String> = read(body).envelopes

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

    private class Reader(private val text: String) {
        private var i = 0
        var stoppedAtMalformed = false
            private set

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
                        peek() == ',' -> i++
                        else -> {
                            val elem = readElement() ?: return Result(out, complete = false)
                            out += elem
                        }
                    }
                }
            }
            val elem = readElement() ?: return Result(emptyList(), complete = false)
            skipSpace()
            return if (atEnd()) Result(listOf(elem), complete = true) else Result(emptyList(), complete = false)
        }

        private fun readElement(): String? = try {
            value().toString()
        } catch (_: Unfinished) {
            null
        } catch (_: Malformed) {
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
            return when (text[i]) {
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
                        i++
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
                    peek() == ',' -> i++
                    else -> list += value()
                }
            }
        }

        private fun string(): String {
            i++
            val sb = StringBuilder()
            while (!atEnd()) {
                val c = text[i]
                when {
                    c == '"' -> {
                        i++
                        return sb.toString()
                    }
                    c == '\\' -> {
                        if (i + 1 >= text.length) throw Unfinished()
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
                    else -> {
                        sb.append(c)
                        i++
                    }
                }
            }
            throw Unfinished()
        }

        private fun number(): JsonPrimitive {
            val start = i
            if (peek() == '-') i++
            while (!atEnd() && text[i] in "0123456789+-.eE") i++
            if (atEnd()) throw Unfinished()
            val literal = text.substring(start, i)
            if (!numberRegex.matches(literal)) throw Malformed()
            return JsonPrimitive(literal.toDouble())
        }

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

/** Retains closed envelopes; each appended character is scanned once, even inside an unfinished object. */
internal class A2uiEnvelopeCursor {
    private var source = ""
    private var scanned = 0
    private var start = -1
    private var depth = 0
    private var quoted = false
    private var escaped = false
    private var array = false
    private var ended = false
    private var fallback = false
    private val envelopes = ArrayList<String>()
    var scannedChars = 0L
        private set

    @Synchronized fun read(body: String): A2uiEnvelopeReader.Result {
        if (!body.startsWith(source)) reset()
        source = body
        if (fallback) return A2uiEnvelopeReader.read(body)
        while (scanned < body.length) {
            val at = scanned++
            val ch = body[at]
            scannedChars++
            if (quoted) {
                when { escaped -> escaped = false; ch == '\\' -> escaped = true; ch == '"' -> quoted = false }
                continue
            }
            if (ch in "“”‘’") return canonical(body)
            if (ended) { if (!ch.isWhitespace()) return canonical(body); continue }
            if (start < 0) {
                when {
                    ch.isWhitespace() || (array && ch == ',') -> Unit
                    ch == '[' && !array && envelopes.isEmpty() -> array = true
                    ch == ']' && array -> ended = true
                    ch == '{' -> { start = at; depth = 1 }
                    else -> return canonical(body)
                }
            } else when (ch) {
                '"' -> quoted = true
                '{', '[' -> depth++
                '}', ']' -> {
                    depth--
                    if (depth == 0) {
                        val element = A2uiEnvelopeReader.read(body.substring(start, scanned))
                        if (!element.complete || element.envelopes.size != 1) return canonical(body)
                        envelopes += element.envelopes.single()
                        start = -1
                        if (!array) ended = true
                    }
                }
            }
        }
        return A2uiEnvelopeReader.Result(envelopes.toList(), complete = ended)
    }

    private fun canonical(body: String): A2uiEnvelopeReader.Result {
        fallback = true
        return A2uiEnvelopeReader.read(body)
    }

    private fun reset() {
        source = ""; scanned = 0; start = -1; depth = 0; quoted = false; escaped = false
        array = false; ended = false; fallback = false; envelopes.clear()
    }
}
