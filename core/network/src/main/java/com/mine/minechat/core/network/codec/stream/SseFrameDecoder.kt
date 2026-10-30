package com.mine.minechat.core.network.codec.stream

/**
 * 一行原始 SSE 文本的解码结果。
 *
 * 刻意**不含任何业务语义**（没有「增量」「结束原因」「用量」这些词）——
 * 它只回答「这一行是不是一条可用的 data 帧」。
 */
internal sealed interface SseFrame {

    /** 有效 data 帧，[payload] 已剥掉 `data:` 前缀并 trim。 */
    data class Data(val payload: String) : SseFrame

    /** `[DONE]` 结束哨兵（OpenAI 兼容协议）。 */
    data object Done : SseFrame

    /**
     * 与业务无关的行：`event:` 行、SSE 注释行（`: keepalive`）、空行、`data:` 后为空。
     *
     * 归为一类而不是细分，是因为**消费方对它们的行为完全相同**（跳过）；
     * 细分只会让调用侧多写几个空分支。
     */
    data object Ignore : SseFrame
}

/**
 * SSE **帧级**解码器：`String(一行) → SseFrame`。
 *
 * ## 为什么只做这一步
 *
 * `ChatStreamRepositoryImpl` 的读取循环里混着三种不同性质的东西：
 *
 * | 层 | 内容 | 能上提吗 |
 * |---|---|---|
 * | **传输** | `readUtf8Line()`、`source.timeout()` 收窄、`job.ensureActive()` | ❌ 三者相互耦合（超时阈值必须随首行切换、取消必须在阻塞读前后都生效），抽走即破 |
 * | **帧解析** | `data:` 前缀、`[DONE]`、注释/event 行过滤 | ✅ **就是本文件** |
 * | **业务** | `parseDelta` / `parseUsage` / `accumulateToolCalls` / 结束判定 | ❌ 属能力层（各协议语义不同） |
 *
 * 本文件只吃掉中间那层。**它不持有任何状态、不做 IO、不知道超时与取消的存在**——
 * 因此可以纯 JVM 单测覆盖 `[DONE]`、`event:`、空 payload、CRLF 这些边缘情况，
 * 而不必每次拉一个 `ServerSocket` 假服务端（见 `ChatStreamTruncationTest` 里那些夹具成本）。
 *
 * ## 与 CRLF 的关系
 *
 * 调用方用 `readUtf8Line()` 逐行读，它已吃掉行尾的 `\n` / `\r\n`；本件对剩余内容再
 * `trim()` 一次，是防御「某些网关在 `data:` 后塞了多余空白」这类非标准输出。
 *
 * ## 消费方
 *
 * 当前唯一消费方 = `chat/ChatStreamRepositoryImpl`（流式补全）。
 * 预期第二消费方 = 语音 TTS 的流式合成（同为 SSE 分帧，只是帧内载荷换成音频 base64）——
 * 届时直接复用本件，不需要改。
 */
internal object SseFrameDecoder {

    /** `[DONE]` 哨兵：OpenAI 兼容协议的流结束标记。 */
    private const val DoneSentinel = "[DONE]"

    /** 解码一行。纯函数：同输入恒同输出，无副作用。 */
    fun decode(line: String): SseFrame {
        // `event:` 行（Anthropic / Gemini 会发）：事件类型已在 data 的 JSON 里，本层不需要。
        if (line.startsWith("event:")) return SseFrame.Ignore
        // 注释行（`: keepalive`）、空行、以及任何不以 data: 开头的行——都跳过。
        // 注释行仍是「链路还活着」的证据，但那是**传输层**的判定（读到了字节即重置超时），不该由本层关心。
        if (!line.startsWith("data:")) return SseFrame.Ignore
        val payload = line.removePrefix("data:").trim()
        if (payload.isEmpty()) return SseFrame.Ignore
        if (payload == DoneSentinel) return SseFrame.Done
        return SseFrame.Data(payload)
    }
}
