package com.mine.mio.core.agent.runtime

import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.GenerationStatsCollector
import com.mine.mio.core.model.NativeSearchReport
import com.mine.mio.core.model.NativeWebSearch
import com.mine.mio.core.model.ToolCall
import kotlinx.serialization.json.buildJsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// Gemini 混用工具回环下的 RoundStreamApplier 展示收口测试
class GeminiMultiToolRoundTest {

    private fun applier(parts: MutableList<ChatMessagePart>) = RoundStreamApplier(
        parts = parts,
        stats = GenerationStatsCollector(),
        onDelta = {},
        streamListener = AgentLoopListener.None,
        onContent = {},
        geminiGrounding = true,
    )

    @Test
    fun `中间工具轮未搜索时不插入空搜索卡且保留正文在工具前的顺序`() {
        val parts = mutableListOf<ChatMessagePart>()
        val round = applier(parts)
        round.apply(ChatStreamEvent.TextDelta("我先查一下本地文件"))
        round.apply(ChatStreamEvent.ToolCallStart("read_file"))
        round.apply(ChatStreamEvent.ToolCalls(listOf(ToolCall("fc_1", "read_file", buildJsonObject {}))))
        round.apply(ChatStreamEvent.SearchReport(NativeSearchReport(NativeWebSearch.GEMINI, used = false)))
        round.apply(ChatStreamEvent.Done(null))

        assertEquals(2, parts.size)
        assertEquals(ChatMessagePart.Text("我先查一下本地文件"), parts[0])
        assertTrue(parts[1] is ChatMessagePart.Tool)
        assertEquals(listOf("我先查一下本地文件"), round.texts)
    }

    @Test
    fun `首轮已搜索后终轮未再搜索时不追加矛盾的未搜索来源卡`() {
        val parts = mutableListOf<ChatMessagePart>()
        val round1 = applier(parts)
        round1.apply(ChatStreamEvent.SearchReport(NativeSearchReport(NativeWebSearch.GEMINI, used = true, running = true)))
        round1.apply(ChatStreamEvent.ToolCallStart("get_weather"))
        round1.apply(ChatStreamEvent.ToolCalls(listOf(ToolCall("fc_1", "get_weather", buildJsonObject {}))))
        round1.apply(ChatStreamEvent.SearchReport(NativeSearchReport(NativeWebSearch.GEMINI, used = true, running = false)))
        round1.apply(ChatStreamEvent.Done(null))

        val round2 = applier(parts)
        round2.apply(ChatStreamEvent.TextDelta("Utqiagvik 今天 -5°C。"))
        round2.apply(ChatStreamEvent.SearchReport(NativeSearchReport(NativeWebSearch.GEMINI, used = false, running = false)))
        round2.apply(ChatStreamEvent.Done(null))

        val searchParts = parts.filterIsInstance<ChatMessagePart.WebSearch>()
        assertEquals(1, searchParts.size)
        assertTrue(searchParts.single().report.used)
        assertEquals(ChatMessagePart.Text("Utqiagvik 今天 -5°C。"), parts.last())
    }
}
