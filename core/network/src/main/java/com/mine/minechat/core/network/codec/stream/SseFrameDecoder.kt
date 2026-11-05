package com.mine.minechat.core.network.codec.stream

// 一行原始 SSE 文本的解码结果（不含业务语义，只回答这一行是不是可用的 data 帧）
internal sealed interface SseFrame {

    // 有效 data 帧，payload 已剥掉 data: 前缀并 trim
    data class Data(val payload: String) : SseFrame

    // [DONE] 结束哨兵（OpenAI 兼容协议）
    data object Done : SseFrame

    // 与业务无关的行：event: 行、注释行、空行、data: 后为空（消费方一律跳过）
    data object Ignore : SseFrame
}

// SSE 帧级解码器：一行 → SseFrame；纯函数、无状态、不做 IO，供流式读取循环复用
internal object SseFrameDecoder {

    // [DONE] 哨兵：OpenAI 兼容协议的流结束标记
    private const val DoneSentinel = "[DONE]"

    // 解码一行。纯函数：同输入恒同输出
    fun decode(line: String): SseFrame {
        // event: 行：事件类型已在 data 的 JSON 里，本层不需要
        if (line.startsWith("event:")) return SseFrame.Ignore
        // 注释行、空行、任何不以 data: 开头的行都跳过（链路活性的判定归传输层）
        if (!line.startsWith("data:")) return SseFrame.Ignore
        val payload = line.removePrefix("data:").trim()
        if (payload.isEmpty()) return SseFrame.Ignore
        if (payload == DoneSentinel) return SseFrame.Done
        return SseFrame.Data(payload)
    }
}
