package com.mine.mio.core.agent.runtime

import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.tool.ToolDispatcher
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.GenerationStatsCollector
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.ToolCall
import com.mine.mio.core.model.ToolResultContent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ToolCheckpointTest {

    private val model = ModelInfo(id = "m1", wireId = "gpt-5", name = "GPT-5", providerId = "p1")
    private val provider = Provider(id = "p1", name = "OpenAI", type = ProviderType.OpenAI)
    private val assistant = Assistant(id = "a1", name = "Mio", avatar = "", modelId = "m1")

    private val dummyStream = object : ChatStreamRepository {
        override fun stream(request: ChatStreamRequest): Flow<ChatStreamEvent> = emptyFlow()
    }

    private val dummyDispatcher = object : ToolDispatcher {
        override suspend fun dispatch(
            name: String,
            arguments: JsonObject,
            identity: TurnIdentity,
            callId: String?,
        ): ToolResultContent = ToolResultContent("ok:$name")
    }

    @Test
    fun `triggers checkpoint after interval and swallows checkpoint failure`() = runTest {
        var clock = 1_000L
        val saved = mutableListOf<Pair<List<ChatMessagePart>, GenerationStats?>>()
        var failNext = false
        val parts = mutableListOf<ChatMessagePart>()
        val ports = ChatAgentPorts(
            assistant = assistant,
            identity = TurnIdentity(sessionId = "s1", replyId = "r1", userMessageId = "u1"),
            resolveTurn = { ResolvedTurn(model, provider, SessionConfig(), emptyList(), emptyMap()) },
            assembler = { ChatAgentPorts.AssembledPrompt(emptyList()) },
            chatStreamRepo = dummyStream,
            toolDispatcher = dummyDispatcher,
            compactor = null,
            parts = parts,
            stats = GenerationStatsCollector(),
            onDelta = {},
            onFirstToken = {},
            onRoundAwaiting = {},
            persist = { _, _, _, _, _, _, _ -> },
            startedAt = clock,
            onCheckpoint = { p, _, _, _, st, _ ->
                if (failNext) error("simulated disk error")
                saved += p to st
            },
            checkpointIntervalMs = 30_000L,
            nowMs = { clock },
        )

        // 未满 30 秒：不触发检查点
        clock = 20_000L
        ports.executeTools(1, listOf(ToolCall("c1", "echo", buildJsonObject {})))
        assertEquals(0, saved.size)

        // 满 30 秒：触发一次检查点，标记 interrupted=true
        clock = 31_000L
        ports.executeTools(2, listOf(ToolCall("c2", "echo", buildJsonObject {})))
        assertEquals(1, saved.size)
        assertTrue(saved[0].second?.interrupted == true)
        assertEquals(2, saved[0].first.filterIsInstance<ChatMessagePart.Tool>().size)

        // 再次满 30 秒但落库抛错：不中断本轮工具执行
        clock = 62_000L
        failNext = true
        val res = ports.executeTools(3, listOf(ToolCall("c3", "echo", buildJsonObject {})))
        assertEquals(1, res.outcomes.size)
        assertEquals(1, saved.size)
    }
}
