package com.mine.mio.core.kernel

import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.domain.session.SessionTurnRequest
import com.mine.mio.core.domain.session.SessionTurnResult
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.ToolCall
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 验收 D（服务化方案 §4）：JVM 测试不 import 任何 feature.*——用真 TurnPipelines（四管道分派）+
// 真 SendTurnPipeline/SubagentTurnRunner + 真 ChatGenerationRunner/ChatPromptAssembler（内置默认预设回落）
// + 假仓储/假网络/假表现层，跑通「submit → 解析 → 落用户行 → 生成 → 落回复 → 终局」。
// 内核自持一轮（会话引擎收编 P9）由本文件机器证明。
class ServiceTurnTest {

    private fun text(s: String): ChatStreamEvent = ChatStreamEvent.TextDelta(s)
    private fun done(): ChatStreamEvent = ChatStreamEvent.Done(TokenUsage(promptTokens = 10, completionTokens = 5))
    private fun toolCall(id: String, name: String): ToolCall = ToolCall(id, name, buildJsonObject { put("x", 1) })

    private fun userRow(id: String, txt: String) =
        ChatMessage(id = id, role = ChatRole.User, parts = listOf(ChatMessagePart.Text(txt)), slotId = id)

    private fun assistantRow(id: String, txt: String) =
        ChatMessage(id = id, role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Text(txt)), slotId = id)

    @Test
    fun `自持 Send：内核自己落用户行并经端口落回复`() = runTest {
        val stack = buildTurnStack(backgroundScope, listOf(listOf(text("你好"), done())))

        val runId = stack.kernel.submit(
            TurnRequest.Send("s1", listOf(ChatMessagePart.Text("hi")), source = RunSource.SCHEDULE),
        )
        runCurrent()
        stack.kernel.await(runId)

        // 用户行：内核自落（source = 唤醒源小写）
        assertEquals(1, stack.messages.rows.count { it.role == ChatRole.User })
        assertEquals("schedule", stack.messages.lastUserSource)
        // 表现层：登记一枚在飞 + 落一条回复（经端口，不直写 UI）
        assertEquals(1, stack.presenter.registers.size)
        assertEquals(1, stack.presenter.persistReplies.size)
        assertTrue(stack.presenter.persistReplies[0].parts.any { it is ChatMessagePart.Text && it.content == "你好" })
        // 终局：run 记录 COMPLETED、会话回 IDLE
        assertEquals(RunState.COMPLETED, stack.kernel.runs().single { it.runId == runId }.state)
        assertEquals(SessionMode.IDLE, stack.kernel.observe("s1").value.mode)
    }

    @Test
    fun `UI 姿态 Send：预办事实被尊重（不重落用户行）`() = runTest {
        val stack = buildTurnStack(backgroundScope, listOf(listOf(text("答"), done())))
        stack.messages.rows += userRow("u1", "预办的用户行")

        val runId = stack.kernel.submit(
            TurnRequest.Send(
                sessionId = "s1",
                input = listOf(ChatMessagePart.Text("hi")),
                replyId = "r1",
                persistedUserId = "u1",
                promptHistory = listOf(userRow("u1", "预办的用户行")),
                assistantId = "a1",
            ),
        )
        runCurrent()
        stack.kernel.await(runId)

        // 预办尊重：用户行不重落
        assertEquals(1, stack.messages.rows.count { it.role == ChatRole.User }, "预办用户行不重复落库")
        assertNull(stack.messages.lastUserSource)
        assertEquals("r1", stack.presenter.persistReplies.single().replyId)
    }

    @Test
    fun `工具轮：两步收口，工具结果回填进回复 parts`() = runTest {
        val stack = buildTurnStack(
            backgroundScope,
            listOf(
                listOf(text("先查"), ChatStreamEvent.ToolCalls(listOf(toolCall("c1", "read_file"))), done()),
                listOf(text("最终答"), done()),
            ),
        )

        val runId = stack.kernel.submit(
            TurnRequest.Send("s1", listOf(ChatMessagePart.Text("hi")), source = RunSource.JOB),
        )
        runCurrent()
        stack.kernel.await(runId)

        assertEquals(2, stack.stream.calls, "两轮请求")
        assertEquals(1, stack.dispatcher.calls)
        val parts = stack.presenter.persistReplies.single().parts
        assertTrue(parts.filterIsInstance<ChatMessagePart.Tool>().any { it.toolCallId == "c1" }, "工具结果回填成 Tool part")
        assertTrue(parts.any { it is ChatMessagePart.Text && it.content == "最终答" })
    }

    @Test
    fun `Regenerate 用户目标：清下游重答`() = runTest {
        val stack = buildTurnStack(backgroundScope, listOf(listOf(text("重答"), done())))
        stack.messages.rows += userRow("u0", "原问题")
        stack.messages.rows += assistantRow("a0", "旧答")

        val runId = stack.kernel.submit(
            TurnRequest.Regenerate(sessionId = "s1", targetMessageId = "u0", replyId = "r9", assistantId = "a1"),
        )
        runCurrent()
        stack.kernel.await(runId)

        assertEquals("u0", stack.messages.resetAfterCalled, "用户目标先清下游")
        assertEquals("r9", stack.presenter.persistReplies.single().replyId)
    }

    @Test
    fun `Regenerate 助手目标：单轨截断本条及全部下游后走 persistReply`() = runTest {
        val stack = buildTurnStack(backgroundScope, listOf(listOf(text("新版"), done())))
        stack.messages.rows += userRow("u0", "问题1")
        stack.messages.rows += assistantRow("a0", "旧答1")
        stack.messages.rows += userRow("u1", "问题2")
        stack.messages.rows += assistantRow("a1", "旧答2")

        val runId = stack.kernel.submit(
            TurnRequest.Regenerate(sessionId = "s1", targetMessageId = "a0", replyId = "r8", assistantId = "a1"),
        )
        runCurrent()
        stack.kernel.await(runId)

        assertNull(stack.messages.resetAfterCalled)
        assertEquals("a0", stack.messages.resetFromCalled, "助手目标必须连同下游一起单轨截断")
        assertEquals(listOf("u0"), stack.messages.rows.map { it.id }, "截断后仅保留 u0，u1/a1 与旧 a0 均被移除")
        assertEquals("r8", stack.presenter.persistReplies.single().replyId)
        assertTrue(stack.presenter.persistRegenerates.isEmpty(), "不再派生多版本分支")
    }

    @Test
    fun `Regenerate 首条用户消息前的开场白：直接跳过不删除不生成`() = runTest {
        val stack = buildTurnStack(backgroundScope, listOf(listOf(text("不应调用"), done())))
        stack.messages.rows += assistantRow("g0", "开场白")

        val runId = stack.kernel.submit(
            TurnRequest.Regenerate(sessionId = "s1", targetMessageId = "g0", replyId = "r_skip", assistantId = "a1"),
        )
        runCurrent()
        stack.kernel.await(runId)

        assertNull(stack.messages.resetFromCalled)
        assertEquals(listOf("g0"), stack.messages.rows.map { it.id })
        assertEquals(0, stack.stream.calls)
        assertTrue(stack.presenter.persistReplies.isEmpty())
    }

    @Test
    fun `信封流与快照：seq 单调、wire 往返、中途接入拿全状态`() = runTest {
        val stack = buildTurnStack(backgroundScope, listOf(listOf(text("你好"), done())))
        val envelopes = mutableListOf<com.mine.mio.core.kernel.KernelEventEnvelope>()
        val job = backgroundScope.launch { stack.kernel.wireEvents.collect { envelopes += it } }
        runCurrent() // 先订阅再提交——中途接入姿态

        val runId = stack.kernel.submit(
            TurnRequest.Send("s1", listOf(ChatMessagePart.Text("hi")), source = RunSource.EXTERNAL),
        )
        runCurrent()
        stack.kernel.await(runId)
        job.cancel()

        // 信封：seq 每会话单调不重复
        assertTrue(envelopes.isNotEmpty(), "信封流与原始事件同源双发")
        assertEquals(envelopes.map { it.seq }.sorted(), envelopes.map { it.seq }, "seq 单调不减")
        assertEquals(envelopes.map { it.seq }.distinct().size, envelopes.size, "seq 不重复")
        // 每个 wire 信封可编码往返（协议冻结的活体校验）
        envelopes.forEach { env ->
            assertEquals(env.event, com.mine.mio.core.kernel.wire.KernelWire.decode(com.mine.mio.core.kernel.wire.KernelWire.encode(env)))
        }
        // 快照：终局后状态 + 在飞相位 + 时间线一次拿全（第二消费者中途接入的起手式）
        // 时间线含内核自落的用户行；助手行走表现层端口（假件只记录不落表——落库断言见自持 Send 用例）
        val snap = stack.kernel.snapshot("s1")
        assertEquals(SessionMode.IDLE, snap.view.mode)
        assertNull(snap.live)
        assertEquals(1, snap.timeline.count { it.role == ChatRole.User })
    }

    @Test
    fun `Subagent：真子代理管线自持一轮并回调终局`() = runTest {
        val stack = buildTurnStack(backgroundScope, listOf(listOf(text("子答"), done())))
        var finished: SessionTurnResult? = null

        val runId = stack.kernel.submit(
            TurnRequest.Subagent(
                sessionId = "s1",
                replyId = "sub-reply",
                spec = SessionTurnRequest(
                    sessionId = "s1",
                    input = listOf(ChatMessagePart.Text("子代理问")),
                    onFinished = { finished = it },
                ),
            ),
        )
        runCurrent()
        stack.kernel.await(runId)

        // 子代理管线直落 messageRepo（不经表现层端口）
        assertEquals(1, stack.messages.rows.count { it.role == ChatRole.User })
        assertEquals(1, stack.messages.rows.count { it.role == ChatRole.Assistant && it.parts.any { p -> p is ChatMessagePart.Text && p.content == "子答" } })
        assertEquals("sub-reply", stack.messages.rows.single { it.role == ChatRole.Assistant }.id)
        assertTrue(stack.presenter.persistReplies.isEmpty(), "子代理不经表现层端口")
        val result = finished
        assertEquals(SessionTurnResult.Status.COMPLETED, result?.status)
        assertEquals("sub-reply", result?.messageId, "终局上报与流式回复共用消息 ID")
    }
}
