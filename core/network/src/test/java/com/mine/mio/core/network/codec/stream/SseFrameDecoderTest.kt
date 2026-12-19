package com.mine.mio.core.network.codec.stream

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

// SseFrameDecoder.decode 纯函数单测：data/[DONE]/event:/id:/空行边界/注释行/非法载荷等帧层边缘情况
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
        // 前后多余空白与尾部 CR 应被清理
        assertEquals(
            SseFrame.Data("hi"),
            SseFrameDecoder.decode("data:   hi   \r"),
        )
    }

    @Test
    fun `DONE 哨兵解为 Done，空白容忍`() {
        assertEquals(SseFrame.Done, SseFrameDecoder.decode("data: [DONE]"))
        assertEquals(SseFrame.Done, SseFrameDecoder.decode("data:[DONE]"))
        assertEquals(SseFrame.Done, SseFrameDecoder.decode("data:  [DONE]  "))
    }

    @Test
    fun `event 行与 id 行精确解码并去空白`() {
        assertEquals(SseFrame.EventType("content_block_delta"), SseFrameDecoder.decode("event: content_block_delta"))
        assertEquals(SseFrame.EventType("step.delta"), SseFrameDecoder.decode("event:step.delta"))
        assertEquals(SseFrame.EventType("interaction.completed"), SseFrameDecoder.decode("event:  interaction.completed \r"))
        assertEquals(SseFrame.EventId("42"), SseFrameDecoder.decode("id: 42"))
        assertEquals(SseFrame.EventId("evt_001"), SseFrameDecoder.decode("id:evt_001"))
    }

    @Test
    fun `空行解为 Blank 边界，注释行与非法行一律 Ignore`() {
        assertEquals(SseFrame.Blank, SseFrameDecoder.decode(""))
        assertEquals(SseFrame.Blank, SseFrameDecoder.decode("\r"))

        // 注释心跳、retry、空白字符行、空载荷与含 NUL 的 id 均忽略
        assertEquals(SseFrame.Ignore, SseFrameDecoder.decode(": keepalive"))
        assertEquals(SseFrame.Ignore, SseFrameDecoder.decode(":"))
        assertEquals(SseFrame.Ignore, SseFrameDecoder.decode("data:"))
        assertEquals(SseFrame.Ignore, SseFrameDecoder.decode("data:   "))
        assertEquals(SseFrame.Ignore, SseFrameDecoder.decode("event:"))
        assertEquals(SseFrame.Ignore, SseFrameDecoder.decode("event:   "))
        assertEquals(SseFrame.Ignore, SseFrameDecoder.decode("id:"))
        assertEquals(SseFrame.Ignore, SseFrameDecoder.decode("id:   "))
        assertEquals(SseFrame.Ignore, SseFrameDecoder.decode("id: bad\u0000id"))
        assertEquals(SseFrame.Ignore, SseFrameDecoder.decode("   "))
        assertEquals(SseFrame.Ignore, SseFrameDecoder.decode("retry: 3000"))
    }

    @Test
    fun `纯函数性与空行重置语义——空行清空 eventType 且保留 lastEventId`() {
        // 连续解码不应因前一帧类型而改变后一帧结果
        assertEquals(SseFrame.Done, SseFrameDecoder.decode("data: [DONE]"))
        assertEquals(SseFrame.Ignore, SseFrameDecoder.decode(": keepalive"))
        assertEquals(SseFrame.Data("x"), SseFrameDecoder.decode("data: x"))
        assertEquals(SseFrame.Done, SseFrameDecoder.decode("data: [DONE]"))
        assertEquals(SseFrame.Data("x"), SseFrameDecoder.decode("data: x"))

        // 模拟 SSE 循环状态机：Blank 重置 currentEventType，保留 lastEventId
        val lines = listOf(
            "event: step.delta",
            "id: evt_1",
            """data: {"a":1}""",
            "",
            """data: {"b":2}""",
        )
        var currentEvent: String? = null
        var lastId: String? = null
        val observed = mutableListOf<Triple<String?, String?, String>>()
        for (line in lines) {
            when (val frame = SseFrameDecoder.decode(line)) {
                is SseFrame.EventType -> currentEvent = frame.event
                is SseFrame.EventId -> lastId = frame.id
                SseFrame.Blank -> currentEvent = null
                is SseFrame.Data -> observed += Triple(currentEvent, lastId, frame.payload)
                SseFrame.Done, SseFrame.Ignore -> Unit
            }
        }
        assertEquals(2, observed.size)
        assertEquals(Triple("step.delta", "evt_1", """{"a":1}"""), observed[0])
        assertNull(observed[1].first, "空行之后 eventType 必须重置为 null")
        assertEquals("evt_1", observed[1].second, "lastEventId 必须跨空行持久化")
        assertEquals("""{"b":2}""", observed[1].third)
    }
}
