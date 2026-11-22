package com.mine.minechat.feature.pets

import com.mine.minechat.core.domain.session.HistoryRun
import com.mine.minechat.core.domain.session.HistoryRuns
import com.mine.minechat.core.domain.session.IndexedSessionEvent
import com.mine.minechat.core.domain.session.SessionLogSource
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.session.SessionEvent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PetTaskTraceTest {
    private val user = ChatMessage("user", ChatRole.User, listOf(ChatMessagePart.Text("查一下")))
    private val reply = ChatMessage("reply", ChatRole.Assistant, listOf(
        ChatMessagePart.Text("我来看看"),
        ChatMessagePart.Tool("search", "结果摘要", toolCallId = "call"),
        ChatMessagePart.Text("查完了"),
    ), parentId = user.id)

    @Test
    fun `selected run shows text and matched tool results in order without duplicating the committed reply`() = runTest {
        val entries = listOf(
            row(1, "message/committed", "earlier", "messageId" to "other", "role" to "User"),
            row(2, "message/committed", "selected", "messageId" to "user", "role" to "User"),
            row(3, "assistant/message", "selected", "replyId" to "reply", "text" to "我来看看"),
            row(4, "tool/call", "selected", "replyId" to "reply", "callId" to "call", "step" to "1", "name" to "search"),
            row(5, "tool/result", "earlier", "replyId" to "reply", "callId" to "call", "step" to "1", "text" to "错误归属"),
            row(6, "tool/result", "selected", "replyId" to "reply", "callId" to "call", "step" to "1", "truncated" to "true"),
            row(7, "assistant/message", "selected", "replyId" to "reply", "text" to "查完了"),
            row(8, "message/committed", "selected", "messageId" to "reply", "role" to "Assistant"),
        )
        val logs = object : SessionLogSource {
            override fun read(sessionId: String) = error("仅观察已选会话")
            override fun observe(sessionId: String) = flowOf(entries.also { assertEquals("bound", sessionId) })
            override fun pageBefore(sessionId: String, before: IndexedSessionEvent?, limit: Int) = emptyList<IndexedSessionEvent>()
            override fun detail(sessionId: String, entry: IndexedSessionEvent) = entry.event
            override fun promptSnapshot(hash: String) = error("任务记录无需读取模型输入快照")
        }
        val reader = PetTaskTraceReader(logs,
            HistoryRuns { flowOf(listOf(HistoryRun("selected", 8, "completed", "USER", "reply"))) },
            mapOf(user.id to user, reply.id to reply)::get)
        val trace = reader.observe("bound", "selected").first()
        assertEquals(listOf(
            PetTraceRow.Message("user:user", ChatRole.User, "查一下"),
            PetTraceRow.Message("text:3", ChatRole.Assistant, "我来看看"),
            PetTraceRow.Tool("tool:4", "search", PetToolResult("结果摘要")),
            PetTraceRow.Message("text:7", ChatRole.Assistant, "查完了"),
        ), trace.rows)
        assertEquals("completed", trace.state)
    }

    @Test
    fun `legacy reply uses its own parent and preserves the order of stored parts`() {
        val trace = projectPetTaskTrace(emptyList(), PetStoredTurn(reply, user, "completed"))
        assertEquals(listOf("user:user", "reply:reply:0", "reply:reply:1", "reply:reply:2"), trace.rows.map { it.key })
        assertEquals(PetToolResult("结果摘要"), (trace.rows[2] as PetTraceRow.Tool).result)
        assertNull(trace.error)
    }

    @Test
    fun `parallel tools keep their call order and failed results attach to the matching call`() {
        val first = PetTraceToolId("reply", null, "1", "A")
        val second = first.copy(call = "B")
        val facts = listOf(
            PetTraceFact.Call(1, first, "A"), PetTraceFact.Call(2, second, "B"),
            PetTraceFact.Result(second, PetToolResult("超时", failed = true), truncated = false),
            PetTraceFact.Result(first, PetToolResult("完成", failed = false), truncated = false),
            PetTraceFact.Failure("本轮失败"),
        )
        val trace = projectPetTaskTrace(facts, PetStoredTurn(null, null, "failed"))
        assertEquals(listOf(
            PetTraceRow.Tool("tool:1", "A", PetToolResult("完成", false)),
            PetTraceRow.Tool("tool:2", "B", PetToolResult("超时", true)),
        ), trace.rows)
        assertEquals("本轮失败", trace.failure)
    }

    private fun row(seq: Long, type: String, run: String, vararg fields: Pair<String, String>) =
        IndexedSessionEvent(SessionEvent(seq, seq, "bound", type, buildJsonObject {
            put("runId", run)
            fields.forEach { (key, value) -> put(key, value) }
        }), 1, seq, 0)
}
