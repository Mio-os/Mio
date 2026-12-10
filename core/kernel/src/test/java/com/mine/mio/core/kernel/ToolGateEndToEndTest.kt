package com.mine.mio.core.kernel

import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.domain.workspace.WorkspaceFiles
import com.mine.mio.core.domain.workspace.WorkspaceRun
import com.mine.mio.core.domain.workspace.WorkspaceSource
import com.mine.mio.core.domain.workspace.WorkspaceText
import com.mine.mio.core.model.SessionConfig
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// {{hasTool::*}} 门禁的**全链端到端**（2026-11-14）：
// 真 TurnPipelines + 真 SendTurnPipeline + 真 ChatGenerationRunner + 真 ChatPromptAssembler，
// 只假仓储/网络/表现层。断言的是此前唯一没覆盖的接缝——
// `ChatGenerationRunner` 里 `cur.toolDefinitions` 是否真的下传成了门禁真值，
// 且**提示词里声明的工具 ≡ 该次请求体的 tools 字段**（这条只有拿到真实 request 才能验）。
class ToolGateEndToEndTest {

    private fun done() = ChatStreamEvent.Done(TokenUsage(promptTokens = 10, completionTokens = 5))

    private val gatedRule =
        "{{if::{{hasTool::workenv_glob}}::- Use workenv_glob instead of shell find.}}" +
            "{{if::{{hasTool::todo_write}}::- Use todo_write for multi-step work.}}"

    private fun gatedPreset() = TavernPreset(
        id = "p1",
        name = "门禁预设",
        entries = listOf(
            PresetEntry(entryIndex = 0, identifier = "main", role = "system", content = "主提示"),
            PresetEntry(
                entryIndex = 1, identifier = "zcodeTools", name = "工具纪律",
                role = "system", content = gatedRule, systemPrompt = true,
            ),
            PresetEntry(entryIndex = 2, identifier = "chatHistory", role = "system", marker = true),
        ),
    )

    // 提示词全文（system + user 所有文本块拼起来）。
    private fun promptOf(request: com.mine.mio.core.model.ChatStreamRequest): String =
        request.messages.joinToString("\n") { it.texts.joinToString("\n") }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `workspace macro values reach the provider only from the execution session preset`() = runTest {
        val files = object : WorkspaceFiles {
            override suspend fun directoryFor(path: String): String = ""
            override suspend fun directories(path: String, limit: Int) = emptyList<String>()
            override suspend fun read(path: String, limit: Int) =
                if (path == "AGENTS.md") WorkspaceText(path, "project value {{user}}") else null
            override suspend fun isCurrent() = true
            override suspend fun environment(tools: Set<String>) = tools.sorted().joinToString()
        }
        val preset = gatedPreset().copy(entries = listOf(
            PresetEntry(0, "environment", content = "{{cwd}} {{executionEnvironment}}"),
            PresetEntry(1, "project", content = "{{project_agents}}"),
            PresetEntry(2, "chatHistory", marker = true),
        ))
        val group = com.mine.mio.core.domain.tool.WORKENV_TOOL_ID
        val stack = buildTurnStack(
            backgroundScope,
            listOf(listOf(ChatStreamEvent.TextDelta("答"), done())),
            preset = preset,
            toolCatalog = StubToolCatalog(listOf(StubTool("workenv_glob", group))),
            workspaceSource = object : WorkspaceSource {
                override suspend fun open(sessionId: String, config: SessionConfig): WorkspaceRun {
                    assertTrue(sessionId == "s1" && config.workenvId == "work-a")
                    return WorkspaceRun(config, "/ext", files)
                }
            },
        )
        val session = stack.sessions.rows.getValue("s1")
        stack.sessions.rows["s1"] = session.copy(config = SessionConfig(
            presetId = preset.id, workenvId = "work-a", workspaceContext = true, localTools = listOf(group),
        ))
        val run = stack.kernel.submit(TurnRequest.Send("s1", listOf(ChatMessagePart.Text("hi"))))
        runCurrent()
        stack.kernel.await(run)
        val request = stack.stream.requests.single()
        val prompt = promptOf(request)
        assertTrue("/ext ${request.tools.single().name}" in prompt)
        assertTrue("project value {{user}}" in prompt)
        assertTrue("MCWS" !in prompt)
    }

    @Test
    fun `工具在场时提示词声明与该请求体工具表一致`() = runTest {
        // workenv 组常驻 ⇒ 该步 toolDefinitions 含 workenv_glob（走真 residentTools 链路）
        val stack = buildTurnStack(
            backgroundScope,
            listOf(listOf(ChatStreamEvent.TextDelta("答"), done())),
            preset = gatedPreset(),
            toolCatalog = StubToolCatalog(
                listOf(
                    StubTool("workenv_glob", com.mine.mio.core.domain.tool.WORKENV_TOOL_ID),
                    StubTool("todo_write", com.mine.mio.core.domain.tool.TODO_TOOL_ID),
                ),
            ),
        )
        // 会话绑门禁预设 + 只勾 todo 组 ⇒ workenv_glob 不该进请求体，todo_write 该进
        stack.sessions.rows["s1"] = stack.sessions.rows.getValue("s1")
            .copy(
                config = com.mine.mio.core.model.SessionConfig(
                    presetId = "p1",
                    localTools = listOf(com.mine.mio.core.domain.tool.TODO_TOOL_ID),
                ),
            )

        val runId = stack.kernel.submit(
            TurnRequest.Send("s1", listOf(ChatMessagePart.Text("hi")), source = RunSource.USER),
        )
        runCurrent()
        stack.kernel.await(runId)

        val request = stack.stream.requests.single()
        val toolNames = request.tools.map { it.name }.toSet()
        val prompt = promptOf(request)

        // 断言一：门禁真值来自当步工具表——不是恒开也不是恒关
        assertTrue(toolNames.contains("todo_write"), "前置：todo 组常驻应含 todo_write；实际=$toolNames")
        assertTrue(
            prompt.contains("Use todo_write for multi-step work."),
            "门禁应放行在场工具那句；prompt=$prompt",
        )

        // 断言二（核心）：提示词里声明的工具 ≡ 请求体 tools 字段 —— 声明不会撒谎
        listOf("workenv_glob", "todo_write").forEach { name ->
            val declared = prompt.contains(name)
            val exposed = toolNames.contains(name)
            assertTrue(
                declared == exposed,
                "声明与暴露不一致：$name declared=$declared exposed=$exposed（toolNames=$toolNames）",
            )
        }
        assertTrue(!prompt.contains("{{"), "不得泄漏宏语法；prompt=$prompt")
    }

    @Test
    fun `工具缺席时提示词不声明也不泄漏`() = runTest {
        // 不勾任何工具组 ⇒ toolDefinitions 空 ⇒ 五条能力指引全塌空
        val stack = buildTurnStack(
            backgroundScope,
            listOf(listOf(ChatStreamEvent.TextDelta("答"), done())),
            preset = gatedPreset(),
        )
        // 会话必须绑定门禁预设，否则落回内置地板（main 空），测不到门禁条目
        stack.sessions.rows["s1"] = stack.sessions.rows.getValue("s1")
            .copy(config = com.mine.mio.core.model.SessionConfig(presetId = "p1"))

        val runId = stack.kernel.submit(
            TurnRequest.Send("s1", listOf(ChatMessagePart.Text("hi")), source = RunSource.USER),
        )
        runCurrent()
        stack.kernel.await(runId)

        val request = stack.stream.requests.single()
        val prompt = promptOf(request)
        assertTrue(request.tools.isEmpty(), "前置：未勾组应无工具；实际=${request.tools.map { it.name }}")
        assertTrue(!prompt.contains("workenv_glob"), "工具不在场不得声明；prompt=$prompt")
        assertTrue(!prompt.contains("todo_write"), "工具不在场不得声明；prompt=$prompt")
        assertTrue(!prompt.contains("{{"), "不得泄漏宏语法；prompt=$prompt")
    }

    @Test
    fun `只开部分组时逐条独立开闸`() = runTest {
        // 目录里有两件，助手只勾 workenv 组：workenv_glob 那句出来，todo_write 那句不出来
        val stack = buildTurnStack(
            backgroundScope,
            listOf(listOf(ChatStreamEvent.TextDelta("答"), done())),
            preset = gatedPreset(),
            toolCatalog = StubToolCatalog(
                listOf(
                    StubTool("workenv_glob", com.mine.mio.core.domain.tool.WORKENV_TOOL_ID),
                    StubTool("todo_write", com.mine.mio.core.domain.tool.TODO_TOOL_ID),
                ),
            ),
        )
        stack.sessions.rows["s1"] = stack.sessions.rows.getValue("s1")
            .copy(
                config = com.mine.mio.core.model.SessionConfig(
                    presetId = "p1",
                    localTools = listOf(com.mine.mio.core.domain.tool.WORKENV_TOOL_ID),
                ),
            )

        val runId = stack.kernel.submit(
            TurnRequest.Send("s1", listOf(ChatMessagePart.Text("hi")), source = RunSource.USER),
        )
        runCurrent()
        stack.kernel.await(runId)

        val request = stack.stream.requests.single()
        val toolNames = request.tools.map { it.name }.toSet()
        val prompt = promptOf(request)

        assertTrue(toolNames.contains("workenv_glob"), "前置：应含 workenv_glob；实际=$toolNames")
        assertTrue(prompt.contains("Use workenv_glob instead of shell find."), "workenv 在场应放行；prompt=$prompt")
        assertTrue(!prompt.contains("todo_write"), "todo 未开不得声明；prompt=$prompt")
    }
}
