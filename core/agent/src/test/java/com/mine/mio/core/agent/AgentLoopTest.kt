package com.mine.mio.core.agent

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.ToolCall
import com.mine.mio.core.model.session.SessionEventTypes
import com.mine.mio.core.session.SessionRecorder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 主循环单测：单步收口 / 工具回填 / 插话与排队 / 显式收口 / 取消 / 失败 / 步数闸 / beforeNextStep / rewritten / assistant 原样回传。
class AgentLoopTest {

    private val info = AgentSessionInfo("s1", "a1", "gpt-4o")
    private val userInput = listOf(PromptMessage("user", listOf("你好")))

    private fun call(id: String) = ToolCall(id, "read_file", buildJsonObject { put("path", "a.md") })

    @Test
    fun `无工具调用时一步收口并落完整事件序列`() = runTest {
        val ports = FakePorts(listOf(step("答")))
        val rec = RecordingRecorder()

        val result = AgentLoop(ports, info, rec).run(userInput)

        assertEquals(AgentStatus.COMPLETED, result.status)
        assertEquals(1, result.steps)
        assertEquals(
            listOf(
                SessionEventTypes.TURN_START,
                SessionEventTypes.STEP_START,
                SessionEventTypes.PROMPT_ASSEMBLED,
                SessionEventTypes.ASSISTANT_MESSAGE,
                SessionEventTypes.STEP_END,
                SessionEventTypes.TURN_END,
            ),
            rec.types,
        )
        assertEquals(1, ports.finished.size)
    }

    @Test
    fun `工具轮：回填 assistant 与 tool 消息后进入下一步`() = runTest {
        val ports = FakePorts(
            listOf(
                step("", listOf(call("c1"))),
                step("最终答"),
            ),
        )
        val rec = RecordingRecorder()

        val result = AgentLoop(ports, info, rec).run(userInput)

        assertEquals(2, result.steps)
        assertEquals(2, ports.requestedMessages.size)
        // 第二步的请求里必须有：首条 user + 回填的 assistant(tool_calls) + tool 结果
        val second = ports.requestedMessages[1]
        assertEquals(listOf("user", "assistant", "tool"), second.map { it.role })
        assertTrue(SessionEventTypes.TOOL_CALL in rec.types)
        assertTrue(SessionEventTypes.TOOL_RESULT in rec.types)
    }

    @Test
    fun `立即插话：步边界打断本段，分段落库一次、插话不入本轮请求`() = runTest {
        lateinit var loop: AgentLoop<List<PromptMessage>>
        val ports = FakePorts(
            listOf(step("", listOf(call("c1"))), step("第二段")),
            onRequest = { step ->
                if (step == 1) loop.steer(PromptMessage("user", listOf("补充一句")))
            },
        )
        loop = AgentLoop(ports, info, RecordingRecorder())

        loop.run(userInput)

        // 立即插话（nextStep）绝不注入本轮请求——它打断本段，由宿主开新一轮（段 2）
        assertTrue(ports.requestedMessages.none { it.any { m -> m.texts.contains("补充一句") } }, "插话不得注入本轮")
        // 第 1 步结束即探测到插话 ⇒ 本段收尾（finishSegment），不再跑第 2 步
        assertEquals(1, ports.requestedMessages.size, "段 1 在第 1 步后收尾")
        assertEquals(1, ports.segments, "分段落库恰好一次")
        assertEquals(0, ports.finished.size, "分段收尾不走 finish（否则会被当成整轮完成）")
        // 插话仍在队列里，等宿主领取后开新一轮
        assertEquals(1, loop.steers.value.size, "插话留在立即档，等宿主送达")
    }

    @Test
    fun `轮内注入：步边界领到插话，段1落库、步2请求带上插话、整轮不中断`() = runTest {
        lateinit var loop: AgentLoop<List<PromptMessage>>
        val ports = FakePorts(
            listOf(step("", listOf(call("c1"))), step("最终答")),
            onRequest = { step ->
                if (step == 1) {
                    loop.steer(
                        PromptMessage("user", listOf("补充一句")),
                        parts = listOf(com.mine.mio.core.model.ChatMessagePart.Text("补充一句")),
                    )
                }
            },
            steerInjection = true,
        )
        loop = AgentLoop(ports, info, RecordingRecorder())

        val result = loop.run(userInput)

        // 同轮继续：段 1 在工具回填后收尾，插话注入步 2 请求
        assertEquals(2, result.steps, "同轮继续跑到步 2")
        assertEquals(1, ports.segments, "段 1 恰好落库一次")
        assertEquals(1, ports.finished.size, "整轮真收口一次")
        assertTrue(ports.requestedMessages[1].any { it.texts.contains("补充一句") }, "步 2 请求必须带上插话")
        assertTrue(loop.steers.value.isEmpty(), "插话已被领取")
        assertEquals(1, ports.claimedSteers?.size, "领取数=1")
        assertEquals(1, ports.claimedSteers?.first()?.parts?.size, "原始 parts 随领取透传")
    }

    @Test
    fun `文本收口有立即插话时 插话和已就绪回执依序进入续次请求`() = runTest {
        lateinit var loop: AgentLoop<List<PromptMessage>>
        val inbox = SessionInbox()
        inbox.offerReceipt("r1", listOf(ChatMessagePart.Text("回执")))
        val ports = FakePorts(
            listOf(step("第一答"), step("第二答")),
            onRequest = { step -> if (step == 1) loop.steer(PromptMessage("user", listOf("插一句"))) },
            steerInjection = true,
            receiptContext = RunContext(),
        )
        loop = AgentLoop(ports, info, RecordingRecorder(), inbox = AgentInbox(inbox))

        val result = loop.run(userInput)

        assertEquals(2, result.steps)
        assertEquals(1, ports.segments)
        assertEquals(1, ports.finished.size)
        assertEquals(userInput, ports.requestedMessages.first())
        val second = ports.requestedMessages[1]
        assertEquals(listOf("user", "assistant", "user", "user"), second.map { it.role })
        assertEquals(listOf("你好", "第一答", "插一句", "回执"), second.flatMap { it.texts })
    }

    @Test
    fun `两段式领取：注入动作抛异常时插话留在档（未 confirm 不出队）`() = runTest {
        lateinit var loop: AgentLoop<List<PromptMessage>>
        val ports = FakePorts(
            listOf(step("", listOf(call("c1"))), step("收")),
            onRequest = { step -> if (step == 1) loop.steer(PromptMessage("user", listOf("补充一句"))) },
            steerInjection = true,
            steerThrows = true,
        )
        loop = AgentLoop(ports, info, RecordingRecorder())

        val thrown = runCatching { loop.run(userInput) }.exceptionOrNull()

        // 端口异常原样上抛（失败语义不变）
        assertTrue(thrown is IllegalStateException)
        // 关键：插话从未出队（未 confirm）——落库失败的输入不丢，宿主收口后驱动器照常送达
        assertEquals(1, loop.steers.value.size, "注入失败 ⇒ 插话留在立即档")
        assertEquals("补充一句", inboxText(loop), "留档条目文本完好")
    }

    // 从 inbox 立即档快照之外拿原文（peek 再看一眼——两段式下条目仍在档）
    private fun inboxText(loop: AgentLoop<List<PromptMessage>>): String? =
        loop.takeNextPending().singleOrNull()?.message?.texts?.singleOrNull()

    @Test
    fun `无插话时：正常跑完全程，finish 一次、不触发分段`() = runTest {
        val rec = RecordingRecorder()
        val ports = FakePorts(listOf(step("第一答")))
        val loop = AgentLoop(ports, info, rec)

        val result = loop.run(userInput)

        assertEquals(1, result.steps)
        assertEquals(1, rec.count(SessionEventTypes.TURN_START))
        assertEquals(1, ports.finished.size, "只在真正收口时落库一次")
        assertEquals(0, ports.segments, "没有插话就不该分段")
    }

    @Test
    fun `followup 只入队：本 run 不续跑，等宿主逐条送达`() = runTest {
        lateinit var loop: AgentLoop<List<PromptMessage>>
        val rec = RecordingRecorder()
        val ports = FakePorts(listOf(step("答一")))
        loop = AgentLoop(ports, info, rec)
        loop.followUp(PromptMessage("user", listOf("第二问")))

        val result = loop.run(userInput)

        assertEquals(1, rec.count(SessionEventTypes.TURN_START), "排队不得在本 run 内续跑")
        assertEquals(1, rec.count(SessionEventTypes.TURN_END))
        assertEquals(1, ports.finished.size)
        assertEquals(1, result.steps)
        assertEquals(1, loop.queued.value.size, "排队应留在队列等送达")
        val next = loop.takeNextPending().single()
        assertEquals(PendingKind.TURN, next.kind, "送达口按序取一条")
        assertTrue(next.message.texts.contains("第二问"), "取到的应是排队那条")
        assertTrue(loop.queued.value.isEmpty(), "取走后队列为空")
    }

    @Test
    fun `显式收口：concludesTurn 不再等模型自然停`() = runTest {
        val ports = FakePorts(listOf(step("到此为止", listOf(call("c1")), conclude = true)))

        val result = AgentLoop(ports, info, RecordingRecorder()).run(userInput)

        assertEquals(1, result.steps)
        assertEquals(0, ports.toolsExecuted)
    }

    @Test
    fun `取消：发 ABORTED 终局并原样抛出`() = runTest {
        val rec = RecordingRecorder()
        val ports = FakePorts(listOf(step("x")), onRequest = { throw CancellationException("stop") })

        val thrown = runCatching { AgentLoop(ports, info, rec).run(userInput) }.exceptionOrNull()
        assertTrue(thrown is CancellationException, "应原样抛出取消")
        assertEquals(SessionEventTypes.TURN_END, rec.types.last())
        assertEquals("aborted", rec.turnEndReason)
    }

    @Test
    fun `失败：发 FAILED 终局并原样抛出`() = runTest {
        val rec = RecordingRecorder()
        val ports = FakePorts(listOf(step("x")), onRequest = { error("断网") })

        val thrown = runCatching { AgentLoop(ports, info, rec).run(userInput) }.exceptionOrNull()
        assertTrue(thrown is IllegalStateException, "应原样抛出失败")
        assertEquals("failed", rec.turnEndReason)
    }

    @Test
    fun `步数闸：默认不设硬上限可超过64步自然收口`() = runTest {
        val rec = RecordingRecorder()
        val steps = List(70) { step("", listOf(call("c$it"))) } + step("71步自然完成")
        val ports = FakePorts(steps)

        val result = AgentLoop(ports, info, rec).run(userInput)
        assertEquals(AgentStatus.COMPLETED, result.status)
        assertEquals(71, result.steps)
        assertEquals("completed", rec.turnEndReason)
        assertEquals(71, ports.requestedMessages.size)
    }

    @Test
    fun `步数闸：显式指定可选上限时到达后软着陆汇报并完成`() = runTest {
        val rec = RecordingRecorder()
        val many = List(3) { step("", listOf(call("c$it"))) } + step("最终进度总结")
        val ports = FakePorts(many)

        val result = AgentLoop(ports, info, rec, maxSteps = 3).run(userInput)
        assertEquals(AgentStatus.COMPLETED, result.status, "到达可选步数上限应软着陆 COMPLETED，而非抛错 FAILED")
        assertEquals(3, result.steps)
        assertEquals("completed", rec.turnEndReason)
        assertEquals(1, ports.finalSummaries)
        assertEquals(1, ports.finished.size)
    }

    @Test
    fun `beforeNextStep：整体改写（压缩）在下一步请求前生效`() = runTest {
        val ports = FakePorts(
            listOf(step("", listOf(call("c1"))), step("收")),
            onBeforeNext = { _, msgs -> msgs.take(2) }, // 模拟清旧/压缩后的表
        )

        AgentLoop(ports, info, RecordingRecorder()).run(userInput)

        assertEquals(2, ports.requestedMessages[1].size)
    }

    @Test
    fun `rewritten：端口改写后的消息表接管后续步骤`() = runTest {
        val ports = FakePorts(
            listOf(step("", listOf(call("c1"))), step("收")),
            rewriteAt = 1,
        )

        AgentLoop(ports, info, RecordingRecorder()).run(userInput)

        // 第 1 步被改写为「只剩 user」；第 2 步请求应看到该表 + assistant + tool
        val second = ports.requestedMessages[1]
        assertEquals("user", second.first().role)
        assertEquals(3, second.size)
    }

    @Test
    fun `assistant：端口提供的原样消息优先于循环合成`() = runTest {
        val ports = FakePorts(
            listOf(step("", listOf(call("c1"))), step("收")),
            assistantOverride = PromptMessage("assistant", listOf("原文带签名"), toolCalls = listOf(call("c1"))),
        )

        AgentLoop(ports, info, RecordingRecorder()).run(userInput)

        val second = ports.requestedMessages[1]
        assertTrue(second.any { it.texts.contains("原文带签名") }, "应原样回传端口给的 assistant 消息")
    }

    // ---- 夹具 ----
    // FakePorts 见 FakeAgentPorts.kt（自本文件拆出守 300 硬门）

    private fun step(
        text: String,
        calls: List<ToolCall> = emptyList(),
        conclude: Boolean = false,
    ) = AgentStepResult(text, calls, TokenUsage(promptTokens = 1, completionTokens = 1), conclude)
}
