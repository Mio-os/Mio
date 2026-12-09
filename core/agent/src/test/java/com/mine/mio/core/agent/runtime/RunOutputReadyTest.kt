package com.mine.mio.core.agent.runtime

import com.mine.mio.core.agent.AgentLoop
import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.agent.AgentSessionInfo
import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.tool.ToolDispatcher
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RunOutputReadyTest {
    private val image = RunOutputArtifact("image", "file:///image.png", "generate_image")
    private val video = RunOutputArtifact("video", "file:///video.mp4", "generate_video")
    private val done = ChatStreamEvent.Done(null)
    private fun call(id: String, name: String) = ToolCall(id, name, JsonObject(emptyMap()))

    @Test
    fun `completed body batches and tool media arrive in order before final persistence`() = runTest {
        val delivered = mutableListOf<Pair<String, List<RunOutputArtifact>>>()
        val chronology = mutableListOf<String>()
        val listener = object : AgentLoopListener {
            override fun onOutputReady(text: String, artifacts: List<RunOutputArtifact>) {
                delivered += text to artifacts
                chronology += if (text.isNotBlank()) text else artifacts.single().kind
            }
        }
        var roundIndex = 0
        val repo = object : ChatStreamRepository {
            override fun stream(request: ChatStreamRequest) = flow {
                when (++roundIndex) {
                    1 -> {
                        emit(ChatStreamEvent.ThinkingDelta("internal thought"))
                        emit(ChatStreamEvent.TextDelta("first "))
                        emit(ChatStreamEvent.TextDelta("body"))
                        assertTrue(delivered.isEmpty(), "partial deltas must not publish a body")
                        emit(ChatStreamEvent.ToolCalls(listOf(call("i", "generate_image"))))
                    }
                    2 -> {
                        assertEquals(listOf("first body", "image"), chronology)
                        emit(ChatStreamEvent.TextDelta("second body"))
                        emit(ChatStreamEvent.ToolCalls(listOf(call("v", "generate_video"), call("f", "failed_image"))))
                    }
                    else -> {
                        assertEquals(listOf("first body", "image", "second body", "video"), chronology)
                        emit(ChatStreamEvent.ThinkingDelta("more internal thought"))
                        emit(ChatStreamEvent.TextDelta("final body"))
                    }
                }
                emit(done)
            }
        }
        val dispatcher = dispatcher { name ->
            when (name) {
                "generate_image" -> {
                    assertEquals(listOf("first body"), chronology, "the body must precede its tools")
                    ToolResultContent("image complete", images = listOf(image.reference), artifacts = listOf(image))
                }
                "generate_video" -> {
                    assertEquals("second body", chronology.last())
                    ToolResultContent("video complete", artifacts = listOf(video.copy(sourceTool = "")))
                }
                else -> {
                    assertEquals("video", chronology.last(), "media must arrive before the next tool finishes")
                    ToolResultContent("failed", isError = true, images = listOf("file:///bad.png"), artifacts = listOf(video))
                }
            }
        }
        val ports = ports(repo, dispatcher, listener) { chronology += "persist" }
        val result = AgentLoop(ports, AgentSessionInfo("s", "a", "m"), listener = listener)
            .run(listOf(ChatMessagePart.Text("request")))
        assertEquals(3, result.steps)
        assertEquals(listOf("first body", "image", "second body", "video", "final body", "persist"), chronology)
        assertEquals(listOf("first body" to emptyList(), "" to listOf(image), "second body" to emptyList(),
            "" to listOf(video), "final body" to emptyList()), delivered)
    }

    @Test
    fun `failed response never delivers its partial body`() = runTest {
        val outputs = mutableListOf<String>()
        val listener = object : AgentLoopListener {
            override fun onOutputReady(text: String, artifacts: List<RunOutputArtifact>) { outputs += text }
        }
        val repo = object : ChatStreamRepository {
            override fun stream(request: ChatStreamRequest) = flow {
                emit(ChatStreamEvent.TextDelta("unfinished"))
                emit(ChatStreamEvent.Failed("connection closed"))
            }
        }
        val failure = runCatching {
            AgentLoop(ports(repo, dispatcher { error("unexpected tool") }, listener),
                AgentSessionInfo("s", "a", "m"), listener = listener).run(emptyList())
        }.exceptionOrNull()
        assertNotNull(failure)
        assertTrue(outputs.isEmpty())
    }

    @Test
    fun `completed tool media is delivered while another tool is still pending`() = runTest {
        val emitted = CompletableDeferred<List<RunOutputArtifact>>()
        val blocked = CompletableDeferred<Unit>()
        val dispatcher = dispatcher { name ->
            if (name == "google_images") {
                blocked.complete(Unit)
                awaitCancellation()
            }
            ToolResultContent("ready", images = listOf(image.reference))
        }
        val job = launch {
            runToolRound(dispatcher, listOf(call("ready", "url_content"), call("wait", "google_images")),
                TurnIdentity("s"), mutableListOf(), GenerationStatsCollector(), 1, {},
                onOutputReady = { emitted.complete(it) })
        }
        blocked.await()
        assertEquals(listOf(image.copy(sourceTool = "url_content")), emitted.await())
        assertTrue(job.isActive)
        job.cancelAndJoin()
    }

    private fun dispatcher(result: suspend (String) -> ToolResultContent) = object : ToolDispatcher {
        override suspend fun dispatch(name: String, arguments: JsonObject, identity: TurnIdentity, callId: String?) = result(name)
    }

    private fun ports(repo: ChatStreamRepository, dispatcher: ToolDispatcher, listener: AgentLoopListener,
        persist: () -> Unit = {}) = ChatAgentPorts(
        assistant = Assistant(id = "a", name = "assistant", avatar = ""),
        identity = TurnIdentity("s"),
        resolveTurn = { ResolvedTurn(ModelInfo(id = "m", wireId = "test", name = "model", providerId = "p"),
            Provider(id = "p", name = "provider", type = ProviderType.OpenAI), null, emptyList()) },
        assembler = { ChatAgentPorts.AssembledPrompt(listOf(PromptMessage("user", listOf("request")))) },
        chatStreamRepo = repo,
        toolDispatcher = dispatcher,
        compactor = null,
        parts = mutableListOf(),
        stats = GenerationStatsCollector(),
        onDelta = {},
        onFirstToken = {},
        onRoundAwaiting = {},
        persist = { _, _, _, _, _, _, _ -> persist() },
        startedAt = 0,
        streamListener = listener,
    )
}
