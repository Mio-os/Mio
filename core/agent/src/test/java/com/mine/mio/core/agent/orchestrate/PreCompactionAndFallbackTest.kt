package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.domain.lifecycle.TurnCommittedContext
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.domain.session.BudgetOutcome
import com.mine.mio.core.domain.task.CompressionBudget
import com.mine.mio.core.domain.task.CompressionOutcome
import com.mine.mio.core.domain.task.PreCompactionCache
import com.mine.mio.core.domain.task.Trigger
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SessionTimeline
import com.mine.mio.core.model.UserProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// P2-2A 压缩统一与后台预压缩单测：
// 1. compressModelId 留空自动回落主聊天模型，并优先走同模型 KV 复用压缩（失败透明降级原文本压缩）；
// 2. 68%–80% 预热区后台预压缩生成草稿，真撞线命中指纹零等待秒切（零模型调用）；
// 3. 历史变化导致指纹失配时自动回退同步压缩；连续失败 3 次自动熔断。
class PreCompactionAndFallbackTest {

    private fun assistant() = Assistant(id = "a1", name = "助手", avatar = "", modelId = "chat-m")

    private fun chain(count: Int = 10): List<ChatMessage> = (0 until count).map { i ->
        val text = "啊".repeat(100 - CompressionBudget.PER_MESSAGE_OVERHEAD_TOKENS)
        if (i % 2 == 0) ChatMessage(id = "u${i / 2}", role = ChatRole.User, parts = listOf(ChatMessagePart.Text(text)))
        else ChatMessage(id = "a${i / 2}", role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Text(text)))
    }

    @Test
    fun `empty compressModelId falls back to chatModelId and prefers KV inline compression`() = runTest {
        val sessions = FakeSessions(ChatSession("s1", "S", assistantId = "a1", modelId = "chat-m", config = SessionConfig(compressModelId = "", compressTriggerPercent = 50, compressKeepPercent = 30, compressRatio = 100)))
        val models = FakeModels(ModelInfo("chat-m", "gpt-5", "GPT-5", "p1", contextTokens = 1_000))
        val messages = FakeMessages(chain(10))
        var inlineModelUsed: String? = null
        var fallbackCalls = 0
        val impl = ContextBudgetImpl(
            sessionRepo = sessions,
            modelRepo = models,
            messageRepo = messages,
            settingsRepo = fakeSettings(),
            compress = { _, _, _ -> fallbackCalls++; CompressionOutcome.Success("fallback-summary", "chat-m", 1) },
            inlineCompress = { plan, _, _, _, _ ->
                inlineModelUsed = plan.modelId
                CompressionOutcome.Success("kv-inline-summary", plan.modelId, 1)
            },
        )

        val out = impl.fold(assistant(), "s1", chain(10), Trigger.Auto, "")
        assertTrue(out is BudgetOutcome.Compressed)
        assertEquals("chat-m", inlineModelUsed)
        assertEquals(0, fallbackCalls)
        assertEquals("kv-inline-summary", messages.lastSummary)
    }

    @Test
    fun `inline compression failure transparently falls back to standard text compression`() = runTest {
        val sessions = FakeSessions(ChatSession("s1", "S", assistantId = "a1", modelId = "chat-m", config = SessionConfig(compressModelId = "", compressTriggerPercent = 50, compressKeepPercent = 30, compressRatio = 100)))
        val models = FakeModels(ModelInfo("chat-m", "gpt-5", "GPT-5", "p1", contextTokens = 1_000))
        val messages = FakeMessages(chain(10))
        var fallbackCalls = 0
        val impl = ContextBudgetImpl(
            sessionRepo = sessions,
            modelRepo = models,
            messageRepo = messages,
            settingsRepo = fakeSettings(),
            compress = { plan, _, _ -> fallbackCalls++; CompressionOutcome.Success("fallback-ok", plan.modelId, 1) },
            inlineCompress = { _, _, _, _, _ -> CompressionOutcome.Failed("tool call emitted") },
        )

        val out = impl.fold(assistant(), "s1", chain(10), Trigger.Auto, "")
        assertTrue(out is BudgetOutcome.Compressed)
        assertEquals(1, fallbackCalls)
        assertEquals("fallback-ok", messages.lastSummary)
    }

    @Test
    fun `background pre-compaction warms in lead zone and fold hits cache with zero extra LLM calls`() = runTest {
        // 窗口 1200 / 触发 80% = 960 / 预热线 68% = 816；9 条消息 = 900 ∈ (816, 960] 命中预热区。
        val cfg = SessionConfig(compressModelId = "", compressTriggerPercent = 80, compressKeepPercent = 30, compressRatio = 100)
        val sessions = FakeSessions(ChatSession("s1", "S", assistantId = "a1", modelId = "chat-m", config = cfg))
        val models = FakeModels(ModelInfo("chat-m", "gpt-5", "GPT-5", "p1", contextTokens = 1_200))
        val nineMsgs = chain(9)
        val messages = FakeMessages(nineMsgs)
        val cache = PreCompactionCache()
        var llmCalls = 0
        val impl = ContextBudgetImpl(
            sessionRepo = sessions,
            modelRepo = models,
            messageRepo = messages,
            settingsRepo = fakeSettings(),
            compress = { plan, _, _ -> llmCalls++; CompressionOutcome.Success("pre-summary", plan.modelId, 1) },
            preCompactionCache = cache,
        )

        val hook = PreCompactionTurnHook(sessions, FakeAssistants(assistant()), messages) { a, sid, ch ->
            impl.tryPreCompact(a, sid, ch)
        }
        hook.onTurnCommittedAsync(TurnCommittedContext("s1", "rep-1", emptyList(), RunSource.USER, RunContext.user("s1")))
        assertEquals(1, llmCalls, "预热区应触发一次后台预压缩")
        assertEquals("pre-summary", cache.peek("s1")?.content)

        // 随后带 100 token pendingInput 撞过 960 临界点（总 1000 > 960），折叠边界不变 → 0ms 命中草稿，不再调 LLM
        val out = impl.fold(assistant(), "s1", nineMsgs, Trigger.Auto, "啊".repeat(100))
        assertTrue(out is BudgetOutcome.Compressed)
        assertEquals(1, llmCalls, "撞线直接消费预压缩草稿，不应再调用模型")
        assertEquals("pre-summary", messages.lastSummary)
        assertNull(cache.peek("s1"), "落盘后缓存已清空")
    }

    @Test
    fun `pre-compaction circuit breaker trips after 3 consecutive failures`() = runTest {
        val cfg = SessionConfig(compressModelId = "", compressTriggerPercent = 80, compressKeepPercent = 30, compressRatio = 100)
        val sessions = FakeSessions(ChatSession("s1", "S", assistantId = "a1", modelId = "chat-m", config = cfg))
        val models = FakeModels(ModelInfo("chat-m", "gpt-5", "GPT-5", "p1", contextTokens = 1_200))
        val nineMsgs = chain(9)
        val messages = FakeMessages(nineMsgs)
        val cache = PreCompactionCache()
        var calls = 0
        val impl = ContextBudgetImpl(
            sessionRepo = sessions,
            modelRepo = models,
            messageRepo = messages,
            settingsRepo = fakeSettings(),
            compress = { _, _, _ -> calls++; CompressionOutcome.Failed("timeout") },
            preCompactionCache = cache,
        )
        repeat(5) { assertFalse(impl.tryPreCompact(assistant(), "s1", nineMsgs)) }
        assertEquals(3, calls, "连续失败 3 次后熔断不再重复调用")
        assertTrue(cache.isCircuitOpen("s1"))
    }

    @Test
    fun `threshold mode disables background pre-compaction while threshold fold still works`() = runTest {
        val cfg = SessionConfig(
            compressModelId = "",
            compressPrecompact = false,
            compressTriggerPercent = 80,
            compressKeepPercent = 30,
            compressRatio = 100,
        )
        val sessions = FakeSessions(ChatSession("s1", "S", assistantId = "a1", modelId = "chat-m", config = cfg))
        val models = FakeModels(ModelInfo("chat-m", "gpt-5", "GPT-5", "p1", contextTokens = 1_200))
        val nineMsgs = chain(9)
        val messages = FakeMessages(nineMsgs)
        val cache = PreCompactionCache()
        var llmCalls = 0
        val impl = ContextBudgetImpl(
            sessionRepo = sessions,
            modelRepo = models,
            messageRepo = messages,
            settingsRepo = fakeSettings(),
            compress = { plan, _, _ -> llmCalls++; CompressionOutcome.Success("threshold-summary", plan.modelId, 1) },
            preCompactionCache = cache,
        )

        assertFalse(impl.tryPreCompact(assistant(), "s1", nineMsgs))
        assertEquals(0, llmCalls, "触顶压缩模式不应在预热区触发后台预压缩")
        assertNull(cache.peek("s1"))

        val out = impl.fold(assistant(), "s1", nineMsgs, Trigger.Auto, "啊".repeat(100))
        assertTrue(out is BudgetOutcome.Compressed)
        assertEquals(1, llmCalls, "真到达触发线后应同步压缩并复用当前聊天模型")
    }

    private class FakeSessions(vararg list: ChatSession) : SessionRepository {
        private val map = list.associateBy { it.id }.toMutableMap()
        override fun observeByAssistant(assistantId: String) = MutableStateFlow(map.values.toList())
        override fun observeChildren(parentSessionId: String) = MutableStateFlow(emptyList<ChatSession>())
        override fun observeMainSessions() = MutableStateFlow(map.values.toList())
        override suspend fun mainSessionIds() = map.keys.toList()
        override suspend fun sessionIdsOfAssistant(assistantId: String) = map.keys.toList()
        override suspend fun getById(id: String) = map[id]
        override fun observeById(id: String) = MutableStateFlow(map[id])
        override suspend fun latestWithMessages(assistantId: String) = null
        override suspend fun upsert(session: ChatSession) { map[session.id] = session }
        override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) {}
        override suspend fun delete(id: String) { map.remove(id) }
        override suspend fun delete(ids: List<String>) { ids.forEach(map::remove) }
        override suspend fun setPinned(id: String, pinned: Boolean) {}
        override suspend fun setPinned(ids: List<String>, pinned: Boolean) {}
        override suspend fun rename(id: String, title: String) {}
        override suspend fun touch(id: String) {}
        override suspend fun sweepOrphanChildren() {}
        override suspend fun sweepDerivedSessions(cutoff: Long) = 0
        override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) {}
    }

    private class FakeAssistants(private val a: Assistant) : AssistantRepository {
        override val assistants = flowOf(listOf(a))
        override fun assistantsSnapshot() = listOf(a)
        override suspend fun assistantsNow() = listOf(a)
        override suspend fun getById(id: String) = if (id == a.id) a else null
        override suspend fun upsert(assistant: Assistant) {}
        override suspend fun delete(id: String) {}
        override suspend fun copy(id: String) = null
        override suspend fun assistantConfig(id: String) = SessionConfig()
        override suspend fun updateAssistantConfig(id: String, transform: (SessionConfig) -> SessionConfig) {}
    }

    private class FakeModels(private val m: ModelInfo) : ModelRepository {
        override val models = flowOf(listOf(m))
        override fun modelsSnapshot() = listOf(m)
        override suspend fun getById(id: String) = if (id == m.id) m else null
        override suspend fun getByProvider(providerId: String) = listOf(m)
        override suspend fun upsert(model: ModelInfo) {}
        override suspend fun delete(id: String) {}
    }

    private class FakeMessages(private val list: List<ChatMessage>) : MessageRepository {
        var lastSummary: String? = null
        override suspend fun getTimeline(sessionId: String) = SessionTimeline(list, emptyMap())
        override suspend fun getWindow(sessionId: String, request: com.mine.mio.core.model.TimelineWindowRequest) = error("unused")
        override suspend fun hasAnyMessage(sessionId: String) = list.isNotEmpty()
        override suspend fun appendUser(sessionId: String, id: String, parts: List<ChatMessagePart>, parentId: String?, source: String) = error("unused")
        override suspend fun setReceiptPlacement(receiptIds: List<String>, placement: com.mine.mio.core.model.ReceiptPlacement?) {}
        override suspend fun seedGreeting(sessionId: String, groupId: String, texts: List<String>, selectedIndex: Int, createdAt: Long) = error("unused")
        override suspend fun appendAssistant(sessionId: String, id: String, parentId: String, parts: List<ChatMessagePart>, modelId: String?, usage: com.mine.mio.core.model.TokenUsage?, lastUsage: com.mine.mio.core.model.TokenUsage?, stats: com.mine.mio.core.model.GenerationStats?, createdAt: Long, finishedAt: Long?) = error("unused")
        override suspend fun regenerate(existingId: String, id: String, parts: List<ChatMessagePart>, modelId: String?, usage: com.mine.mio.core.model.TokenUsage?, lastUsage: com.mine.mio.core.model.TokenUsage?, stats: com.mine.mio.core.model.GenerationStats?, createdAt: Long, finishedAt: Long?) = error("unused")
        override suspend fun insertSummary(sessionId: String, id: String, content: String, foldedFromId: String, foldedToId: String, modelId: String?): ChatMessage {
            lastSummary = content
            return ChatMessage(id, ChatRole.Assistant, listOf(ChatMessagePart.Summary(content, foldedFromId, foldedToId)))
        }
        override suspend fun unfoldSummary(summaryId: String) {}
        override suspend fun versionsOf(messageId: String) = emptyList<ChatMessage>()
        override suspend fun selectVersion(messageId: String) {}
        override suspend fun delete(messageId: String) {}
        override suspend fun editMessage(messageId: String, parts: List<ChatMessagePart>) = error("unused")
        override suspend fun resetAfter(messageId: String) {}
    }

    private fun fakeSettings(): SettingsRepository = java.lang.reflect.Proxy.newProxyInstance(
        SettingsRepository::class.java.classLoader,
        arrayOf(SettingsRepository::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "getUserProfile" -> flow { emit(UserProfile(name = "用户")) }
            "userProfileSnapshot" -> UserProfile(name = "用户")
            else -> Unit
        }
    } as SettingsRepository
}
