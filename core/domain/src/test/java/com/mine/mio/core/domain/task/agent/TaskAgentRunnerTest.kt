package com.mine.mio.core.domain.task.agent

import com.mine.mio.core.domain.task.FakeStreamRepository
import com.mine.mio.core.domain.task.TEST_WIRE_ID
import com.mine.mio.core.domain.task.testProvider
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.ToolCall
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.model.TokenUsage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject

// TaskAgentRunner 契约测试：回环 / 单发 / usage / 取消 / 异常 / 进度。
// 钉底座本身；消费者壳由各自模块测试回归。
class TaskAgentRunnerTest {

    private fun spec(
        seed: List<PromptMessage> = listOf(
            PromptMessage("system", listOf("sys")),
            PromptMessage("user", listOf("ask")),
        ),
        tools: List<Tool> = emptyList(),
        maxSteps: Int = 1,
        onProgress: ((TaskAgentProgress) -> Unit)? = null,
    ) = TaskAgentSpec(
        seed = seed,
        model = ModelInfo("model", TEST_WIRE_ID, "Model", testProvider().id),
        provider = testProvider(),
        tools = tools,
        maxSteps = maxSteps,
        onProgress = onProgress,
    )

    private fun call(id: String = "c1", name: String = "tool_a") =
        ToolCall(id = id, name = name, arguments = JsonObject(emptyMap()))

    private fun usage(prompt: Int, cached: Int, completion: Int) =
        TokenUsage(promptTokens = prompt, cachedTokens = cached, completionTokens = completion)

    private class FakeTool(
        name: String,
        private val result: ToolResultContent = ToolResultContent("已写入 背景（v1）"),
    ) : Tool {
        val invoked = java.util.concurrent.atomic.AtomicInteger()
        override val definition = ToolDefinition(
            name = name,
            description = "",
            inputSchema = JsonObject(emptyMap()),
            source = ToolSource.LOCAL,
        )
        override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent {
            invoked.incrementAndGet()
            return result
        }
    }

    // 单发形态：种子透传、请求体（wire 名 + 无工具）、TextDelta 拼接、usage 原样透出。
    @Test
    fun `单发请求体与终稿`() = runBlocking {
        val repo = FakeStreamRepository { _, _ ->
            listOf(ChatStreamEvent.TextDelta("A"), ChatStreamEvent.TextDelta("B"), ChatStreamEvent.Done(usage(10, 0, 5)))
        }
        val base = spec()
        val model = base.model.copy(temperature = 0f, topP = 0.85f, maxOutputTokens = 512)
        val outcome = TaskAgentRunner(repo).run(base.copy(model = model))

        val success = assertIs<TaskAgentOutcome.Success>(outcome)
        assertEquals("AB", success.result.text)
        assertEquals(usage(10, 0, 5), success.result.usage)
        assertEquals(1, success.result.steps)
        val request = repo.requests.single()
        assertEquals(TEST_WIRE_ID, request.modelId)
        assertEquals(0f, request.temperature)
        assertEquals(0.85f, request.topP)
        assertEquals(512, request.maxTokens)
        assertTrue(request.tools.isEmpty())
        assertEquals(listOf("system", "user"), request.messages.map { it.role })
    }

    // 单发形态忽略模型幻觉的 ToolCalls 事件：不执行、不追加历史、只有一次请求。
    @Test
    fun `单发忽略幻觉工具调用`() = runBlocking {
        val tool = FakeTool("tool_a")
        val repo = FakeStreamRepository { _, _ ->
            listOf(ChatStreamEvent.ToolCalls(listOf(call())), ChatStreamEvent.TextDelta("终稿"), ChatStreamEvent.Done())
        }
        val outcome = TaskAgentRunner(repo).run(spec()) // 单发 = 工具集空；幻觉调用对空工具集当没看见

        val success = assertIs<TaskAgentOutcome.Success>(outcome)
        assertEquals("终稿", success.result.text)
        assertEquals(0, tool.invoked.get())
        assertEquals(1, repo.requests.size)
    }

    // 回环形态：第一轮 ToolCalls → 工具执行 → assistant/tool 回填 → 第二轮自然收尾；usage 两轮求和。
    @Test
    fun `回环工具回填与usage求和`() = runBlocking {
        val tool = FakeTool("tool_a", ToolResultContent("已写入 背景（v1）"))
        val repo = FakeStreamRepository { request, nth ->
            if (nth == 1) {
                listOf(ChatStreamEvent.TextDelta("一"), ChatStreamEvent.ToolCalls(listOf(call())), ChatStreamEvent.Done(usage(100, 20, 50)))
            } else {
                assertEquals(4, request.messages.size, "第二轮应带上回填历史")
                listOf(ChatStreamEvent.TextDelta("终稿"), ChatStreamEvent.Done(usage(10, 0, 5)))
            }
        }
        val outcome = TaskAgentRunner(repo).run(spec(tools = listOf(tool), maxSteps = 4))

        val success = assertIs<TaskAgentOutcome.Success>(outcome)
        assertEquals("终稿", success.result.text)
        assertEquals(2, success.result.steps)
        assertEquals(usage(110, 20, 55), success.result.usage)
        assertEquals(1, tool.invoked.get())
        // 回填形态：assistant 带 toolCalls；tool 结果带 id 与函数名
        val assistant = repo.requests[1].messages[2]
        assertEquals("assistant", assistant.role)
        assertEquals(listOf("一"), assistant.texts)
        assertEquals(listOf(call()), assistant.toolCalls)
        val toolMsg = repo.requests[1].messages[3]
        assertEquals("tool", toolMsg.role)
        assertEquals("c1", toolMsg.toolCallId)
        assertEquals("tool_a", toolMsg.toolName)
        assertEquals(listOf("已写入 背景（v1）"), toolMsg.texts)
    }

    // 未知工具：不炸，回填「❌ 未知工具」可读错误继续回环。
    @Test
    fun `未知工具回填可读错误`() = runBlocking {
        val repo = FakeStreamRepository { _, nth ->
            if (nth == 1) listOf(ChatStreamEvent.ToolCalls(listOf(call(name = "ghost"))), ChatStreamEvent.Done())
            else listOf(ChatStreamEvent.TextDelta("收"), ChatStreamEvent.Done())
        }
        val outcome = TaskAgentRunner(repo).run(spec(tools = listOf(FakeTool("tool_a")), maxSteps = 4))

        assertIs<TaskAgentOutcome.Success>(outcome)
        assertEquals(listOf("❌ 未知工具 ghost。"), repo.requests[1].messages[3].texts)
    }

    // 流层失败事件：reason 原样返回，不抛异常。
    @Test
    fun `流层失败事件原样返回`() = runBlocking {
        val repo = FakeStreamRepository { _, _ -> listOf(ChatStreamEvent.Failed("上游 500")) }
        val outcome = TaskAgentRunner(repo).run(spec())

        val failed = assertIs<TaskAgentOutcome.Failed>(outcome)
        assertEquals("上游 500", failed.reason)
    }

    // 步数闸耗尽：回环型未自然收尾 → 耗尽态带账本（usage 仍累计）。
    @Test
    fun `步数耗尽返回耗尽态`() = runBlocking {
        val repo = FakeStreamRepository { _, _ ->
            listOf(ChatStreamEvent.ToolCalls(listOf(call())), ChatStreamEvent.Done(usage(1, 0, 1)))
        }
        val outcome = TaskAgentRunner(repo).run(spec(tools = listOf(FakeTool("tool_a")), maxSteps = 2))

        val exhausted = assertIs<TaskAgentOutcome.StepsExhausted>(outcome)
        assertEquals(2, exhausted.result.steps)
        assertEquals(usage(2, 0, 2), exhausted.result.usage)
        assertEquals("", exhausted.result.text)
    }

    // 流层抛出的运行异常原样上抛，runner 不吞。
    @Test
    fun `流层异常原样上抛`() {
        val repo = FakeStreamRepository { _, _ -> error("网络炸了") }
        val ex = assertFailsWith<IllegalStateException> { runBlocking { TaskAgentRunner(repo).run(spec()) } }
        assertEquals("网络炸了", ex.message)
    }

    // 取消不被吞成失败，透传给消费者壳。
    @Test
    fun `取消异常透传`() {
        val repo = FakeStreamRepository { _, _ -> throw CancellationException("scope gone") }
        assertFailsWith<CancellationException> { runBlocking { TaskAgentRunner(repo).run(spec()) } }
    }

    // 进度事件序列：步始 → 工具起跑 → 工具结果 → 下一轮步始；单发不挂回调即零事件。
    @Test
    fun `进度事件序列`() = runBlocking {
        val events = mutableListOf<TaskAgentProgress>()
        val repo = FakeStreamRepository { _, nth ->
            if (nth == 1) listOf(ChatStreamEvent.ToolCalls(listOf(call())), ChatStreamEvent.Done())
            else listOf(ChatStreamEvent.TextDelta("终"), ChatStreamEvent.Done())
        }
        TaskAgentRunner(repo).run(
            spec(tools = listOf(FakeTool("tool_a")), maxSteps = 4) { events += it },
        )

        assertEquals(
            listOf(
                TaskAgentProgress(step = 1, toolName = null, resultText = null),
                // 工具起跑：执行中即显行——子代理页 running 工具行的驱动源
                TaskAgentProgress(step = 1, toolName = "tool_a", resultText = null),
                TaskAgentProgress(step = 1, toolName = "tool_a", resultText = "已写入 背景（v1）"),
                TaskAgentProgress(step = 2, toolName = null, resultText = null),
            ),
            events,
        )
    }

    // 服务端全程不回 usage：账本保持 null，不硬造。
    @Test
    fun `无usage保持null`() = runBlocking {
        val repo = FakeStreamRepository { _, _ -> listOf(ChatStreamEvent.TextDelta("x"), ChatStreamEvent.Done()) }
        val outcome = TaskAgentRunner(repo).run(spec())

        assertNull(assertIs<TaskAgentOutcome.Success>(outcome).result.usage)
    }

    // 工具返回错误或抛非取消异常时均不中止循环，作为 role=tool 回执交回模型自纠。
    @Test
    fun `工具错误与工具异常均回传模型自纠不中断循环`() = runBlocking {
        val errTool = FakeTool("err_tool", ToolResultContent("{\"status\":\"domain_required\"}", isError = true))
        val throwingTool = object : Tool {
            override val definition = ToolDefinition("boom_tool", "", JsonObject(emptyMap()), ToolSource.LOCAL)
            override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent {
                error("临时故障")
            }
        }
        val repo = FakeStreamRepository { _, nth ->
            if (nth == 1) {
                listOf(
                    ChatStreamEvent.ToolCalls(listOf(call("c1", "err_tool"), call("c2", "boom_tool"))),
                    ChatStreamEvent.Done(),
                )
            } else {
                listOf(ChatStreamEvent.TextDelta("已自纠完成"), ChatStreamEvent.Done())
            }
        }
        val outcome = TaskAgentRunner(repo).run(spec(tools = listOf(errTool, throwingTool), maxSteps = 4))

        val success = assertIs<TaskAgentOutcome.Success>(outcome)
        assertEquals("已自纠完成", success.result.text)
        val round2 = repo.requests[1].messages
        assertEquals(listOf("system", "user", "assistant", "tool", "tool"), round2.map { it.role })
        assertEquals("{\"status\":\"domain_required\"}", round2[3].texts.single())
        assertTrue(round2[4].texts.single().contains("临时故障"))
    }

    // 并发多工具含 modelImages 时，全部 role=tool 必须连续排完后再追加 user 图片消息，防止 400。
    @Test
    fun `并发多工具视觉回填排在全部tool消息之后`() = runBlocking {
        val shotTool = FakeTool("browser_screenshot", ToolResultContent("ok", modelImages = listOf("file:///shot.jpg")))
        val tabsTool = FakeTool("browser_tabs", ToolResultContent("tabs"))
        val repo = FakeStreamRepository { _, nth ->
            if (nth == 1) {
                listOf(
                    ChatStreamEvent.ToolCalls(listOf(call("c1", "browser_screenshot"), call("c2", "browser_tabs"))),
                    ChatStreamEvent.Done(),
                )
            } else {
                listOf(ChatStreamEvent.TextDelta("done"), ChatStreamEvent.Done())
            }
        }
        val visionModel = spec().model.copy(inputModalities = setOf(com.mine.mio.core.model.Modality.TEXT, com.mine.mio.core.model.Modality.IMAGE))
        val outcome = TaskAgentRunner(repo).run(spec(tools = listOf(shotTool, tabsTool), maxSteps = 4).copy(model = visionModel))

        assertIs<TaskAgentOutcome.Success>(outcome)
        val round2 = repo.requests[1].messages
        assertEquals(listOf("system", "user", "assistant", "tool", "tool", "user"), round2.map { it.role })
        assertEquals("c1", round2[3].toolCallId)
        assertEquals("c2", round2[4].toolCallId)
        assertEquals(listOf(com.mine.mio.core.model.PromptImage("file:///shot.jpg")), round2[5].images)
    }

    @Test
    fun `TaskAgentRunner 执行 pre-step 与 request 钩子改写及阻断`() = runBlocking {
        val repo = FakeStreamRepository { _, _ -> listOf(ChatStreamEvent.TextDelta("ok"), ChatStreamEvent.Done()) }
        val modifyBus = com.mine.mio.core.domain.tool.AgentHookBus(
            listOf(
                object : com.mine.mio.core.domain.tool.AgentHook {
                    override suspend fun onPreStep(step: Int, messages: List<PromptMessage>) =
                        com.mine.mio.core.domain.tool.PreStepDecision.Continue(
                            appendedMessages = listOf(PromptMessage("user", listOf("injected"))),
                        )

                    override suspend fun onRequest(step: Int, model: String?) =
                        com.mine.mio.core.domain.tool.RequestDecision.Modify(
                            temperature = 0.3f,
                            extraHeaders = mapOf("X-Task-Hook" to "1"),
                        )
                },
            ),
        )
        val ok = TaskAgentRunner(repo).run(spec().copy(hooks = modifyBus))
        assertIs<TaskAgentOutcome.Success>(ok)
        assertEquals(0.3f, repo.requests.single().temperature)
        assertEquals("1", repo.requests.single().extraHeaders["X-Task-Hook"])
        assertEquals("injected", repo.requests.single().messages.last().texts.single())

        val blockBus = com.mine.mio.core.domain.tool.AgentHookBus(
            listOf(
                object : com.mine.mio.core.domain.tool.AgentHook {
                    override suspend fun onRequest(step: Int, model: String?) =
                        com.mine.mio.core.domain.tool.RequestDecision.Block("禁止外发")
                },
            ),
        )
        val blocked = TaskAgentRunner(repo).run(spec().copy(hooks = blockBus))
        assertIs<TaskAgentOutcome.Failed>(blocked)
        assertEquals(true, blocked.reason.contains("禁止外发"))
    }

    @Test
    fun `TaskAgentRunner 支持 requestError 重试、turnStopping 续跑、postStep 改写与三元组作用域`() = runBlocking {
        var reqCount = 0
        val seenScopes = mutableListOf<Triple<String?, String?, String?>>()
        val tool = FakeTool("tool_a", ToolResultContent("tool-ok"))
        val repo = FakeStreamRepository { _, _ ->
            reqCount += 1
            when (reqCount) {
                1 -> listOf(ChatStreamEvent.Failed("503 temporary"))
                2 -> listOf(ChatStreamEvent.ToolCalls(listOf(call())), ChatStreamEvent.Done())
                3 -> listOf(ChatStreamEvent.TextDelta("初稿"), ChatStreamEvent.Done())
                else -> listOf(ChatStreamEvent.TextDelta("终稿"), ChatStreamEvent.Done())
            }
        }
        val bus = com.mine.mio.core.domain.tool.AgentHookBus.scopedDynamicFull { sid, aid, rid ->
            seenScopes += Triple(sid, aid, rid)
            listOf(
                object : com.mine.mio.core.domain.tool.AgentHook {
                    override suspend fun onRequestError(context: com.mine.mio.core.domain.tool.RequestErrorContext) =
                        if (context.attempt == 1) com.mine.mio.core.domain.tool.RequestErrorDecision.Retry(delayMs = 0L, reason = "retry-503")
                        else com.mine.mio.core.domain.tool.RequestErrorDecision.Propagate

                    override suspend fun onPostStep(step: Int, messages: List<PromptMessage>) =
                        com.mine.mio.core.domain.tool.PostStepDecision.Rewrite(
                            messages + PromptMessage("user", listOf("[post-step-note]")),
                        )

                    override suspend fun onTurnStopping(context: com.mine.mio.core.domain.tool.TurnStoppingContext) =
                        if (context.continuationCount == 0 && context.lastAssistantText == "初稿") {
                            com.mine.mio.core.domain.tool.TurnStoppingDecision.Continue(
                                PromptMessage("user", listOf("请润色")),
                                reason = "polish",
                            )
                        } else {
                            com.mine.mio.core.domain.tool.TurnStoppingDecision.AllowStop
                        }
                },
            )
        }

        val outcome = TaskAgentRunner(repo).run(
            spec(tools = listOf(tool), maxSteps = 5).copy(
                hooks = bus,
                toolIdentity = com.mine.mio.core.domain.tool.TurnIdentity(
                    sessionId = "s-task",
                    assistantId = "a-task",
                    runId = "r-task",
                ),
            ),
        )
        val success = assertIs<TaskAgentOutcome.Success>(outcome)
        assertEquals("终稿", success.result.text)
        assertEquals(4, reqCount)
        assertTrue(repo.requests[2].messages.any { it.texts.contains("[post-step-note]") })
        assertTrue(repo.requests[3].messages.any { it.texts.contains("请润色") })
        assertTrue(seenScopes.isNotEmpty() && seenScopes.all { it == Triple("s-task", "a-task", "r-task") })
    }

    @Test
    fun `TaskAgentRunner 并行执行 PARALLEL 工具并保持回填顺序`() = runBlocking {
        val active = java.util.concurrent.atomic.AtomicInteger(0)
        val maxConcurrent = java.util.concurrent.atomic.AtomicInteger(0)
        fun parallelTool(name: String, delayMs: Long) = object : Tool {
            override val definition = ToolDefinition(
                name = name,
                description = "",
                inputSchema = JsonObject(emptyMap()),
                source = ToolSource.LOCAL,
                executionMode = com.mine.mio.core.model.ToolExecutionMode.PARALLEL,
            )
            override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent {
                val now = active.incrementAndGet()
                maxConcurrent.accumulateAndGet(now, Math::max)
                try {
                    kotlinx.coroutines.delay(delayMs)
                    return ToolResultContent("res-$name")
                } finally {
                    active.decrementAndGet()
                }
            }
        }
        val t1 = parallelTool("p1", 60L)
        val t2 = parallelTool("p2", 60L)
        val repo = FakeStreamRepository { _, nth ->
            if (nth == 1) {
                listOf(ChatStreamEvent.ToolCalls(listOf(call("c1", "p1"), call("c2", "p2"))), ChatStreamEvent.Done())
            } else {
                listOf(ChatStreamEvent.TextDelta("ok"), ChatStreamEvent.Done())
            }
        }
        val outcome = TaskAgentRunner(repo).run(spec(tools = listOf(t1, t2), maxSteps = 3))
        assertIs<TaskAgentOutcome.Success>(outcome)
        assertEquals(2, maxConcurrent.get(), "PARALLEL 工具应并发执行")
        val round2 = repo.requests[1].messages
        assertEquals("c1", round2[3].toolCallId)
        assertEquals("res-p1", round2[3].texts.single())
        assertEquals("c2", round2[4].toolCallId)
        assertEquals("res-p2", round2[4].texts.single())
    }
}