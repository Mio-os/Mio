package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.session.SessionQuery
import com.mine.mio.core.domain.session.SessionQueryHit
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ToolResultContent
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// session_search 契约单测（#72 M3）：消息模式格式与空提示 / 事件模式会话回退与缺会话拒绝 / limit 钳制。
class SessionSearchToolTest {

    private class FakeQuery : SessionQuery {
        var messagesQuery: String? = null
        var messagesSession: String? = null
        var messagesLimit: Int = -1
        var messages: List<SessionQueryHit> = emptyList()

        var eventsSession: String? = null
        var eventsQuery: String? = null
        var events: List<String> = emptyList()

        override suspend fun searchMessages(query: String, sessionId: String?, limit: Int): List<SessionQueryHit> {
            messagesQuery = query
            messagesSession = sessionId
            messagesLimit = limit
            return messages
        }

        override suspend fun searchEvents(sessionId: String, query: String, limit: Int): List<String> {
            eventsSession = sessionId
            eventsQuery = query
            return events
        }
    }

    private fun ctx(tool: SessionSearchTool, sessionId: String = "s1") = ToolCallContext(
        tool = tool,
        name = tool.definition.name,
        arguments = JsonObject(emptyMap()),
        sessionId = sessionId,
    )

    @Test
    fun `消息模式命中格式与参数透传`() = runBlocking {
        val fake = FakeQuery().apply {
            messages = listOf(
                SessionQueryHit("s9", "旧会话", "m1", "user", "text", "…迁移方案…"),
                SessionQueryHit("s9", "旧会话", "m2", "assistant", "tool", "…workenv_edit_file…"),
            )
        }
        val out = SessionSearchTool(fake).invoke(
            buildJsonObject { put("query", "迁移"); put("session_id", "s9"); put("limit", "5") },
            ctx(SessionSearchTool(fake)),
        )
        assertFalse(out.isError)
        assertEquals("迁移", fake.messagesQuery)
        assertEquals("s9", fake.messagesSession)
        assertEquals(5, fake.messagesLimit)
        assertTrue("「旧会话」" in out.text && "[user/text]" in out.text, "命中行带会话标题与角色/类型")
        assertTrue("[assistant/tool]" in out.text, "工具分片命中同样可见")
        assertTrue("sid=s9" in out.text, "带会话 id 供后续限定检索")
    }

    @Test
    fun `消息与事件空命中仅报告无匹配`() = runBlocking {
        val fake = FakeQuery()
        val tool = SessionSearchTool(fake)
        val out = tool.invoke(buildJsonObject { put("query", "不存在的内容") }, ctx(tool))
        assertFalse(out.isError, "空命中是正常结果")
        assertEquals("没有搜到包含「不存在的内容」的消息。", out.text)
        assertEquals("不存在的内容", fake.messagesQuery)
        val events = tool.invoke(
            buildJsonObject { put("query", "未记录事件"); put("in_events", true) },
            ctx(tool),
        )
        assertFalse(events.isError, "事件空命中也是正常结果")
        assertEquals("事件日志里没有匹配「未记录事件」的记录。", events.text)
        assertEquals("未记录事件", fake.eventsQuery)
        assertEquals("s1", fake.eventsSession)
    }

    @Test
    fun `事件模式缺省回退当前会话并透传 limit 钳制`() = runBlocking {
        val fake = FakeQuery().apply { events = listOf("seq=3 tool/call name=read_image") }
        val tool = SessionSearchTool(fake)
        val out = tool.invoke(
            buildJsonObject { put("query", "read_image"); put("in_events", true); put("limit", "99") },
            ctx(tool, sessionId = "s7"),
        )
        assertFalse(out.isError)
        assertEquals("s7", fake.eventsSession, "缺省回退当前会话")
        assertTrue("seq=3" in out.text, "事件行原样呈现")
    }

    @Test
    fun `事件模式无会话可读拒绝`() = runBlocking {
        val fake = FakeQuery()
        val tool = SessionSearchTool(fake)
        val out = tool.invoke(
            buildJsonObject { put("query", "x"); put("in_events", true) },
            ctx(tool, sessionId = ""),
        )
        assertTrue(out.isError)
        assertTrue("需要会话" in out.text)
    }

    @Test
    fun `空关键词拒绝且 limit 缺省 10`() = runBlocking {
        val fake = FakeQuery()
        val tool = SessionSearchTool(fake)
        assertTrue(tool.invoke(buildJsonObject { put("query", " ") }, ctx(tool)).isError, "空关键词拒")

        val ok = tool.invoke(buildJsonObject { put("query", "词") }, ctx(tool))
        assertFalse(ok.isError)
        assertEquals(10, fake.messagesLimit, "limit 缺省 10")
        assertEquals(null, fake.messagesSession, "缺省不限会话")
    }
}
