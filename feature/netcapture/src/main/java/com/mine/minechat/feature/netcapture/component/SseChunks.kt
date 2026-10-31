package com.mine.minechat.feature.netcapture.component

/**
 * SSE 分块（纯函数，JVM 单测直钉）：把采集到的流式响应原文按**空行分帧**切成一个个 chunk，
 * 让「流式里每一个 chunk 分别是什么」可逐条查看——原文里它们本来是连成一片的。
 *
 * 按 SSE 规范（`text/event-stream`）：
 *  - 行分隔符接受 `\n` / `\r\n`（采集端拿的是解压后的原文字节，两种都可能）；
 *  - `data:` 行的值去掉一个前导空格后**用 `\n` 连接**（一条事件可以是多行 data）；
 *  - `event:` 行给出事件名（OpenAI 兼容不用，Claude 用）；
 *  - `id:` / `retry:` / 注释行（`:` 开头）不参与展示，但计入本块原始字符数；
 *  - 末尾被截断/掐断的半帧**照样算一块**（调试时最想看的往往就是它）。
 *
 * 非 SSE 正文（普通 JSON / 纯文本）返回空表——UI 据此隐藏「分块」视图，只给原文。
 */
internal data class SseChunk(
    /** 1 起的块序号（= 第几个 chunk）。 */
    val index: Int,
    /** `event:` 事件名；无则 null。 */
    val event: String?,
    /** 该帧的 data 载荷（多行 data 已按规范用换行连接）；无 data 行时为空串。 */
    val data: String,
    /** 该帧在原文里占用的字符数（含 `data:` 前缀与换行，用于判断「这帧多大」）。 */
    val rawChars: Int,
)

/** 把 SSE 原文切成 chunk 列表；非 SSE 正文返回空表（UI != 空才提供分块视图）。 */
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
            // 其它行（非 SSE 正文的 JSON 片段等）既不成帧也不计数——它们不属于 SSE 语法
            else -> Unit
        }
    }
    flush()
    return chunks
}