package com.mine.minechat.core.flow.execution

import com.mine.minechat.core.domain.prompt.pipeline.ChatInputMapper
import com.mine.minechat.core.model.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class FlowMainPromptTest {
    private val results = List(4) { i -> FlowTaskExecution("$i", "n", "任务${i + 1}", "q",
        output = "结果${i + 1}", details = "不注入的工具与思考详情") }
    private fun message(id: String, role: ChatRole, text: String) =
        ChatMessage(id, role, listOf(ChatMessagePart.Text(text)))

    @Test
    fun `greeting followed by one assistant message containing all four results`() {
        val prompt = flowMainPrompt("n", emptyList(), "你好", results)
        assertEquals(listOf(ChatRole.User, ChatRole.Assistant), prompt.history.map { it.role })
        assertEquals(listOf(ChatMessagePart.Text("你好")), prompt.history.first().parts)
        val merged = prompt.history.last().parts.single() as ChatMessagePart.Text
        assertEquals("【并行信息提取结果】\n【任务1】\n结果1\n\n【任务2】\n结果2\n\n【任务3】\n结果3\n\n【任务4】\n结果4", merged.content)
        assertFalse(merged.content.contains("工具与思考"))
        assertTrue(prompt.userInput.isEmpty(), "组装器不得在汇聚消息后重复追加用户输入")
        assertEquals(listOf("user", "assistant"), ChatInputMapper.historyOf(prompt.history).map { it.role })
    }

    @Test
    fun `prior history retained and aggregation continues into subsequent main node`() {
        val old = listOf(message("old-u", ChatRole.User, "旧问题"), message("old-a", ChatRole.Assistant, "旧回复"))
        val first = flowMainPrompt("first", old, "你好", results)
        val mainReply = message("first/output", ChatRole.Assistant, "主节点回复")
        val next = flowMainPrompt("second", old + first.addedHistory + mainReply, "继续", emptyList())
        assertEquals(old, next.history.take(2))
        assertEquals(1, next.history.count { it.id == "first/info" })
        assertEquals(listOf(ChatMessagePart.Text("继续")), next.userInput)
        assertEquals("主节点回复", (next.history.last().parts.single() as ChatMessagePart.Text).content)
    }

    @Test
    fun `normal node keeps original user input path without synthetic assistant`() {
        val prompt = flowMainPrompt("n", emptyList(), "你好", emptyList())
        assertTrue(prompt.history.isEmpty())
        assertEquals(listOf(ChatMessagePart.Text("你好")), prompt.userInput)
        assertEquals(listOf(ChatRole.User), prompt.addedHistory.map { it.role })
    }
}
