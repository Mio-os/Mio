package com.mine.minechat.core.kernel

import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.domain.tool.AgentEvent
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.MessageSource
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.RunContext
import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.model.ToolCall
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ActiveReceiptDeliveryTest {
    @Test
    fun `完整工具批次后按返回序取回执 两条普通待发等父轮收口`() = runTest {
        val stack = buildTurnStack(backgroundScope, listOf(
            tools("a", "b"), tools("c"), answer(), answer(), answer(),
        ))
        val parent = send("起跑")
        stack.dispatcher.onDispatch = { call ->
            when (call) {
                1 -> {
                    stack.kernel.submit(send("你好"))
                    stack.post(2, parent.context)
                }
                2 -> {
                    stack.kernel.submit(send("你好"))
                    stack.post(1, parent.context)
                }
                3 -> stack.post(3, parent.context)
                else -> error("意外的工具调用次数 $call")
            }
        }
        stack.kernel.submit(parent)
        runCurrent()

        val requests = stack.stream.requests.map { it.messages }
        assertEquals(5, requests.size)
        assertEquals(listOf("a", "b"), requests[1].filter { it.role == "tool" }.map { it.toolCallId })
        assertEquals(listOf("结果 2", "结果 1"), requests[1].takeLast(2).flatMap { it.texts })
        assertEquals(listOf("结果 2", "结果 1", "结果 3"), requests[2].flatMap { it.texts }.filter { it.startsWith("结果 ") })
        assertEquals("结果 3", requests[2].last().texts.single())
        assertEquals(listOf(0, 0, 0, 1, 2), requests.map { messages -> messages.flatMap { it.texts }.count { it == "你好" } })
        assertEquals(listOf("结果 2", "结果 1", "结果 3"), stack.receiptRows())
        assertEquals(3, stack.kernel.runs().size)
        assertTrue(stack.kernel.runs().all { it.source == RunSource.USER && it.state == RunState.COMPLETED })
    }

    @Test
    fun `不同任务的首份回执留在队头 同身份的后到回执也不越过它`() = runTest {
        val stack = buildTurnStack(backgroundScope, listOf(tools("a"), answer(), answer(), answer()))
        val parent = send("起跑")
        stack.dispatcher.onDispatch = {
            stack.post(1, RunContext())
            stack.post(2, parent.context)
        }
        stack.kernel.submit(parent)
        runCurrent()

        val requests = stack.stream.requests.map { request -> request.messages.flatMap { it.texts } }
        assertEquals(4, requests.size)
        assertTrue(requests[1].none { it.startsWith("结果 ") })
        assertEquals(listOf("结果 1"), requests[2].filter { it.startsWith("结果 ") })
        assertEquals(listOf("结果 1", "结果 2"), stack.receiptRows())
        assertEquals(2, stack.kernel.runs().count { it.source == RunSource.SUBAGENT })
    }

    @Test
    fun `上提后只领取新段可用的回执 原任务的回执独立续跑`() = runTest {
        val stack = buildTurnStack(backgroundScope, listOf(tools("a"), answer(), answer()))
        val parent = send("原任务")
        val guide = send("新任务")
        stack.dispatcher.onDispatch = {
            val inbox = stack.kernel.inboxFor("s1")
            val id = inbox.offerTurn(PromptMessage("user", listOf("新任务")), "新任务", guide.input, context = guide.context)
            check(inbox.promote(id))
            stack.post(1, guide.context)
            stack.post(2, parent.context)
        }
        stack.kernel.submit(parent)
        runCurrent()

        assertEquals(3, stack.stream.calls)
        val active = stack.stream.requests[1].messages.flatMap { it.texts }
        assertEquals(listOf("新任务", "结果 1"), active.takeLast(2))
        assertFalse("结果 2" in active)
        assertEquals(listOf("结果 1", "结果 2"), stack.receiptRows())
        assertEquals(1, stack.kernel.runs().count { it.source == RunSource.SUBAGENT })
    }

    @Test
    fun `重生成助手版本的回执挂到新版本 新段终稿只挂回执`() = runTest {
        val stack = buildTurnStack(backgroundScope, listOf(tools("a"), answer()))
        val user = ChatMessage("u", ChatRole.User, listOf(ChatMessagePart.Text("原问题")))
        val old = ChatMessage("old", ChatRole.Assistant, listOf(ChatMessagePart.Text("旧版本")), parentId = user.id)
        stack.messages.rows += listOf(user, old)
        stack.presenter.onRegenerate = { msg ->
            stack.messages.regenerate(msg.parentOrTarget, msg.replyId, msg.parts, null, null, null, null, 0, 0)
        }
        val regenerate = TurnRequest.Regenerate("s1", old.id, replyId = "new", assistantId = "a1",
            promptHistory = listOf(user), context = RunContext.user("s1"))
        stack.dispatcher.onDispatch = { stack.post(1, regenerate.context) }
        stack.kernel.submit(regenerate)
        runCurrent()

        assertEquals(1, stack.kernel.runs().size)
        val replaced = stack.presenter.persistRegenerates.single()
        assertEquals(old.id, replaced.parentOrTarget)
        assertEquals("new", replaced.replyId)
        val receipt = stack.messages.rows.single { stack.messages.userSources[it.id] == "subagent" }
        assertEquals("new", receipt.parentId)
        assertEquals(receipt.id, stack.presenter.persistReplies.single().parentOrTarget)
        assertEquals(listOf("结果 1"), stack.stream.requests[1].messages.last().texts)
        assertEquals(old, stack.messages.rows.single { it.id == old.id })
    }

    @Test
    fun `已落库的上提消息不随失败的回执重发`() = runTest {
        val stack = buildTurnStack(backgroundScope, listOf(tools("a"), answer()))
        val parent = send("原任务")
        val guide = send("补充说明")
        val inbox = stack.kernel.inboxFor("s1")
        stack.dispatcher.onDispatch = {
            val id = inbox.offerTurn(PromptMessage("user", listOf("补充说明")), "补充说明", guide.input, context = guide.context)
            check(inbox.promote(id))
            stack.post(1, guide.context)
            stack.post(2, guide.context)
            stack.messages.failUserAppendAtSize = stack.messages.rows.size + 2
        }
        stack.kernel.submit(parent)
        runCurrent()

        assertEquals(listOf("结果 1"), stack.receiptRows())
        assertEquals(listOf("结果 1", "结果 2"), inbox.pending.value.map { it.preview })
        assertTrue(stack.kernel.isSendHeld("s1"))
        stack.messages.failUserAppendAtSize = null
        assertTrue(stack.kernel.reserveUserSend("s1", "resume"))
        checkNotNull(stack.kernel.submitReservedSend(send("继续").copy(replyId = "resume"), "resume"))
        runCurrent()

        val resumed = stack.stream.requests[1].messages.flatMap { it.texts }
        assertEquals(1, resumed.count { it == "补充说明" })
        assertEquals(listOf("结果 1", "结果 2"), resumed.filter { it.startsWith("结果 ") })
        assertEquals(2, stack.stream.calls)
        assertFalse(inbox.hasPending())
    }

    @Test
    fun `工具步的回执部分落库失败 挂起并保留整批 恢复后只交付一次`() = runTest {
        val stack = buildTurnStack(backgroundScope, listOf(tools("a"), answer()))
        val parent = send("起跑")
        stack.dispatcher.onDispatch = {
            stack.post(1, parent.context)
            stack.post(2, parent.context)
            stack.messages.failUserAppendAtSize = stack.messages.rows.size + 1
        }
        stack.kernel.submit(parent)
        runCurrent()
        assertEquals(1, stack.stream.calls)
        assertEquals(listOf("结果 1"), stack.receiptRows())
        assertEquals(listOf("结果 1", "结果 2"), stack.kernel.inboxFor("s1").pending.value.map { it.preview })
        assertEquals(listOf(null), stack.messages.rows.filter { it.source == MessageSource.SUBAGENT }.map { it.receiptPlacement })
        assertTrue(stack.kernel.isSendHeld("s1"))
        assertEquals(RunState.FAILED, stack.kernel.runs().single().state)

        stack.messages.failUserAppendAtSize = null
        assertTrue(stack.kernel.reserveUserSend("s1", "resume"))
        checkNotNull(stack.kernel.submitReservedSend(send("继续").copy(replyId = "resume"), "resume"))
        runCurrent()
        assertEquals(2, stack.stream.calls)
        assertEquals(listOf("结果 1", "结果 2"), stack.stream.requests.last().messages.flatMap { it.texts }.filter { it.startsWith("结果 ") })
        assertEquals(listOf("结果 1", "结果 2"), stack.receiptRows())
        assertEquals(listOf(null, null), stack.messages.rows.filter { it.source == MessageSource.SUBAGENT }.map { it.receiptPlacement })
        assertFalse(stack.kernel.inboxFor("s1").hasPending())
    }

    private fun send(text: String) = TurnRequest.Send("s1", listOf(ChatMessagePart.Text(text)), context = RunContext.user("s1"))

    private fun TurnStack.post(number: Int, parent: RunContext) = kernel.postSubagentReceipt(
        AgentEvent("child-$number", "s1", AgentEvent.Kind.FINISHED, "结果 $number", AgentEvent.Source.SUBAGENT,
            context = parent.continuation()),
        "execution-$number",
    )

    private fun TurnStack.receiptRows() = messages.rows.filter { messages.userSources[it.id] == "subagent" }
        .map { (it.parts.single() as ChatMessagePart.Text).content }

    private fun tools(vararg ids: String) = listOf(
        ChatStreamEvent.ToolCalls(ids.map { ToolCall(it, "read_file", JsonObject(emptyMap())) }),
        ChatStreamEvent.Done(null),
    )

    private fun answer() = listOf(ChatStreamEvent.TextDelta("完成"), ChatStreamEvent.Done(null))
}
