package com.mine.mio.core.network.codec.stream

// 一行原始 SSE 文本的解码结果（不含业务语义，按 SSE 规范拆出 data:/event:/id:/空行/[DONE]）
internal sealed interface SseFrame {

    // 有效 data 帧，payload 已剥掉 data: 前缀并 trim
    data class Data(val payload: String) : SseFrame

    // event: 行，event 已剥掉 event: 前缀并 trim（作用域为当前 SSE 事件，遇空行重置）
    data class EventType(val event: String) : SseFrame

    // id: 行，id 已剥掉 id: 前缀并 trim（按 SSE 规范持久保存为 lastEventId，不随空行清空）
    data class EventId(val id: String) : SseFrame

    // 空行：SSE 事件分隔符（消费方须重置当前 eventType，保留 lastEventId）
    data object Blank : SseFrame

    // [DONE] 结束哨兵（OpenAI 兼容协议）
    data object Done : SseFrame

    // 与业务无关的行：注释行、retry:、空载荷 data:/event:/id:、含 NUL 的 id 等
    data object Ignore : SseFrame
}

// SSE 帧级解码器：一行 → SseFrame；纯函数、无状态、不做 IO，供流式读取循环复用
internal object SseFrameDecoder {

    // [DONE] 哨兵：OpenAI 兼容协议的流结束标记
    private const val DoneSentinel = "[DONE]"

    // 解码一行。纯函数：同输入恒同输出
    fun decode(line: String): SseFrame {
        val clean = line.trimEnd('\r')
        if (clean.isEmpty()) return SseFrame.Blank
        if (clean.startsWith(":")) return SseFrame.Ignore
        if (clean.startsWith("event:")) {
            val event = clean.removePrefix("event:").trim()
            return if (event.isEmpty()) SseFrame.Ignore else SseFrame.EventType(event)
        }
        if (clean.startsWith("id:")) {
            val id = clean.removePrefix("id:").trim()
            return if (id.isEmpty() || '\u0000' in id) SseFrame.Ignore else SseFrame.EventId(id)
        }
        // 其余非 data: 行（如 retry: 或空白字符行）跳过
        if (!clean.startsWith("data:")) return SseFrame.Ignore
        val payload = clean.removePrefix("data:").trim()
        if (payload.isEmpty()) return SseFrame.Ignore
        if (payload == DoneSentinel) return SseFrame.Done
        return SseFrame.Data(payload)
    }
}
