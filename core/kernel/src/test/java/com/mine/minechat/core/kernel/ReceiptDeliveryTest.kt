package com.mine.minechat.core.kernel

import com.mine.minechat.core.agent.TurnExecutor
import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.agent.orchestrate.FlowTurnPort
import com.mine.minechat.core.agent.orchestrate.ReceiptDelivery
import com.mine.minechat.core.domain.tool.AgentEvent
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.RunMode
import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.model.SessionConfig
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

@OptIn(ExperimentalCoroutinesApi::class)
class ReceiptDeliveryTest {
    @TempDir
    lateinit var dir: File

    @Test
    fun `父 run 收口只开一次 后续请求带齐六份并依序落在同一条链`() = runTest {
        val stack = buildTurnStack(backgroundScope, listOf(answer(), answer()))
        val parent = CompletableDeferred<Unit>()
        val executor = checkNotNull(stack.kernel.executor)
        stack.kernel.executor = TurnExecutor { request, listener ->
            if ((request as TurnRequest.Send).source == RunSource.USER) parent.await()
            executor.execute(request, listener)
        }
        stack.kernel.submitUser(send("翻译首轮"))
        runCurrent()
        (1..6).forEach { stack.kernel.post(it) }
        assertEquals(6, stack.kernel.inboxFor("s1").pending.value.size)
        parent.complete(Unit)
        runCurrent()

        assertEquals(2, stack.kernel.runs().size)
        assertEquals(2, stack.stream.requests.size)
        val receiptTexts = (1..6).map { "结果 $it" }
        val texts = stack.stream.requests.last().messages.flatMap { it.texts }
        assertTrue(texts.any { "翻译首轮" in it })
        assertEquals(receiptTexts, texts.filter { it.startsWith("结果 ") })
        assertEquals(setOf("subagent"), stack.messages.userSources.values.drop(1).toSet())
        val rows = stack.messages.rows
        assertEquals(rows.dropLast(1).map { it.id }, rows.drop(1).map { it.parentId })
        assertEquals(rows.last().id, stack.presenter.persistReplies.last().parentOrTarget)
    }

    @Test
    fun `空闲唤醒和在飞积压依次领取三一二`() = runTest {
        val started = mutableListOf<TurnRequest.Send>()
        val gates = mutableListOf<CompletableDeferred<Unit>>()
        val kernel = AgentKernel(backgroundScope).apply {
            executor = TurnExecutor { request, listener ->
                started += request as TurnRequest.Send
                val gate = CompletableDeferred<Unit>()
                gates += gate
                listener.onReceiptsPersisted()
                gate.await()
            }
        }
        kernel.submitUser(send("起跑"))
        listOf(2, 1, 3).forEach { kernel.post(it) }
        runCurrent()
        gates.last().complete(Unit)
        runCurrent()
        assertEquals(listOf("结果 2", "结果 1", "结果 3"), started.last().receiptTexts())
        gates.last().complete(Unit)
        runCurrent()
        kernel.post(4)
        kernel.post(5)
        kernel.post(6)
        runCurrent()
        assertEquals(listOf("结果 4"), started.last().receiptTexts())
        gates.last().complete(Unit)
        runCurrent()
        assertEquals(listOf("结果 5", "结果 6"), started.last().receiptTexts())
        assertEquals(4, started.size)
    }

    @Test
    fun `Stop 后保留回执 恢复发送用原用户身份和新回复锚`() = runTest {
        val stack = buildTurnStack(backgroundScope, listOf(answer()))
        val kernel = stack.kernel
        kernel.cancelSessionAndHold("s1")
        kernel.post(1)
        assertTrue(kernel.reserveUserSend("s1", "failed-preparation"))
        kernel.releaseUserSend("s1", "failed-preparation")
        assertTrue(kernel.reserveUserSend("s1", "new-reply"))
        kernel.post(2)
        runCurrent()
        assertTrue(stack.stream.requests.isEmpty())

        val partial = ChatMessage("partial", ChatRole.Assistant, listOf(ChatMessagePart.Text("原半截回复")))
        stack.messages.rows += partial
        val input = listOf(ChatMessagePart.Image("https://example.com/a.png"), ChatMessagePart.Text("继续整理"))
        stack.messages.appendUser("s1", "actual-user", input, partial.id, "user")
        val request = TurnRequest.Send("s1", input, replyId = "new-reply", persistedUserId = "actual-user",
            promptHistory = listOf(partial), context = com.mine.minechat.core.model.RunContext.user("s1"))
        assertNull(kernel.submitReservedSend(request, "failed-preparation"))
        checkNotNull(kernel.submitReservedSend(request, "new-reply"))
        runCurrent()

        val modelMessages = stack.stream.requests.single().messages
        assertEquals(listOf("原半截回复", "继续整理", "结果 1", "结果 2"),
            modelMessages.flatMap { it.texts }.filter { it in setOf("原半截回复", "继续整理", "结果 1", "结果 2") })
        assertEquals("https://example.com/a.png", modelMessages.flatMap { it.images }.single().url)
        assertEquals(RunSource.USER, kernel.runs().single().source)
        assertEquals("partial", stack.messages.rows[1].parentId)
        assertEquals("actual-user", stack.messages.rows[2].parentId)
        assertEquals("new-reply", stack.presenter.persistReplies.single().replyId)
        assertEquals(stack.messages.rows.last().id, stack.presenter.persistReplies.single().parentOrTarget)
    }

    @Test
    fun `Stop 在执行体启动前也能交接 仅新发送领取回执`() = runTest {
        val requests = mutableListOf<TurnRequest.Send>()
        val kernel = AgentKernel(backgroundScope).apply {
            executor = TurnExecutor { request, listener ->
                requests += request as TurnRequest.Send
                listener.onReceiptsPersisted()
            }
        }
        val stopped = kernel.submitUser(send("旧输入"))
        kernel.cancelSessionAndHold("s1")
        kernel.post(1)
        assertTrue(kernel.reserveUserSend("s1", "next"))
        runCurrent()
        assertTrue(kernel.awaitSendingSlot("s1", "next"))
        assertTrue(requests.isEmpty())
        assertEquals(RunState.CANCELLED, kernel.runs().single { it.runId == stopped }.state)
        checkNotNull(kernel.submitReservedSend(send("恢复").copy(replyId = "next"), "next"))
        runCurrent()
        assertEquals(listOf("结果 1"), requests.single().receiptTexts())
    }

    @Test
    fun `父轮以文本收口 已到回执独立合批 两条相同待发各占一轮`() = runTest {
        val stack = buildTurnStack(backgroundScope, List(4) { answer() })
        val kernel = stack.kernel
        val started = mutableListOf<TurnRequest.Send>()
        val runOrder = mutableListOf<RunId>()
        val executor = checkNotNull(kernel.executor)
        kernel.executor = TurnExecutor { request, listener ->
            started += request as TurnRequest.Send
            runOrder += checkNotNull(kernel.observe("s1").value.activeRunId)
            executor.execute(request, listener)
        }
        kernel.submitUser(send("起跑"))
        val first = kernel.submitUser(send("你好"))
        kernel.post(3)
        val second = kernel.submitUser(send("你好"))
        kernel.post(1)
        kernel.post(2)
        runCurrent()
        assertEquals(listOf(RunSource.USER, RunSource.SUBAGENT, RunSource.USER, RunSource.USER), started.map { it.source })
        assertEquals(listOf("结果 3", "结果 1", "结果 2"), started[1].receiptTexts())
        assertTrue(started[1].input.isEmpty())
        assertTrue(started.filter { it.source == RunSource.USER }.all { it.receipts.isEmpty() })
        assertEquals(listOf(0, 0, 1, 2), stack.stream.requests.map { request -> request.messages.flatMap { it.texts }.count { it == "你好" } })
        assertEquals(listOf(first, second), runOrder.drop(2))
        assertEquals(listOf("结果 3", "结果 1", "结果 2"), stack.stream.requests[1].messages.flatMap { it.texts }.filter { it.startsWith("结果 ") })
    }

    @Test
    fun `落库中途失败保留批次 继续时沿已有前缀追加`() = runTest {
        val stack = buildTurnStack(backgroundScope, listOf(answer()))
        val kernel = stack.kernel
        kernel.cancelSessionAndHold("s1")
        kernel.post(1)
        kernel.post(2)
        stack.messages.failUserAppendAtSize = 2
        kernel.submitUser(send("第一次尝试"))
        runCurrent()
        assertTrue(kernel.isSendHeld("s1"))
        assertEquals(RunState.FAILED, kernel.runs().single().state)
        assertEquals(listOf("结果 1", "结果 2"), kernel.inboxFor("s1").pending.value.map { it.preview })
        assertTrue(stack.stream.requests.isEmpty())

        stack.messages.failUserAppendAtSize = null
        kernel.submitUser(send("恢复"))
        runCurrent()
        val rows = stack.messages.rows
        assertEquals(4, rows.size)
        assertEquals(rows.dropLast(1).map { it.id }, rows.drop(1).map { it.parentId })
        assertEquals(listOf("结果 1", "结果 2"),
            stack.stream.requests.single().messages.flatMap { it.texts }.filter { it.startsWith("结果 ") })
        assertFalse(kernel.inboxFor("s1").hasPending())
    }

    @Test
    fun `领取未确认的回执仍从文件恢复 显式继续才消费`() = runTest {
        val io = UnconfinedTestDispatcher(testScheduler)
        val kernel = AgentKernel(backgroundScope, FileKernelStore(dir, backgroundScope, io)).apply {
            executor = TurnExecutor { _, _ -> CompletableDeferred<Unit>().await() }
        }
        kernel.post(1)
        runCurrent()
        assertTrue(kernel.inboxFor("s1").pending.value.isEmpty())
        val recovered = AgentKernel(backgroundScope, FileKernelStore(dir, backgroundScope, io))
        recovered.recover()
        val requests = mutableListOf<TurnRequest.Send>()
        recovered.executor = TurnExecutor { request, listener ->
            requests += request as TurnRequest.Send
            listener.onReceiptsPersisted()
        }
        recovered.post(2)
        runCurrent()
        assertTrue(requests.isEmpty())
        recovered.submitUser(send("恢复"))
        runCurrent()
        assertEquals(listOf("结果 1", "结果 2"), requests.single().receiptTexts())
    }

    @Test
    fun `FLOW 在入口取得独立回执且不改变原始用户输入`() = runTest {
        val inputs = mutableListOf<Pair<TurnRequest.Send, ReceiptDelivery>>()
        var flowContext: com.mine.minechat.core.model.RunContext? = null
        val stack = buildTurnStack(backgroundScope, emptyList(), flowPort = FlowTurnPort { request, _, identity, _, _, receipts ->
            flowContext = identity.context
            inputs += request to checkNotNull(receipts)
        })
        val parent = stack.sessions.rows.getValue("s1")
        stack.sessions.rows["s1"] = parent.copy(config = SessionConfig(runMode = RunMode.FLOW))
        stack.kernel.cancelSessionAndHold("s1")
        stack.kernel.post(2)
        stack.kernel.post(1)
        stack.kernel.submitUser(send("原流程输入"))
        runCurrent()
        val (request, delivery) = inputs.single()
        assertEquals(request.context, flowContext)
        assertEquals(listOf(ChatMessagePart.Text("原流程输入")), request.input)
        assertEquals(listOf("结果 2", "结果 1"), delivery.messages.flatMap { it.texts })
        assertEquals(stack.messages.rows.last().id, delivery.parentId)
        assertTrue(stack.kernel.inboxFor("s1").pending.value.isEmpty())
    }

    private fun send(text: String) = TurnRequest.Send("s1", listOf(ChatMessagePart.Text(text)),
        context = com.mine.minechat.core.model.RunContext.user("s1"))

    private fun AgentKernel.submitUser(request: TurnRequest.Send): RunId {
        if (!isSendHeld(request.sessionId)) return submit(request)
        val token = java.util.UUID.randomUUID().toString()
        check(reserveUserSend(request.sessionId, token))
        return checkNotNull(submitReservedSend(request.copy(replyId = token), token))
    }

    private fun answer() = listOf(ChatStreamEvent.TextDelta("完成"), ChatStreamEvent.Done(null))

    private fun AgentKernel.post(number: Int) = postSubagentReceipt(
        AgentEvent("child-$number", "s1", AgentEvent.Kind.FINISHED, "结果 $number", AgentEvent.Source.SUBAGENT),
        "execution-$number",
    )

    private fun TurnRequest.Send.receiptTexts() = receipts.flatMap { it.message.texts }
}
