package com.mine.minechat.core.network.codec.stream

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// SseFrameDecoder.decode 纯函数单测：data/[DONE]/event:/注释行/空载荷等帧层边缘情况，一行输入一个期望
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
