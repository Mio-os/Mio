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
    private val assistant = Assistant(id = "a1", name = "Mio", avatar = "")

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

    private data class SavedCheckpoint(
        val parts: List<ChatMessagePart>,
        val appendFromIndex: Int,
        val stats: GenerationStats?,
    )

    @Test
    fun `checkpoints immediately after every tool round with incremental appendFromIndex and swallows failure`() = runTest {
        val saved = mutableListOf<SavedCheckpoint>()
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
            startedAt = 1_000L,
            onCheckpoint = { p, appendFrom, _, _, _, st, _ ->
                if (failNext) error("simulated disk error")
                saved += SavedCheckpoint(p, appendFrom, st)
            },
        )

        // 第 1 轮工具结束：立刻落库（首次 appendFromIndex = 0，标记 interrupted=true）
        ports.executeTools(1, listOf(ToolCall("c1", "echo", buildJsonObject {})))
        assertEquals(1, saved.size)
        assertEquals(0, saved[0].appendFromIndex)
        assertEquals(1, saved[0].parts.filterIsInstance<ChatMessagePart.Tool>().size)
        assertTrue(saved[0].stats?.interrupted == true)

        // 第 2 轮工具结束：立刻增量落库（前缀一致 → appendFromIndex = 1）
        ports.executeTools(2, listOf(ToolCall("c2", "echo", buildJsonObject {})))
        assertEquals(2, saved.size)
        assertEquals(1, saved[1].appendFromIndex)
        assertEquals(2, saved[1].parts.filterIsInstance<ChatMessagePart.Tool>().size)

        // 第 3 轮工具落库抛错：不中断本轮工具执行，也不推进已落库基线
        failNext = true
        val res = ports.executeTools(3, listOf(ToolCall("c3", "echo", buildJsonObject {})))
        assertEquals(1, res.outcomes.size)
        assertEquals(2, saved.size)

        // 第 4 轮工具恢复成功：appendFromIndex 仍接在上一次成功的基线（2）上
        failNext = false
        ports.executeTools(4, listOf(ToolCall("c4", "echo", buildJsonObject {})))
        assertEquals(3, saved.size)
        assertEquals(2, saved[2].appendFromIndex)
        assertEquals(4, saved[2].parts.filterIsInstance<ChatMessagePart.Tool>().size)
    }
}
