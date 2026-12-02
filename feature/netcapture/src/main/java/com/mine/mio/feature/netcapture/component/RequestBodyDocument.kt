package com.mine.mio.feature.netcapture.component

import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonToken
import java.io.InputStream

// 全文与树行只在后台读取一次。行号同时作为懒列表稳定 key，容器的结束行用于跳过折叠子树。
internal enum class JsonRowKind { Object, Array, EndObject, EndArray, StringValue, Number, BooleanValue, Null }

internal class JsonBodyRow(
    val kind: JsonRowKind,
    val label: String?,
    val depth: Int,
    val value: String = "",
    var trailingComma: Boolean = false,
) {
    var end = -1
    var children = 0
    val container get() = kind == JsonRowKind.Object || kind == JsonRowKind.Array
}

internal class RequestBodyDocument(val rows: List<JsonBodyRow>) {
    // 默认以原本格式全部展开；collapsed 仅记录用户主动折叠的容器行索引。
    fun visibleRows(collapsed: Set<Int> = emptySet()): IntArray {
        val visible = ArrayList<Int>(rows.size)
        var index = 0
        while (index < rows.size) {
            visible.add(index)
            val row = rows[index]
            val isCollapsed = row.container && (index in collapsed)
            index = if (isCollapsed) row.end + 1 else index + 1
        }
        return visible.toIntArray()
    }

    fun allContainerIndices(): Set<Int> = buildSet {
        for (i in rows.indices) {
            if (rows[i].container) add(i)
        }
    }
}

private val factory = JsonFactory()

internal fun readJsonDocument(input: InputStream): RequestBodyDocument = factory.createParser(input).use { parser ->
    parseJsonDocument(parser)
}

internal fun parseJsonDocumentOrNull(text: String): RequestBodyDocument? {
    val trimmed = text.trimStart()
    if (trimmed.isEmpty() || (trimmed[0] != '{' && trimmed[0] != '[')) return null
    return try {
        factory.createParser(text).use(::parseJsonDocument)
    } catch (_: Exception) {
        null
    }
}

private fun parseJsonDocument(parser: JsonParser): RequestBodyDocument {
    val rows = ArrayList<JsonBodyRow>()
    val parents = ArrayDeque<Int>()
    val lastChildInParent = ArrayDeque<Int>()
    var field: String? = null
    while (true) {
        val token = parser.nextToken() ?: break
        if (token == JsonToken.FIELD_NAME) {
            field = parser.currentName()
            continue
        }
        val closing = token == JsonToken.END_OBJECT || token == JsonToken.END_ARRAY
        if (closing) {
            val containerIdx = parents.removeLast()
            lastChildInParent.removeLast()
            rows[containerIdx].end = rows.size
        }
        val parentIdx = parents.lastOrNull()
        val parent = parentIdx?.let(rows::get)
        require(rows.isEmpty() || parent != null || closing) { "Multiple JSON values" }
        val label = when {
            closing -> null
            parent?.kind == JsonRowKind.Array -> null
            else -> field
        }
        field = null
        if (!closing && parent != null) {
            val prevSibling = lastChildInParent.last()
            if (prevSibling >= 0) {
                val prevRow = rows[prevSibling]
                val commaTarget = if (prevRow.container && prevRow.end >= 0) rows[prevRow.end] else prevRow
                commaTarget.trailingComma = true
            }
            lastChildInParent[lastChildInParent.lastIndex] = rows.size
            parent.children++
        }
        val row = parser.readRow(token, label, parents.size)
        if (row.container) {
            parents.addLast(rows.size)
            lastChildInParent.addLast(-1)
        }
        rows.add(row)
    }
    require(rows.isNotEmpty()) { "Empty JSON" }
    return RequestBodyDocument(rows)
}

private fun JsonParser.readRow(token: JsonToken, label: String?, depth: Int): JsonBodyRow {
    val kind = when (token) {
        JsonToken.START_OBJECT -> JsonRowKind.Object
        JsonToken.START_ARRAY -> JsonRowKind.Array
        JsonToken.END_OBJECT -> JsonRowKind.EndObject
        JsonToken.END_ARRAY -> JsonRowKind.EndArray
        JsonToken.VALUE_STRING -> JsonRowKind.StringValue
        JsonToken.VALUE_NUMBER_INT, JsonToken.VALUE_NUMBER_FLOAT -> JsonRowKind.Number
        JsonToken.VALUE_TRUE, JsonToken.VALUE_FALSE -> JsonRowKind.BooleanValue
        JsonToken.VALUE_NULL -> JsonRowKind.Null
        else -> error("Unexpected JSON token $token")
    }
    return JsonBodyRow(kind, label, depth, if (token.isScalarValue) text else "")
}

// 文本按自然行建立 O(1) 虚拟化索引（仅存每行起止偏移，不复制子串），支持任意大原文毫秒级按行虚拟化。
internal class TextLineIndex(val text: String, private val starts: IntArray, private val ends: IntArray) {
    val lineCount: Int get() = starts.size

    fun lineAt(index: Int): String = text.substring(starts[index], ends[index])

    companion object {
        fun build(text: String): TextLineIndex {
            if (text.isEmpty()) return TextLineIndex(text, IntArray(0), IntArray(0))
            val starts = ArrayList<Int>()
            val ends = ArrayList<Int>()
            var lineStart = 0
            var i = 0
            val len = text.length
            while (i < len) {
                if (text[i] == '\n') {
                    val lineEnd = if (i > lineStart && text[i - 1] == '\r') i - 1 else i
                    starts.add(lineStart)
                    ends.add(lineEnd)
                    lineStart = i + 1
                }
                i++
            }
            if (lineStart <= len) {
                val lineEnd = if (len > lineStart && text[len - 1] == '\r') len - 1 else len
                if (lineStart < len || starts.isEmpty()) {
                    starts.add(lineStart)
                    ends.add(lineEnd)
                }
            }
            return TextLineIndex(text, starts.toIntArray(), ends.toIntArray())
        }
    }
}

// 单行渲染安全上限（防单条几十万字符的超宽位图爆 GPU 纹理限制；超长可点开弹层看全文）
internal const val SingleLineRenderMaxChars = 2_000
private const val TextChunkChars = 1024

internal fun chunkCount(text: String): Int = if (text.isEmpty()) 0 else (text.length - 1) / TextChunkChars + 1

internal fun textChunk(text: String, index: Int): String {
    fun boundary(chunk: Int): Int {
        val at = (chunk.toLong() * TextChunkChars).coerceAtMost(text.length.toLong()).toInt()
        return if (at in 1 until text.length && text[at].isLowSurrogate() && text[at - 1].isHighSurrogate()) at - 1 else at
    }
    return text.substring(boundary(index), boundary(index + 1))
}
