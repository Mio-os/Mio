package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.NativeSearchReport
import com.mine.minechat.core.model.NativeWebSearch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ClaudeSearchHistoryTest {
    @Test
    fun `同一段的服务端搜索记录与本地结果保序重放`() {
        val replay = listOf(
            """{"type":"text","text":"回答"}""",
            """{"type":"server_tool_use","id":"srv","name":"web_search","input":{"query":"新闻"}}""",
            """{"type":"web_search_tool_result","tool_use_id":"srv","content":[]}""",
            """{"type":"tool_use","id":"local","name":"get_weather","input":{}}""",
        ).map { Json.parseToJsonElement(it).jsonObject }
        val report = ChatMessagePart.WebSearch(NativeSearchReport(NativeWebSearch.CLAUDE, true, claudeReplay = replay))
        val parts = listOf(ChatMessagePart.Text("回答"), ChatMessagePart.Tool("get_weather", "晴", toolCallId = "local"), report)
        val history = claudeSearchHistory(parts, false)!!
        assertEquals(replay, history[0].nativeBlocks.map { it.payload })
        assertEquals("local", history[0].toolCalls.single().id)
        assertEquals("local", history[1].toolCallId)
        assertEquals("晴", history[1].text)
        assertNull(claudeSearchHistory(parts.filterNot { it is ChatMessagePart.Tool }, false))
    }
}
