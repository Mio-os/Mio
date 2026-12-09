package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.domain.lifecycle.TurnCommittedContext
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.UserProfileRepository
import com.mine.mio.core.domain.session.BudgetOutcome
import com.mine.mio.core.domain.task.CompressionBudget
import com.mine.mio.core.domain.task.CompressionOutcome
import com.mine.mio.core.domain.task.PreCompactionCache
import com.mine.mio.core.domain.task.SkipReason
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 双线压缩核心单测：
// 1. compressModelId 留空自动回落主聊天模型，并优先走同模型 KV 复用压缩（失败透明降级原文本压缩）；
// 2. 50% 后台预压缩越线后直接生成摘要落库当新锚点并回调 onCompacted；
// 3. 后台预压缩在飞且尚未结束时撞 75% 触顶线：前台直接接管等待其落库，绝不重复调模型；
// 4. 预压缩比例 = 0 时关闭后台预压缩，但 75% 触顶压缩照常工作；
// 5. 后台预压缩连续失败 3 次熔断不影响 75% 触顶压缩，触顶成功后解除熔断。
class PreCompactionAndFallbackTest {

    private fun assistant() = Assistant(id = "a1", name = "助手", avatar = "")

    private fun chain(count: Int = 10): List<ChatMessage> = (0 until count).map { i ->
        val text = "啊".repeat(100 - CompressionBudget.PER_MESSAGE_OVERHEAD_TOKENS)
        if (i % 2 == 0) ChatMessage(id = "u${i / 2}", role = ChatRole.User, parts = listOf(ChatMessagePart.Text(text)), createdAt = (i + 1) * 100L)
        else ChatMessage(id = "a${i / 2}", role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Text(text)), createdAt = (i + 1) * 100L, finishedAt = (i + 1) * 100L)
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

        val out = impl.fold(assistant(), "s1", messages.current(), Trigger.Auto, "")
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

        val out = impl.fold(assistant(), "s1", messages.current(), Trigger.Auto, "")
        assertTrue(out is BudgetOutcome.Compressed)
        assertEquals(1, fallbackCalls)
        assertEquals("fallback-ok", messages.lastSummary)
    }

    @Test
    fun `background pre-compaction at 50 percent persists summary directly and updates anchor`() = runTest {
        // 窗口 1200 / 预压线 50% = 600 / 触顶线 75% = 900；8 条消息 = 800 ∈ (600, 900]。
        val cfg = SessionConfig(compressModelId = "", compressPrecompactPercent = 50, compressTriggerPercent = 75, compressKeepPercent = 40, compressRatio = 30)
        val sessions = FakeSessions(ChatSession("s1", "S", assistantId = "a1", modelId = "chat-m", config = cfg))
        val models = FakeModels(ModelInfo("chat-m", "gpt-5", "GPT-5", "p1", contextTokens = 1_200))
        val messages = FakeMessages(chain(8))
        val cache = PreCompactionCache()
        var llmCalls = 0
        var compactedNotifications = 0
        val impl = ContextBudgetImpl(
            sessionRepo = sessions,
            modelRepo = models,
            messageRepo = messages,
            settingsRepo = fakeSettings(),
            compress = { plan, _, _ -> llmCalls++; CompressionOutcome.Success("pre-summary", plan.modelId, 1) },
            preCompactionCache = cache,
            onCompacted = { compactedNotifications++ },
        )

        val hook = PreCompactionTurnHook(sessions, FakeAssistants(assistant()), messages) { a, sid, ch ->
            impl.tryPreCompact(a, sid, ch)
        }
        hook.onTurnCommittedAsync(TurnCommittedContext("s1", "rep-1", emptyList(), RunSource.USER, RunContext.user("s1")))
        assertEquals(1, llmCalls, "达到 50% 预压线应触发一次后台预压缩并直接落库")
        assertEquals("pre-summary", messages.lastSummary)
        assertEquals(1, compactedNotifications, "落库后应立即触发界面刷新")

        // 压完后的最新链水位已回落到 75% 以下，下一轮发消息直接跳过触顶压缩
        val out = impl.fold(assistant(), "s1", messages.current(), Trigger.Auto, "继续")
        assertEquals(BudgetOutcome.Skipped(SkipReason.BelowThreshold), out)
        assertEquals(1, llmCalls, "后台预压缩已直接生效，发消息无需重压")
    }

    @Test
    fun `foreground threshold fold awaits in-flight background pre-compaction without duplicate LLM call`() = runTest {
        val cfg = SessionConfig(compressModelId = "", compressPrecompactPercent = 50, compressTriggerPercent = 75, compressKeepPercent = 40, compressRatio = 30)
        val sessions = FakeSessions(ChatSession("s1", "S", assistantId = "a1", modelId = "chat-m", config = cfg))
        val models = FakeModels(ModelInfo("chat-m", "gpt-5", "GPT-5", "p1", contextTokens = 1_200))
        val messages = FakeMessages(chain(10)) // 1000 > 900(75%) 且 > 600(50%)
        val cache = PreCompactionCache()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var llmCalls = 0
        val impl = ContextBudgetImpl(
            sessionRepo = sessions,
            modelRepo = models,
            messageRepo = messages,
            settingsRepo = fakeSettings(),
            compress = { plan, _, _ ->
                llmCalls++
                started.complete(Unit)
                release.await()
                CompressionOutcome.Success("shared-summary", plan.modelId, 1)
            },
            preCompactionCache = cache,
        )

        val bg = async { impl.tryPreCompact(assistant(), "s1", messages.current()) }
        started.await()

        val statuses = mutableListOf<String?>()
        val fg = async {
            impl.fold(assistant(), "s1", messages.current(), Trigger.Auto, "继续", onStatus = { statuses += it })
        }
        release.complete(Unit)

        assertTrue(bg.await())
        val fgOutcome = fg.await()
        assertTrue(fgOutcome is BudgetOutcome.Compressed, "实际=$fgOutcome")
        assertEquals(1, llmCalls, "前台触顶压缩应接管在飞后台预压缩，不得重复调用模型")
        assertEquals(listOf(ContextBudgetImpl.FOREGROUND_COMPACTING_LABEL, null), statuses)
    }

    @Test
    fun `background circuit breaker trips after 3 failures without blocking foreground threshold fold`() = runTest {
        val cfg = SessionConfig(compressModelId = "", compressPrecompactPercent = 50, compressTriggerPercent = 75, compressKeepPercent = 30, compressRatio = 100)
        val sessions = FakeSessions(ChatSession("s1", "S", assistantId = "a1", modelId = "chat-m", config = cfg))
        val models = FakeModels(ModelInfo("chat-m", "gpt-5", "GPT-5", "p1", contextTokens = 1_200))
        val messages = FakeMessages(chain(10))
        val cache = PreCompactionCache()
        var fail = true
        var calls = 0
        val impl = ContextBudgetImpl(
            sessionRepo = sessions,
            modelRepo = models,
            messageRepo = messages,
            settingsRepo = fakeSettings(),
            compress = { plan, _, _ ->
                calls++
                if (fail) CompressionOutcome.Failed("timeout")
                else CompressionOutcome.Success("fg-ok", plan.modelId, 1)
            },
            preCompactionCache = cache,
        )
        repeat(5) { assertFalse(impl.tryPreCompact(assistant(), "s1", messages.current())) }
        assertEquals(3, calls, "后台预压缩连续失败 3 次后熔断不再白耗 Token")
        assertTrue(cache.isCircuitOpen("s1"))

        // 后台熔断不得拦住 75% 触顶压缩，且触顶成功后应自动恢复后台熔断
        fail = false
        val out = impl.fold(assistant(), "s1", messages.current(), Trigger.Auto, "")
        assertTrue(out is BudgetOutcome.Compressed)
        assertFalse(cache.isCircuitOpen("s1"))
    }

    @Test
    fun `precompact percent 0 disables background pre-compaction while threshold fold still works`() = runTest {
        val cfg = SessionConfig(
            compressModelId = "",
            compressPrecompactPercent = 0,
            compressTriggerPercent = 75,
            compressKeepPercent = 30,
            compressRatio = 100,
        )
        val sessions = FakeSessions(ChatSession("s1", "S", assistantId = "a1", modelId = "chat-m", config = cfg))
        val models = FakeModels(ModelInfo("chat-m", "gpt-5", "GPT-5", "p1", contextTokens = 1_200))
        val messages = FakeMessages(chain(9))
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

        assertFalse(impl.tryPreCompact(assistant(), "s1", messages.current()))
        assertEquals(0, llmCalls, "预压缩比例 = 0 时不应触发后台预压缩")

        val out = impl.fold(assistant(), "s1", messages.current(), Trigger.Auto, "啊".repeat(100))
        assertTrue(out is BudgetOutcome.Compressed)
        assertEquals(1, llmCalls, "真到达 75% 触顶线后应同步压缩")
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
    }

    private class FakeModels(private val m: ModelInfo) : ModelRepository {
        override val models = flowOf(listOf(m))
        override fun modelsSnapshot() = listOf(m)
        override suspend fun getById(id: String) = if (id == m.id) m else null
        override suspend fun getByProvider(providerId: String) = listOf(m)
        override suspend fun upsert(model: ModelInfo) {}
        override suspend fun delete(id: String) {}
    }

    private class FakeMessages(initial: List<ChatMessage>) : MessageRepository {
        private val rows = initial.toMutableList()
        var lastSummary: String? = null
        fun current(): List<ChatMessage> = rows.toList()
        override suspend fun getTimeline(sessionId: String) = SessionTimeline(rows.toList(), emptyMap())
        override suspend fun getWindow(sessionId: String, request: com.mine.mio.core.model.TimelineWindowRequest) = error("unused")
        override suspend fun hasAnyMessage(sessionId: String) = rows.isNotEmpty()
        override suspend fun appendUser(sessionId: String, id: String, parts: List<ChatMessagePart>, source: String) = error("unused")
        override suspend fun setReceiptPlacement(receiptIds: List<String>, placement: com.mine.mio.core.model.ReceiptPlacement?) {}
        override suspend fun seedGreeting(sessionId: String, groupId: String, texts: List<String>, selectedIndex: Int, createdAt: Long) = error("unused")
        override suspend fun appendAssistant(sessionId: String, id: String, parts: List<ChatMessagePart>, modelId: String?, usage: com.mine.mio.core.model.TokenUsage?, lastUsage: com.mine.mio.core.model.TokenUsage?, stats: com.mine.mio.core.model.GenerationStats?, createdAt: Long, finishedAt: Long?) = error("unused")
        override suspend fun regenerate(existingId: String, id: String, parts: List<ChatMessagePart>, modelId: String?, usage: com.mine.mio.core.model.TokenUsage?, lastUsage: com.mine.mio.core.model.TokenUsage?, stats: com.mine.mio.core.model.GenerationStats?, createdAt: Long, finishedAt: Long?) = error("unused")
        override suspend fun insertSummary(sessionId: String, id: String, content: String, foldedFromId: String, foldedToId: String, modelId: String?): ChatMessage {
            lastSummary = content
            val now = 10_000L
            val row = ChatMessage(id, ChatRole.Assistant, listOf(ChatMessagePart.Summary(content, foldedFromId, foldedToId, createdAt = now)), createdAt = now)
            val idx = rows.indexOfFirst { it.id == foldedToId }
            if (idx >= 0) rows.add(idx + 1, row)
            return row
        }
        override suspend fun unfoldSummary(summaryId: String) {}
        override suspend fun versionsOf(messageId: String) = emptyList<ChatMessage>()
        override suspend fun selectVersion(messageId: String) {}
        override suspend fun delete(messageId: String) {}
        override suspend fun editMessage(messageId: String, parts: List<ChatMessagePart>) = error("unused")
        override suspend fun resetAfter(messageId: String) {}
    }

    private fun fakeSettings(): UserProfileRepository = java.lang.reflect.Proxy.newProxyInstance(
        UserProfileRepository::class.java.classLoader,
        arrayOf(UserProfileRepository::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "getUserProfile" -> flow { emit(UserProfile(name = "用户")) }
            "userProfileSnapshot" -> UserProfile(name = "用户")
            else -> Unit
        }
    } as UserProfileRepository
}
