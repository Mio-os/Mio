package com.mine.mio.core.agent.runtime

import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.task.CompressionBudget
import com.mine.mio.core.domain.tool.ToolDispatcher
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReplyBudgetRuntimeTest {
    @Test
    fun `completed tool results are counted until the next model request consumes them`() = runTest {
        val h = Harness(toolRound("first", 700, 32), reply("答复", 2232, 64))
        h.step()
        assertEquals(2232, h.budget())
        h.step()
        assertEquals(2296, h.budget(), "The first result is already in the last prompt")
    }

    @Test
    fun `multiple tool rounds only add results after the most recent usage checkpoint`() = runTest {
        val h = Harness(toolRound("first", 700, 32), toolRound("second", 2232, 20))
        h.step()
        h.step()
        assertEquals(3752, h.budget(), "Only the second 1500-token result remains unconsumed")
    }

    @Test
    fun `cancellation during the next response preserves the last proven checkpoint`() = runTest {
        val h = Harness(toolRound("first", 700, 32), {
            emit(ChatStreamEvent.TextDelta("字".repeat(10)))
            throw CancellationException("stopped during streaming")
        })
        h.step()
        assertTrue(runCatching { h.step() }.exceptionOrNull() is CancellationException)
        assertEquals(2242, h.budget())
    }

    @Test
    fun `reported usage is recorded before a streaming flow returns or is cancelled`() = runTest {
        val h = Harness(toolRound("first", 700, 32), {
            emit(ChatStreamEvent.TextDelta("字".repeat(10)))
            emit(ChatStreamEvent.Done(TokenUsage(promptTokens = 2232, completionTokens = 10)))
            throw CancellationException("stopped after usage")
        })
        h.step()
        assertTrue(runCatching { h.step() }.exceptionOrNull() is CancellationException)
        assertEquals(2242, h.budget(), "The result was consumed by the reported request, even before flow completion")
    }

    @Test
    fun `missing usage does not overwrite a valid checkpoint`() = runTest {
        val h = Harness(toolRound("first", 700, 32), {
            emit(ChatStreamEvent.TextDelta("字".repeat(10)))
            emit(ChatStreamEvent.Done(TokenUsage()))
        })
        h.step()
        h.step()
        assertEquals(2242, h.budget())
    }

    @Test
    fun `plain completed output uses the provider completion once`() = runTest {
        val h = Harness(reply("字".repeat(1500), 700, 1500))
        h.step()
        assertEquals(2200, h.budget())
    }

    @Test
    fun `parallel incomplete large arguments cannot offset a completed result`() = runTest {
        val calls = listOf(
            ToolCall("pending", "workenv_read_file", buildJsonObject { put("path", "字".repeat(3000)) }),
            ToolCall("complete", "workenv_read_file", buildJsonObject { put("path", "a.txt") }),
        )
        val h = Harness({
            calls.forEach { emit(ChatStreamEvent.ToolCallStart(it.name)) }
            emit(ChatStreamEvent.ToolCalls(calls))
            emit(ChatStreamEvent.Done(TokenUsage(promptTokens = 700, completionTokens = 3100)))
        }, dispatcher = object : ToolDispatcher {
            override suspend fun dispatch(name: String, arguments: JsonObject, identity: TurnIdentity, callId: String?): ToolResultContent {
                if (callId == "pending") awaitCancellation()
                return ToolResultContent("字".repeat(1500))
            }
        })
        val running = launch { h.step() }
        runCurrent()
        running.cancelAndJoin()
        assertEquals(calls.map { it.id }, h.toolParts().map { it.toolCallId })
        assertEquals(calls.first().arguments.toString(), h.toolParts().first().arguments)
        assertEquals("字".repeat(1500), h.toolParts().last().content)
        assertEquals(5300 + CompressionBudget.estimateTokens(INTERRUPTED_TOOL_RESULT), h.budget())
    }

    @Test
    fun `cancellation after tool usage but before execution preserves arguments and pairing`() = runTest {
        val call = ToolCall("pending", "read_file", buildJsonObject { put("path", "字".repeat(3000)) })
        val h = Harness({
            emit(ChatStreamEvent.ToolCalls(listOf(call)))
            emit(ChatStreamEvent.Done(TokenUsage(promptTokens = 700, completionTokens = 3100)))
            throw CancellationException("stopped before tool execution")
        })
        assertTrue(runCatching { h.step() }.exceptionOrNull() is CancellationException)
        assertEquals(call.arguments.toString(), h.toolParts().single().arguments)
        assertEquals(call.id, h.toolParts().single().toolCallId)
        assertEquals(3800 + CompressionBudget.estimateTokens(INTERRUPTED_TOOL_RESULT), h.budget())
    }

    @Test
    fun `request rewriting retains the previous full replay anchor`() {
        val tracker = ReplyBudgetTracker()
        val body = listOf(ChatMessagePart.Text("字".repeat(20)))
        tracker.record(0, body, TokenUsage(promptTokens = 700, completionTokens = 20))
        val checkpoint = tracker.snapshot(GenerationStats()).contextBudget
        tracker.onHistoryRewritten()
        tracker.record(20, body, TokenUsage(promptTokens = 10, completionTokens = 1))
        assertEquals(checkpoint, tracker.snapshot(GenerationStats()).contextBudget)
        tracker.reset()
        tracker.record(0, body, TokenUsage(promptTokens = 900, completionTokens = 20))
        assertEquals(900, tracker.snapshot(GenerationStats()).contextBudget?.promptTokens)
    }

    private fun toolRound(id: String, prompt: Int, completion: Int): suspend FlowCollector<ChatStreamEvent>.() -> Unit = {
        emit(ChatStreamEvent.ToolCallStart("read_file"))
        emit(ChatStreamEvent.ToolCalls(listOf(ToolCall(id, "read_file", buildJsonObject { put("path", "$id.txt") }))))
        emit(ChatStreamEvent.Done(TokenUsage(promptTokens = prompt, completionTokens = completion)))
    }

    private fun reply(body: String, prompt: Int, completion: Int): suspend FlowCollector<ChatStreamEvent>.() -> Unit = {
        emit(ChatStreamEvent.TextDelta(body))
        emit(ChatStreamEvent.Done(TokenUsage(promptTokens = prompt, completionTokens = completion)))
    }

    private class Harness(vararg scripts: suspend FlowCollector<ChatStreamEvent>.() -> Unit, dispatcher: ToolDispatcher? = null) {
        private var index = 0
        private val parts = mutableListOf<ChatMessagePart>()
        private val messages = mutableListOf(PromptMessage("user", listOf("Read notes")))
        private val model = ModelInfo("model", "wire", "model", "provider")
        private val provider = Provider("provider", "provider", ProviderType.OpenAI)
        private val ports = ChatAgentPorts(
            assistant = Assistant("assistant", "assistant", ""), identity = TurnIdentity(sessionId = "session"),
            resolveTurn = {
                ResolvedTurn(
                    model,
                    provider,
                    null,
                    listOf(
                        ToolDefinition(
                            name = "workenv_read_file",
                            description = "",
                            inputSchema = JsonObject(emptyMap()),
                            source = ToolSource.LOCAL,
                            access = ToolAccess.READ,
                        ),
                    ),
                )
            },
            assembler = { ChatAgentPorts.AssembledPrompt(messages) },
            chatStreamRepo = object : ChatStreamRepository {
                override fun stream(request: ChatStreamRequest) = flow(scripts[index++])
            },
            toolDispatcher = dispatcher ?: object : ToolDispatcher {
                override suspend fun dispatch(name: String, arguments: JsonObject, identity: TurnIdentity, callId: String?) =
                    ToolResultContent("字".repeat(1500))
            },
            compactor = null, parts = parts, stats = GenerationStatsCollector(),
            onDelta = {}, onFirstToken = {}, onRoundAwaiting = {}, persist = { _, _, _, _, _, _, _ -> }, startedAt = 0,
        )

        suspend fun step() {
            val result = ports.request(index, messages)
            result.assistant?.let { messages += it }
            if (result.toolCalls.isNotEmpty()) messages += ports.executeTools(index, result.toolCalls).messages
        }

        fun budget(): Int {
            val stats = ports.persistenceStats()
            assertNotNull(stats.contextBudget)
            val message = ChatMessage("answer", ChatRole.Assistant, finalParts(markInterruptedTools(parts)), lastUsage = ports.lastRoundUsage, stats = stats)
            return CompressionBudget.historyTokens(listOf(message))
        }

        fun toolParts() = parts.filterIsInstance<ChatMessagePart.Tool>()
    }
}
