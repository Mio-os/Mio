package com.mine.minechat.feature.netcapture.component

// 一条 SSE 分块：序号、事件名、data 载荷、原文占用字符数
internal data class SseChunk(
    // 1 起的块序号
    val index: Int,
    // `event:` 事件名；无则 null
    val event: String?,
    // 该帧的 data 载荷（多行 data 已用换行连接）；无 data 行时为空串
    val data: String,
    // 该帧在原文里占用的字符数（含前缀与换行）
    val rawChars: Int,
)

// 把 SSE 原文按空行分帧切成 chunk 列表；非 SSE 正文返回空表（UI 据此隐藏分块视图）
internal fun splitSseChunks(raw: String?): List<SseChunk> {
    if (raw.isNullOrEmpty()) return emptyList()
    val chunks = ArrayList<SseChunk>()
    var dataLines = ArrayList<String>()
    var event: String? = null
    var rawChars = 0

    fun flush() {
        if (dataLines.isNotEmpty() || event != null) {
            chunks += SseChunk(
                index = chunks.size + 1,
                event = event,
                data = dataLines.joinToString("\n"),
                rawChars = rawChars,
            )
        }
        dataLines = ArrayList()
        event = null
        rawChars = 0
    }

    for (rawLine in raw.lineSequence()) {
        val line = rawLine.trimEnd('\r')
        when {
            line.isEmpty() -> flush()
            line.startsWith("data:") -> {
                dataLines += line.removePrefix("data:").removePrefix(" ")
                rawChars += line.length + 1
            }
            line.startsWith("event:") -> {
                event = line.removePrefix("event:").removePrefix(" ")
                rawChars += line.length + 1
            }
            line.startsWith(":") || line.startsWith("id:") || line.startsWith("retry:") ->
                rawChars += line.length + 1
            // 其它行不属于 SSE 语法，既不成帧也不计数
            else -> Unit
        }
    }
    flush()
    return chunks
}