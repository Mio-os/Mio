package com.mine.minechat.core.network.codec.stream

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * SSE 帧解码纯函数单测（[SseFrameDecoder.decode]）。
 *
 * 抽这个件的目的就是**让这些边缘情况不必每次都拉一个 `ServerSocket` 假服务端**——
 * 此前它们只能经 `ChatStreamTruncationTest` 那种重夹具间接覆盖，且夹具自身还有
 * 「写完立刻 close 发 RST」的坑（见该测试 KDoc）。纯函数化之后，一行输入对应一个期望，
 * 每条分支独立可读。
 *
 * 覆盖的是**帧层**判定，不涉及任何协议业务语义（增量/用量/结束原因都归能力层）：
 * 1. 有效 `data:` → Data，且 payload 已 trim
 * 2. `[DONE]` → Done（含 trim 后匹配，容忍网关在哨兵后塞空白）
 * 3. `event:` 行 → Ignore
 * 4. 注释行 `: keepalive` → Ignore（它证明链路活着，但那是传输层的判定）
 * 5. `data:` 后为空 / 只有空白 → Ignore
 * 6. 空行与非 data 前缀的行 → Ignore
 * 7. 各种 `data:` 变体（无空格 / 有空格 / CRLF 残留）都能正确剥离
 */
class SseFrameDecoderTest {

    @Test
    fun `标准 data 行解出载荷并 trim`() {
        assertEquals(
            SseFrame.Data("""{"choices":[]}"""),
            SseFrameDecoder.decode("""data: {"choices":[]}"""),
        )
        // 无空格形态（部分网关不写空格）
        assertEquals(
            SseFrame.Data("""{"a":1}"""),
            SseFrameDecoder.decode("""data:{"a":1}"""),
        )
        // 前后多余空白（非标准输出）应被吃掉
        assertEquals(
            SseFrame.Data("hi"),
            SseFrameDecoder.decode("data:   hi   "),
        )
    }

    @Test
    fun `DONE 哨兵解为 Done，空白容忍`() {
        assertEquals(SseFrame.Done, SseFrameDecoder.decode("data: [DONE]"))
        assertEquals(SseFrame.Done, SseFrameDecoder.decode("data:[DONE]"))
        assertEquals(SseFrame.Done, SseFrameDecoder.decode("data:  [DONE]  "))
    }

    @Test
    fun `event 行与注释行一律 Ignore`() {
        // Anthropic / Gemini 会发 event: 行，事件类型已在 data 的 JSON 里
        assertEquals(SseFrame.Ignore, SseFrameDecoder.decode("event: content_block_delta"))
        assertEquals(SseFrame.Ignore, SseFrameDecoder.decode("event: message_stop"))
        // SSE 注释心跳：链路活着的证据归传输层，本层不关心
        assertEquals(SseFrame.Ignore, SseFrameDecoder.decode(": keepalive"))
        assertEquals(SseFrame.Ignore, SseFrameDecoder.decode(":"))
    }

    @Test
    fun `空载荷与非 data 前缀一律 Ignore`() {
        assertEquals(SseFrame.Ignore, SseFrameDecoder.decode("data:"))
        assertEquals(SseFrame.Ignore, SseFrameDecoder.decode("data:   "))
        assertEquals(SseFrame.Ignore, SseFrameDecoder.decode(""))
        assertEquals(SseFrame.Ignore, SseFrameDecoder.decode("   "))
        assertEquals(SseFrame.Ignore, SseFrameDecoder.decode("id: 42"))
        assertEquals(SseFrame.Ignore, SseFrameDecoder.decode("retry: 3000"))
    }

    @Test
    fun `纯函数性——同输入恒同输出，无状态残留`() {
        // 连续解码不应因前一帧类型而改变后一帧结果（若实现里藏了状态，这条会红）
        assertEquals(SseFrame.Done, SseFrameDecoder.decode("data: [DONE]"))
        assertEquals(SseFrame.Ignore, SseFrameDecoder.decode(": keepalive"))
        assertEquals(SseFrame.Data("x"), SseFrameDecoder.decode("data: x"))
        assertEquals(SseFrame.Done, SseFrameDecoder.decode("data: [DONE]"))
        assertEquals(SseFrame.Data("x"), SseFrameDecoder.decode("data: x"))
    }
}
