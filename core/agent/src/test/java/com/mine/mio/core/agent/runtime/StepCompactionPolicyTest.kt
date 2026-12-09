package com.mine.mio.core.agent.runtime

import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.tool.ToolDispatcher
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.GenerationStatsCollector
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.ToolResultContent
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class StepCompactionPolicyTest {

    @Test
    fun `ChatAgentPorts 将换模预压缩与轮间压缩统一委托给 StepCompactionPolicy`() = runBlocking {
        var currentModel = ModelInfo(id = "m-big", wireId = "big", name = "Big", providerId = "p1")
        val smallModel = ModelInfo(id = "m-small", wireId = "small", name = "Small", providerId = "p1")
        val provider = Provider(id = "p1", name = "P", type = ProviderType.OpenAI)
        val sentRequests = mutableListOf<ChatStreamRequest>()
        val streamRepo = object : ChatStreamRepository {
            override fun stream(request: ChatStreamRequest) = flowOf(ChatStreamEvent.TextDelta("ok"), ChatStreamEvent.Done()).also {
                sentRequests += request
            }
        }
        val dispatcher = object : ToolDispatcher {
            override suspend fun dispatch(name: String, arguments: JsonObject, identity: TurnIdentity, callId: String?) =
                ToolResultContent("ok")
        }
        val events = mutableListOf<String>()
        val policy = object : StepCompactionPolicy {
            override suspend fun compactOnModelSwitch(input: StepCompactionInput): List<PromptMessage> {
                events += "switch:${input.turn.model.id}"
                return listOf(PromptMessage("user", listOf("switched-compact")))
            }

            override suspend fun compactBeforeNextStep(input: StepCompactionInput): List<PromptMessage> {
                events += "next:${input.step}"
                return listOf(PromptMessage("user", listOf("next-step-compact")))
            }
        }

        val ports = ChatAgentPorts(
            assistant = Assistant("a1", "Bot", ""),
            identity = TurnIdentity("s1"),
            resolveTurn = { ResolvedTurn(currentModel, provider, SessionConfig(), emptyList()) },
            assembler = { ChatAgentPorts.AssembledPrompt(listOf(PromptMessage("user", listOf("hi")))) },
            chatStreamRepo = streamRepo,
            toolDispatcher = dispatcher,
            compactor = null,
            parts = mutableListOf<ChatMessagePart>(),
            stats = GenerationStatsCollector(),
            onDelta = {},
            onFirstToken = {},
            onRoundAwaiting = {},
            persist = { _, _, _, _, _, _, _ -> },
            startedAt = 0L,
            compactionPolicy = policy,
        )

        val seed = listOf(PromptMessage("user", listOf("orig")))
        ports.request(step = 1, messages = seed, keepTailMessages = 0)
        assertEquals(emptyList<String>(), events, "首步无换模不触发 compactOnModelSwitch")

        // 切换小窗口模型 → 委托给 compactOnModelSwitch
        currentModel = smallModel
        val step2 = ports.request(step = 2, messages = seed, keepTailMessages = 0)
        assertEquals(listOf("switch:m-small"), events)
        assertEquals("switched-compact", sentRequests.last().messages.single().texts.single())
        assertEquals("switched-compact", step2.rewritten?.single()?.texts?.single())

        // 轮间压缩 → 委托给 compactBeforeNextStep
        val after = ports.beforeNextStep(step = 2, messages = seed)
        assertEquals(listOf("switch:m-small", "next:2"), events)
        assertEquals("next-step-compact", after.single().texts.single())
    }
}
