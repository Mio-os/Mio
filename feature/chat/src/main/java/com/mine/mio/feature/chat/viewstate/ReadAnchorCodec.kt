package com.mine.mio.feature.chat.viewstate

import com.mine.mio.feature.chat.message.document.EndpointAffinity
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceSpan
import com.mine.mio.feature.chat.message.presentation.ReadAnchor
import org.json.JSONObject

// Separate structured field: existing comma-encoded legacy block data remains untouched.
internal fun encodeReadAnchor(anchor: ReadAnchor): String = JSONObject().apply {
    put("version", 1)
    put("message", anchor.messageId)
    put("part", encodePartKey(anchor.partKey))
    put("block", anchor.blockSlotId)
    put("start", anchor.s1Span.start); put("end", anchor.s1Span.end)
    put("affinity", anchor.affinity.name)
    put("viewportOffset", anchor.viewportOffsetPx); put("innerScroll", anchor.innerScrollPx)
    put("textPosition", anchor.textPosition)
    anchor.expanded?.let { put("expanded", it) }
}.toString()

internal fun decodeReadAnchor(source: String): ReadAnchor = JSONObject(source).let {
    require(it.getInt("version") == 1) { "Unsupported read anchor version" }
    ReadAnchor(it.getString("message"), decodePartKey(it.getJSONObject("part")), it.getString("block"),
        SourceSpan(it.getInt("start"), it.getInt("end")), EndpointAffinity.valueOf(it.getString("affinity")),
        it.getInt("viewportOffset"), it.getInt("innerScroll"), it.optBoolean("textPosition", false),
        if (it.has("expanded")) it.getBoolean("expanded") else null)
}

private fun encodePartKey(key: PartKey): JSONObject = JSONObject().apply {
    when (key) {
        is PartKey.Body -> { put("type", "body"); put("ordinal", key.ordinal) }
        is PartKey.Thinking -> { put("type", "thinking"); put("ordinal", key.ordinal) }
        is PartKey.Tool -> { put("type", "tool"); put("id", key.callId) }
        is PartKey.Attachment -> { put("type", "attachment"); put("uri", key.uri); put("ordinal", key.ordinal) }
        is PartKey.Media -> { put("type", "media"); put("kind", key.kind); put("id", key.id); put("ordinal", key.ordinal) }
        is PartKey.TransientBlank -> { put("type", "blank"); put("index", key.rawIndex) }
    }
}

private fun decodePartKey(value: JSONObject): PartKey = when (val type = value.getString("type")) {
    "body" -> PartKey.Body(value.getInt("ordinal"))
    "thinking" -> PartKey.Thinking(value.getInt("ordinal"))
    "tool" -> PartKey.Tool(value.getString("id"))
    "attachment" -> PartKey.Attachment(value.getString("uri"), value.getInt("ordinal"))
    "media" -> PartKey.Media(value.getString("kind"), value.getString("id"), value.getInt("ordinal"))
    "blank" -> PartKey.TransientBlank(value.getInt("index"))
    else -> error("Unknown read anchor part type: $type")
}
