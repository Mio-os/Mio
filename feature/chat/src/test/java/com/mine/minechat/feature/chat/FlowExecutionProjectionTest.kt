package com.mine.minechat.feature.chat

import com.mine.minechat.core.model.*
import com.mine.minechat.feature.chat.component.flowRunsByMessage
import com.mine.minechat.feature.chat.component.flowTaskMessages
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class FlowExecutionProjectionTest {
    @Test
    fun `task transcript projects typed archived parts and legacy text`() {
        val task = FlowTaskExecution("r/n/a", "n", "分析", "准备资料")
        val answer = listOf(ChatMessagePart.Text("整理结果"))
        assertEquals(answer, flowTaskMessages(task, answer).last().parts)
        val archive = task.copy(status = FlowExecutionStatus.SUCCEEDED, parts = answer)
        assertEquals(answer, flowTaskMessages(archive, emptyList()).last().parts)
        val legacy = archive.copy(parts = emptyList(), details = "旧记录")
        assertEquals(listOf(ChatMessagePart.Text("旧记录")), flowTaskMessages(legacy, emptyList()).last().parts)
    }

    @Test
    fun `process follows the live and settled reply and remains visible after a failure`() {
        val user = ChatMessage("user", ChatRole.User, listOf(ChatMessagePart.Text("开始")))
        val reply = ChatMessage("reply", ChatRole.Assistant, emptyList())
        val old = reply.copy(id = "old")
        val run = FlowExecution("run", "session", reply.id, FlowGraph(), "开始", 0, userMessageId = user.id)
        assertEquals(setOf(reply.id), flowRunsByMessage(listOf(run), listOf(user, reply)).keys)
        assertEquals(setOf(reply.id), flowRunsByMessage(listOf(run.copy(status = FlowExecutionStatus.SUCCEEDED)),
            listOf(user, reply.copy(parts = listOf(ChatMessagePart.Text("回答"))))).keys)
        val failed = run.copy(status = FlowExecutionStatus.FAILED)
        assertEquals(setOf(user.id), flowRunsByMessage(listOf(failed), listOf(user)).keys)
        assertEquals(setOf(old.id), flowRunsByMessage(listOf(run.copy(replacedReplyId = old.id)), listOf(user, old)).keys)
    }

}
