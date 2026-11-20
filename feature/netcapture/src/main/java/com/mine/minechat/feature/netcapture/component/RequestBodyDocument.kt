package com.mine.minechat.feature.netcapture.component

import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonToken
import java.io.InputStream

// 全文与树行只在后台读取一次。行号同时作为懒列表 key，容器的结束行用于跳过折叠子树。
internal enum class JsonRowKind { Object, Array, EndObject, EndArray, StringValue, Number, BooleanValue, Null }

internal class JsonBodyRow(val kind: JsonRowKind, val label: String?, val depth: Int, val value: String = "") {
    var end = -1
    var children = 0
    val container get() = kind == JsonRowKind.Object || kind == JsonRowKind.Array
}

internal class RequestBodyDocument(val rows: List<JsonBodyRow>) {
    fun visibleRows(toggled: Set<Int>): IntArray {
        val visible = ArrayList<Int>()
        var index = 0
        while (index < rows.size) {
            visible.add(index)
            val row = rows[index]
            val collapsed = row.container && ((row.depth >= 2) != (index in toggled))
            index = if (collapsed) row.end + 1 else index + 1
        }
        return visible.toIntArray()
    }
}

private val factory = JsonFactory()

internal fun readJsonDocument(input: InputStream): RequestBodyDocument = factory.createParser(input).use { parser ->
    val rows = ArrayList<JsonBodyRow>()
    val parents = ArrayDeque<Int>()
    var field: String? = null
    while (true) {
        val token = parser.nextToken() ?: break
        if (token == JsonToken.FIELD_NAME) {
            field = parser.currentName()
            continue
        }
        val closing = token == JsonToken.END_OBJECT || token == JsonToken.END_ARRAY
        if (closing) rows[parents.removeLast()].end = rows.size
        val parent = parents.lastOrNull()?.let(rows::get)
        require(rows.isEmpty() || parent != null || closing) { "Multiple JSON values" }
        val label = when {
            closing -> null
            parent?.kind == JsonRowKind.Array -> parent.children.toString()
            else -> field
        }
        field = null
        if (!closing && parent != null) parent.children++
        val row = parser.readRow(token, label, parents.size)
        if (row.container) parents.addLast(rows.size)
        rows.add(row)
    }
    require(rows.isNotEmpty()) { "Empty JSON" }
    RequestBodyDocument(rows)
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

internal const val InlineChars = 200
private const val TextChunkChars = 1024

internal fun chunkCount(text: String): Int = if (text.isEmpty()) 0 else (text.length - 1) / TextChunkChars + 1

internal fun textChunk(text: String, index: Int): String {
    fun boundary(chunk: Int): Int {
        val at = (chunk.toLong() * TextChunkChars).coerceAtMost(text.length.toLong()).toInt()
        return if (at in 1 until text.length && text[at].isLowSurrogate() && text[at - 1].isHighSurrogate()) at - 1 else at
    }
    return text.substring(boundary(index), boundary(index + 1))
}
