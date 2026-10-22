package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.ChatMessagePart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [SubagentLiveBus] 单测（修一/修三 2026-10-22）：思考段起点只记首 delta、
 * 进行中工具行两态流转、步边界快照替换清缓冲、运行集收口。
 */
class SubagentLiveBusTest {

    @Test
    fun `思考增量首记段起点后续不覆盖`() {
        val bus = SubagentLiveBus()
        bus.appendReasoning("sub-1", "想")
        val first = bus.live.value.getValue("sub-1").reasoningStartedAt
        assertTrue(first != null && first > 0)
        bus.appendReasoning("sub-1", "下去")
        // 段起点 = 首 delta 时刻，后续增量不刷新
        assertEquals(first, bus.live.value.getValue("sub-1").reasoningStartedAt)
        assertEquals("想下去", bus.live.value.getValue("sub-1").reasoning)
    }

    @Test
    fun `工具行起跑与结果两态`() {
        val bus = SubagentLiveBus()
        bus.pushRunningTool("sub-1", ChatMessagePart.Tool("moegirl_search", running = true))
        val running = bus.live.value.getValue("sub-1").runningTool
        assertEquals("moegirl_search", running?.name)
        assertTrue(running?.running == true)
        bus.pushRunningTool("sub-1", ChatMessagePart.Tool("moegirl_search", "结果原文"))
        val done = bus.live.value.getValue("sub-1").runningTool
        assertEquals("结果原文", done?.content)
        assertFalse(done?.running == true)
    }

    @Test
    fun `步边界快照替换清缓冲与工具行`() {
        val bus = SubagentLiveBus()
        bus.appendReasoning("sub-1", "思考")
        bus.appendText("sub-1", "正文")
        bus.pushRunningTool("sub-1", ChatMessagePart.Tool("tool", running = true))
        bus.pushSteps("sub-1", listOf(ChatMessagePart.Text("已收尾块")))
        val live = bus.live.value.getValue("sub-1")
        assertEquals(listOf(ChatMessagePart.Text("已收尾块")), live.parts)
        assertEquals("", live.reasoning)
        assertEquals("", live.text)
        assertNull(live.reasoningStartedAt)
        assertNull(live.runningTool)
    }

    @Test
    fun `markEnded 清槽并退出运行集`() {
        val bus = SubagentLiveBus()
        bus.markRunning("sub-1")
        bus.appendReasoning("sub-1", "思考")
        bus.markEnded("sub-1")
        assertFalse("sub-1" in bus.runningIds.value)
        assertNull(bus.live.value["sub-1"])
    }
}
