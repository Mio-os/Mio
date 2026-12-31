package com.mine.mio.feature.netcapture.component

// 一条完整浏览器语义 SSE 事件：保留协议中的全部字段（event / id / retry / 注释 / data），有什么就发什么。
internal data class SseChunk(
    // 1 起的事件序号
    val index: Int,
    // `event:` 事件名；未发送则为 null
    val event: String?,
    // `id:` 事件 ID；未发送则为 null
    val id: String? = null,
    // `retry:` 重连毫秒；未发送则为 null
    val retry: String? = null,
    // `:` 注释行（按出现顺序保留）
    val comments: List<String> = emptyList(),
    // 该帧的 data 载荷（多行 data 按规范用 \n 连接）；无 data 行时为空串
    val data: String,
    // 该帧在原文里占用的字符数（含前缀与换行）
    val rawChars: Int,
    // 若 data 是合法 JSON，后台预先建好可折叠文档（默认全展开）
    val jsonData: RequestBodyDocument? = null,
)

// 扁平虚拟化事件流的一行，直接喂给 LazyColumn，全部带稳定 key。
internal sealed interface SseStreamRow {
    val stableKey: String

    // 事件头行：`#1 · event: message`（点按可整条折叠/展开该事件）
    data class EventHeader(
        val eventIndex: Int,
        val chunk: SseChunk,
        val collapsed: Boolean,
    ) : SseStreamRow {
        override val stableKey: String = "ev:$eventIndex:hdr"
    }

    // 事件浏览器语义元字段（event / id / retry / comment），仅当该帧实际携带时出现
    data class MetaField(
        val eventIndex: Int,
        val fieldIndex: Int,
        val name: String,
        val value: String,
        val isComment: Boolean = false,
    ) : SseStreamRow {
        override val stableKey: String = "ev:$eventIndex:meta:$fieldIndex"
    }

    // data 为合法 JSON 时的格式化节点行（与请求体同构：默认全展开、可折叠、语法高亮）
    data class JsonDataLine(
        val eventIndex: Int,
        val rowIndex: Int,
        val row: JsonBodyRow,
        val expanded: Boolean,
        val extraDepth: Int = 1,
    ) : SseStreamRow {
        override val stableKey: String = "ev:$eventIndex:json:$rowIndex"
    }

    // data 为非 JSON 文本时（如 `[DONE]`）的单行展示
    data class RawDataLine(
        val eventIndex: Int,
        val lineIndex: Int,
        val text: String,
    ) : SseStreamRow {
        override val stableKey: String = "ev:$eventIndex:raw:$lineIndex"
    }
}

// 节点折叠键：定位到某条事件内的某个 JSON 容器行
internal data class SseNodeKey(val eventIndex: Int, val rowIndex: Int)

// 把 SSE 原文按浏览器 EventSource 规范（空行分帧）解析成完整事件列表；非 SSE 返回空表。
internal fun splitSseChunks(raw: String?): List<SseChunk> {
    if (raw.isNullOrEmpty()) return emptyList()
    val chunks = ArrayList<SseChunk>()
    var dataLines = ArrayList<String>()
    var comments = ArrayList<String>()
    var event: String? = null
    var id: String? = null
    var retry: String? = null
    var hasSseField = false
    var rawChars = 0

    fun flush() {
        if (hasSseField) {
            val data = dataLines.joinToString("\n")
            chunks += SseChunk(
                index = chunks.size + 1,
                event = event,
                id = id,
                retry = retry,
                comments = comments,
                data = data,
                rawChars = rawChars,
                jsonData = parseJsonDocumentOrNull(data),
            )
        }
        dataLines = ArrayList()
        comments = ArrayList()
        event = null
        id = null
        retry = null
        hasSseField = false
        rawChars = 0
    }

    for (rawLine in raw.lineSequence()) {
        val line = rawLine.trimEnd('\r')
        when {
            line.isEmpty() -> flush()
            line.startsWith("data:") -> {
                dataLines += line.removePrefix("data:").removePrefix(" ")
                hasSseField = true
                rawChars += line.length + 1
            }
            line.startsWith("event:") -> {
                event = line.removePrefix("event:").removePrefix(" ")
                hasSseField = true
                rawChars += line.length + 1
            }
            line.startsWith("id:") -> {
                id = line.removePrefix("id:").removePrefix(" ")
                hasSseField = true
                rawChars += line.length + 1
            }
            line.startsWith("retry:") -> {
                retry = line.removePrefix("retry:").removePrefix(" ")
                hasSseField = true
                rawChars += line.length + 1
            }
            line.startsWith(":") -> {
                comments += line.removePrefix(":").removePrefix(" ")
                hasSseField = true
                rawChars += line.length + 1
            }
            // 非 SSE 语法行不成帧
            else -> Unit
        }
    }
    flush()
    return chunks
}

// 将完整事件列表投影为扁平虚拟化行表（默认全部展开；支持整条事件或任意 JSON 节点折叠）。
internal fun buildSseStreamRows(
    chunks: List<SseChunk>,
    collapsedEvents: Set<Int> = emptySet(),
    collapsedNodes: Set<SseNodeKey> = emptySet(),
): List<SseStreamRow> {
    if (chunks.isEmpty()) return emptyList()
    val rows = ArrayList<SseStreamRow>(chunks.size * 4)
    for (chunk in chunks) {
        val eventCollapsed = chunk.index in collapsedEvents
        rows += SseStreamRow.EventHeader(chunk.index, chunk, eventCollapsed)
        if (eventCollapsed) continue

        var metaIdx = 0
        chunk.event?.let { rows += SseStreamRow.MetaField(chunk.index, metaIdx++, "event", it) }
        chunk.id?.let { rows += SseStreamRow.MetaField(chunk.index, metaIdx++, "id", it) }
        chunk.retry?.let { rows += SseStreamRow.MetaField(chunk.index, metaIdx++, "retry", it) }
        for (comment in chunk.comments) {
            rows += SseStreamRow.MetaField(chunk.index, metaIdx++, ":", comment, isComment = true)
        }

        val jsonDoc = chunk.jsonData
        if (jsonDoc != null) {
            var idx = 0
            while (idx < jsonDoc.rows.size) {
                val row = jsonDoc.rows[idx]
                val nodeCollapsed = row.container && (SseNodeKey(chunk.index, idx) in collapsedNodes)
                rows += SseStreamRow.JsonDataLine(
                    eventIndex = chunk.index,
                    rowIndex = idx,
                    row = row,
                    expanded = !nodeCollapsed,
                )
                idx = if (nodeCollapsed) row.end + 1 else idx + 1
            }
        } else if (chunk.data.isNotEmpty()) {
            chunk.data.lineSequence().forEachIndexed { lineIdx, line ->
                rows += SseStreamRow.RawDataLine(chunk.index, lineIdx, line)
            }
        }
    }
    return rows
}
