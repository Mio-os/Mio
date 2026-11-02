package com.mine.minechat.core.kernel

import com.mine.minechat.core.agent.AgentLoop
import com.mine.minechat.core.agent.runtime.ChatAgentPorts
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.tool.ToolDispatcher
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.GenerationStatsCollector
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.session.SessionEventTypes
import com.mine.minechat.core.session.FileSessionLogSource
import com.mine.minechat.core.session.JsonlSessionLog
import com.mine.minechat.core.session.JsonlSessionRecorder
import com.mine.minechat.core.session.PromptSnapshotStore
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * **验收 A（T1.3）**：不开 Compose、不建 Activity，用「内核 + 真端口 + 真日志 + 假网络」跑完一轮。
 *
 * 本文件**不 import 任何 `com.mine.minechat.feature.*`** —— 内核不依赖 UI 由编译期反证。
 * 四类路径：① 正常回合（事件序列 + 落库对齐）② 工具轮 ③ 取消 ④ 失败。
 */
class HeadlessTurnTest {

    @TempDir
    lateinit var dir: File

    private val assistant = Assistant(id = "a1", name = "测试", avatar = "", systemPrompt = "sys", modelId = "m1")
    private val model = ModelInfo(id = "m1", wireId = "gpt-test", name = "t", providerId = "p1")
    private val provider = Provider(id = "p1", name = "p", type = ProviderType.OpenAI)

    private fun text(s: String): ChatStreamEvent = ChatStreamEvent.TextDelta(s)
    private fun done(): ChatStreamEvent = ChatStreamEvent.Done(TokenUsage(promptTokens = 10, completionTokens = 5))

    /** 可闸住的假网络：`gate != null` 时在吐完首段后挂起（用于取消测试）。 */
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
        override suspend fun dispatch(name: String, arguments: JsonObject) = ToolResultContent("ok")
    }

    /** 装配一条 headless 链：真 ports + 真日志 + 假网络。 */
    private fun kernelWith(
        repo: ChatStreamRepository,
        scope: CoroutineScope,
        persisted: MutableList<List<ChatMessagePart>>,
        logDir: File,
    ): AgentKernel<List<ChatMessagePart>> {
        val log = JsonlSessionLog(logDir, scope)
        val recorder = JsonlSessionRecorder(log, PromptSnapshotStore(logDir))
        return AgentKernel(
            scope = scope,
            loops = LoopFactory { request, listener ->
                val parts = mutableListOf<ChatMessagePart>()
                AgentLoop(
                    ports = ChatAgentPorts(
                        scope = null,
                        assistant = assistant,
                        sessionConfig = null,
                        resolveModel = { ChatAgentPorts.ResolvedModel(model, provider) },
                        toolDefinitions = emptyList(),
                        assembler = { input ->
                            ChatAgentPorts.AssembledPrompt(
                                sampling = null,
                                messages = listOf(
                                    PromptMessage("system", listOf("sys")),
                                    PromptMessage("user", input.filterIsInstance<ChatMessagePart.Text>().map { it.content }),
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
                    info = com.mine.minechat.core.agent.AgentSessionInfo(
                        request.sessionId,
                        assistant.id,
                        model.wireId,
                    ),
                    recorder = recorder,
                    listener = listener,
                )
            },
        )
    }

    @Test
    fun `正常回合：事件序列完整且落库与 prompt 快照对齐`() = runTest {
        val logDir = File(dir, "log")
        val persisted = mutableListOf<List<ChatMessagePart>>()
        val repo = FakeRepo(listOf(text("你好"), done()))
        val kernel = kernelWith(repo, backgroundScope, persisted, logDir)

        kernel.submit(RunRequest("s1", listOf(ChatMessagePart.Text("hi"))))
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

        val runId = kernel.submit(RunRequest("s1", listOf(ChatMessagePart.Text("hi"))))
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

        kernel.submit(RunRequest("s1", listOf(ChatMessagePart.Text("hi"))))
        runCurrent()

        val events = FileSessionLogSource(logDir).read("s1")
        assertEquals("failed", events.last().payload["reason"].toString().trim('"'))
        assertTrue(persisted.isEmpty())
    }
}
