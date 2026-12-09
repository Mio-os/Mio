package com.mine.mio.core.kernel

import com.mine.mio.core.agent.AgentLoop
import com.mine.mio.core.agent.TurnExecutor
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.agent.runtime.ChatAgentPorts
import com.mine.mio.core.agent.runtime.ResolvedTurn
import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.tool.ToolDispatcher
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.GenerationStatsCollector
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.session.SessionEventTypes
import com.mine.mio.core.session.FileSessionLogSource
import com.mine.mio.core.session.JsonlSessionLog
import com.mine.mio.core.session.JsonlSessionRecorder
import com.mine.mio.core.session.PromptSnapshotStore
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

// 验收 A：不开 UI，用「内核 + 注入的真循环 + 真日志 + 假网络」跑完一轮（正常/取消/失败）。
// 本文件不 import 任何 feature.*——内核不依赖 UI 由编译期反证。
class HeadlessTurnTest {

    @TempDir
    lateinit var dir: File

    private val assistant = Assistant(id = "a1", name = "测试", avatar = "")
    private val model = ModelInfo(id = "m1", wireId = "gpt-test", name = "t", providerId = "p1")
    private val provider = Provider(id = "p1", name = "p", type = ProviderType.OpenAI)

    private fun text(s: String): ChatStreamEvent = ChatStreamEvent.TextDelta(s)
    private fun done(): ChatStreamEvent = ChatStreamEvent.Done(TokenUsage(promptTokens = 10, completionTokens = 5))

    // 可闸住的假网络：gate != null 时在吐完首段后挂起（用于取消测试）。
    private class FakeRepo(
        private val script: List<ChatStreamEvent>,
        private val gate: CompletableDeferred<Unit>? = null,
    ) : ChatStreamRepository {
        var calls = 0
        override fun stream(request: ChatStreamRequest): Flow<ChatStreamEvent> = flow {
            calls++
            script.forEach { emit(it) }
            gate?.await()
        }
    }

    private class NoopDispatcher : ToolDispatcher {
        override suspend fun dispatch(name: String, arguments: JsonObject, identity: TurnIdentity, callId: String?) = ToolResultContent("ok")
    }

    // 装配一条 headless 链：内核 + 注入 executor（executor 内组真端口循环，与生产装配同构）。
    private fun kernelWith(
        repo: ChatStreamRepository,
        scope: CoroutineScope,
        persisted: MutableList<List<ChatMessagePart>>,
        logDir: File,
    ): AgentKernel {
        val log = JsonlSessionLog(logDir, scope)
        val recorder = JsonlSessionRecorder(log, PromptSnapshotStore(logDir))
        val kernel = AgentKernel(scope)
        kernel.executor = TurnExecutor { request, listener ->
            val input = (request as TurnRequest.Send).input
            val parts = mutableListOf<ChatMessagePart>()
            AgentLoop(
                ports = ChatAgentPorts(
                    assistant = assistant,
                    identity = TurnIdentity(request.sessionId, runSource = request.source),
                    resolveTurn = { ResolvedTurn(model, provider, null, emptyList()) },
                    assembler = { inParts ->
                        ChatAgentPorts.AssembledPrompt(
                            messages = listOf(
                                PromptMessage("system", listOf("sys")),
                                PromptMessage("user", inParts.filterIsInstance<ChatMessagePart.Text>().map { it.content }),
                            ),
                        )
                    },
                    chatStreamRepo = repo,
                    toolDispatcher = NoopDispatcher(),
                    compactor = null,
                    parts = parts,
                    stats = GenerationStatsCollector(),
                    onDelta = {},
                    onFirstToken = {},
                    onRoundAwaiting = {},
                    persist = { p, _, _, _, _, _, _ -> persisted += p },
                    startedAt = 0,
                ),
                info = com.mine.mio.core.agent.AgentSessionInfo(
                    request.sessionId,
                    assistant.id,
                    model.wireId,
                ),
                recorder = recorder,
                listener = listener,
            ).run(input)
        }
        return kernel
    }

    private fun send() = TurnRequest.Send("s1", listOf(ChatMessagePart.Text("hi")))

    @Test
    fun runTraceSurvivesRestartAndSeparatesSessions() = runTest {
        val log = JsonlSessionLog(dir, backgroundScope)
        val recorder = JsonlSessionRecorder(log, PromptSnapshotStore(dir))
        val kernel = AgentKernel(backgroundScope).apply { sessionRecorder = recorder }
        kernel.executor = TurnExecutor { request, listener ->
            val trace = checkNotNull(kotlin.coroutines.coroutineContext[com.mine.mio.core.domain.session.SessionTrace])
            trace.event("message/committed") { put("messageId", request.sessionId + "-input") }
            listener.onResult(request.sessionId + "-reply")
        }
        val first = kernel.submit(send())
        kernel.submit(TurnRequest.Send("other", listOf(ChatMessagePart.Text("two"))))
        runCurrent()
        val records = FileSessionLogSource(dir).read("s1")
        assertEquals(listOf("run/queued","run/start","message/committed","run/end"), records.map { it.type })
        assertTrue(records.all { it.payload["runId"]?.jsonPrimitive?.content == first.value })
        assertEquals("s1-reply",records.last().payload["messageId"]?.jsonPrimitive?.content)
        assertTrue(FileSessionLogSource(dir).read("other").none { it.payload["runId"] == records.first().payload["runId"] })
    }

    @Test
    fun `正常回合：事件序列完整且落库与 prompt 快照对齐`() = runTest {
        val logDir = File(dir, "log")
        val persisted = mutableListOf<List<ChatMessagePart>>()
        val repo = FakeRepo(listOf(text("你好"), done()))
        val kernel = kernelWith(repo, backgroundScope, persisted, logDir)

        kernel.submit(send())
        runCurrent()

        val events = FileSessionLogSource(logDir).read("s1")
        assertEquals(
            listOf(
                SessionEventTypes.TURN_START,
                SessionEventTypes.STEP_START,
                SessionEventTypes.PROMPT_ASSEMBLED,
                SessionEventTypes.ASSISTANT_MESSAGE,
                SessionEventTypes.STEP_END,
                SessionEventTypes.TURN_END,
            ),
            events.map { it.type },
        )
        assertEquals("completed", events.last().payload["reason"].toString().trim('"'))

        // 落库对齐：快照能读回，且内容就是当次发出的 messages
        val hash = events.first { it.type == SessionEventTypes.PROMPT_ASSEMBLED }
            .payload["hash"].toString().trim('"')
        val snapshot = FileSessionLogSource(logDir).promptSnapshot(hash)
        assertTrue(snapshot != null && snapshot.contains("sys"), "快照应可读回且含 system")
        assertTrue(persisted.isNotEmpty() && persisted[0].any { it is ChatMessagePart.Text })
    }

    @Test
    fun `取消：发 aborted 终局且不落库`() = runTest {
        val logDir = File(dir, "log2")
        val persisted = mutableListOf<List<ChatMessagePart>>()
        val gate = CompletableDeferred<Unit>()
        val repo = FakeRepo(listOf(text("半截")), gate)
        val kernel = kernelWith(repo, backgroundScope, persisted, logDir)

        val runId = kernel.submit(send())
        runCurrent()
        assertTrue(kernel.cancel(runId))
        runCurrent()

        val events = FileSessionLogSource(logDir).read("s1")
        assertEquals(SessionEventTypes.TURN_END, events.last().type)
        assertEquals("aborted", events.last().payload["reason"].toString().trim('"'))
        assertTrue(persisted.isEmpty(), "取消不落库（本链路 persist 只在收口调）")
    }

    @Test
    fun `失败：发 failed 终局且不落库`() = runTest {
        val logDir = File(dir, "log3")
        val persisted = mutableListOf<List<ChatMessagePart>>()
        val repo = FakeRepo(listOf(ChatStreamEvent.Failed("boom")))
        val kernel = kernelWith(repo, backgroundScope, persisted, logDir)

        kernel.submit(send())
        runCurrent()

        val events = FileSessionLogSource(logDir).read("s1")
        assertEquals("failed", events.last().payload["reason"].toString().trim('"'))
        assertTrue(persisted.isEmpty())
    }
}
