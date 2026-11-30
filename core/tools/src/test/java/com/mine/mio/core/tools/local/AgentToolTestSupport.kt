package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.SessionTurnRequest
import com.mine.mio.core.domain.session.SessionTurnResult
import com.mine.mio.core.domain.session.SessionTurnService
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SessionTimeline
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.model.TokenUsage
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

// AgentRunTool 单测共用装具：全部是假仓储（不碰 Android、不碰 Room），子代理 = 主库真会话。

internal class FakeModelRepository : ModelRepository {
    private val byId = mutableMapOf<String, ModelInfo>()
    fun add(m: ModelInfo) { byId[m.id] = m }
    fun clear() = byId.clear()
    override val models: Flow<List<ModelInfo>> = flowOf(emptyList())
    override fun modelsSnapshot(): List<ModelInfo> = byId.values.toList()
    override suspend fun getById(id: String): ModelInfo? = byId[id]
    override suspend fun getByProvider(providerId: String): List<ModelInfo> =
        byId.values.filter { it.providerId == providerId }
    override suspend fun upsert(model: ModelInfo) = Unit
    override suspend fun delete(id: String) = Unit
}

internal class FakeProviderRepository : ProviderRepository {
    private val byId = mutableMapOf<String, Provider>()
    fun add(p: Provider) { byId[p.id] = p }
    override val providers: Flow<List<Provider>> = flowOf(emptyList())
    override suspend fun getById(id: String): Provider? = byId[id]
    override suspend fun upsert(provider: Provider) = Unit
    override suspend fun delete(id: String) = Unit
    override suspend fun reorder(orderedIds: List<String>) = Unit
}

// 记录型流式客户端：reply 按「请求 + 第几个请求」出事件；requests 记录请求体。
internal class FakeStreamRepository : ChatStreamRepository {
    var reply: suspend (ChatStreamRequest, Int) -> List<ChatStreamEvent> = { _, _ ->
        listOf(ChatStreamEvent.TextDelta("摘要"), ChatStreamEvent.Done())
    }
    private val counter = AtomicInteger()
    val requests: MutableList<ChatStreamRequest> = Collections.synchronizedList(mutableListOf())

    override fun stream(request: ChatStreamRequest): Flow<ChatStreamEvent> = flow {
        requests.add(request)
        for (event in reply(request, counter.incrementAndGet())) emit(event)
    }
}

internal class FakeSessionRepository : SessionRepository {
    val byId = mutableMapOf<String, ChatSession>()
    fun add(s: ChatSession) { byId[s.id] = s }
    override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> =
        flowOf(byId.values.filter { it.assistantId == assistantId })
    override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> =
        flowOf(byId.values.filter { it.parentSessionId == parentSessionId })
    override fun observeMainSessions(): Flow<List<ChatSession>> = flowOf(byId.values.toList())
    override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> =
        byId.values.filter { it.assistantId == assistantId }.map { it.id }
    override suspend fun mainSessionIds(): List<String> = byId.values.map { it.id }
    override suspend fun getById(id: String): ChatSession? = byId[id]
    override fun observeById(id: String): Flow<ChatSession?> = MutableStateFlow(byId[id])
    override suspend fun latestWithMessages(assistantId: String): ChatSession? = null
    override suspend fun upsert(session: ChatSession) { byId[session.id] = session }
    override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) {
        byId[sessionId]?.let { byId[sessionId] = it.copy(config = transform(it.config)) }
    }
    override suspend fun delete(id: String) { byId.remove(id) }
    override suspend fun delete(ids: List<String>) { ids.forEach { byId.remove(it) } }
    override suspend fun setPinned(id: String, pinned: Boolean) = Unit
    override suspend fun setPinned(ids: List<String>, pinned: Boolean) = Unit
    override suspend fun rename(id: String, title: String) = Unit
    override suspend fun touch(id: String) = Unit
    override suspend fun sweepOrphanChildren() = Unit
        override suspend fun sweepDerivedSessions(cutoff: Long): Int = 0
    override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) = Unit
}

internal class FakeAssistantRepository : AssistantRepository {
    private val byId = mutableMapOf<String, Assistant>()
    fun add(a: Assistant) { byId[a.id] = a }
    override val assistants: Flow<List<Assistant>> = flowOf(emptyList())
    override fun assistantsSnapshot(): List<Assistant> = byId.values.toList()
    override suspend fun assistantsNow(): List<Assistant> = byId.values.toList()
    override suspend fun getById(id: String): Assistant? = byId[id]
    override suspend fun upsert(assistant: Assistant) { byId[assistant.id] = assistant }
    override suspend fun delete(id: String) { byId.remove(id) }
    override suspend fun copy(id: String): Assistant? = null
        override suspend fun assistantConfig(id: String): SessionConfig = SessionConfig()
        override suspend fun updateAssistantConfig(id: String, transform: (SessionConfig) -> SessionConfig) = Unit
}

// 后台路径轮询等待：断言前等异步产物就位；条件成立即真，超时回末次判定。
internal fun awaitUntil(timeoutMs: Long = 5_000, cond: () -> Boolean): Boolean {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
        if (cond()) return true
        Thread.sleep(20)
    }
    return cond()
}

// 选中态仓储假件：snapshot 供 ChatSelection 构造期预填；写方法只回写内存流。
internal class FakeSelectionStore : SelectionStore {
    var snapshot = StartupSnapshot()
    private val modelIdFlow = MutableStateFlow("")
    private val assistantIdFlow = MutableStateFlow("")
    private val sessionIdFlow = MutableStateFlow("")
    override val modelId: Flow<String> = modelIdFlow
    override val assistantId: Flow<String> = assistantIdFlow
    override val sessionId: Flow<String> = sessionIdFlow
    override suspend fun setModelId(id: String) { modelIdFlow.value = id }
    override suspend fun setAssistantId(id: String) { assistantIdFlow.value = id }
    override suspend fun setSessionId(id: String) { sessionIdFlow.value = id }
    override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) {
        assistantIdFlow.value = assistantId
        sessionIdFlow.value = sessionId
    }
    override fun startupSnapshot(): StartupSnapshot = snapshot
    override fun syncStartupMirror(snapshot: StartupSnapshot) { this.snapshot = snapshot }
}

// 生成服务假件：只记录请求并按 resultFor 立即回调终局；resultFor = null 表示永不收尾（占满活跃计数）。
internal class FakeTurnService : SessionTurnService {
    val running = mutableSetOf<String>()
    override fun isRunning(sessionId: String) = sessionId in running
    private val executions = AtomicInteger()
    val requests = Collections.synchronizedList(mutableListOf<SessionTurnRequest>())
    val steers = Collections.synchronizedList(mutableListOf<Pair<String, List<ChatMessagePart>>>())
    val cancelled = Collections.synchronizedList(mutableListOf<String>())
    var steerSupported: Boolean = true
    var resultFor: ((SessionTurnRequest) -> SessionTurnResult?)? = { req ->
        SessionTurnResult("a-${req.sessionId}", listOf(ChatMessagePart.Text("报告")), null, SessionTurnResult.Status.COMPLETED)
    }

    override fun startExecution(request: SessionTurnRequest): String {
        val id = "test-run-${executions.incrementAndGet()}"
        requests.add(request)
        resultFor?.invoke(request)?.let { kotlinx.coroutines.runBlocking { request.onFinished(it) } }
        return id
    }

    override fun steer(sessionId: String, parts: List<ChatMessagePart>, preview: String): Boolean {
        if (!steerSupported || sessionId !in running || parts.isEmpty()) return false
        steers.add(sessionId to parts)
        return true
    }

    override fun cancel(sessionId: String) {
        cancelled.add(sessionId)
    }
}

// 真 fork 假件：只记录 forkWindow 调用（源会话、目标会话、窗口 id 链）。
internal class FakeSessionForkRepository : com.mine.mio.core.domain.repository.SessionForkRepository {
    val calls = Collections.synchronizedList(mutableListOf<Triple<String, String, List<String>>>())

    override suspend fun branchSession(sourceId: String): String? = null

    override suspend fun forkWindow(sourceSessionId: String, targetSessionId: String, messageIds: List<String>, requireComplete: Boolean) {
        calls += Triple(sourceSessionId, targetSessionId, messageIds)
    }

    override suspend fun forkFull(sourceSessionId: String, targetSessionId: String) = Unit
}

// 消息树假件：只喂 timeline；写方法全部空实现（控制面测试不写消息树）。
internal class FakeMessageRepository : MessageRepository {
    var timeline: SessionTimeline = SessionTimeline(messages = emptyList(), versions = emptyMap())

    override suspend fun getWindow(
        sessionId: String,
        request: com.mine.mio.core.model.TimelineWindowRequest,
    ): com.mine.mio.core.model.TimelineWindow = error("Unexpected display window read")
    override suspend fun getTimeline(sessionId: String): SessionTimeline = timeline
    override suspend fun hasAnyMessage(sessionId: String): Boolean = timeline.messages.isNotEmpty()
    override suspend fun appendUser(
        sessionId: String,
        id: String,
        parts: List<ChatMessagePart>,
        parentId: String?,
        source: String,
    ): ChatMessage = error("测试假件不支持写")
    override suspend fun setReceiptPlacement(receiptIds: List<String>, placement: ReceiptPlacement?) = error("测试假件不支持写")
    override suspend fun seedGreeting(
        sessionId: String,
        groupId: String,
        texts: List<String>,
        selectedIndex: Int,
        createdAt: Long,
    ): ChatMessage = error("测试假件不支持写")
    override suspend fun appendAssistant(
        sessionId: String,
        id: String,
        parentId: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        usage: TokenUsage?,
        lastUsage: TokenUsage?,
        stats: GenerationStats?,
        createdAt: Long,
        finishedAt: Long?,
    ): ChatMessage = error("测试假件不支持写")
    override suspend fun regenerate(
        existingId: String,
        id: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        usage: TokenUsage?,
        lastUsage: TokenUsage?,
        stats: GenerationStats?,
        createdAt: Long,
        finishedAt: Long?,
    ): ChatMessage = error("测试假件不支持写")
    override suspend fun insertSummary(
        sessionId: String,
        id: String,
        content: String,
        foldedFromId: String,
        foldedToId: String,
        modelId: String?,
    ): ChatMessage = error("测试假件不支持写")
    override suspend fun unfoldSummary(summaryId: String) = Unit
    override suspend fun versionsOf(messageId: String): List<ChatMessage> = emptyList()
    override suspend fun selectVersion(messageId: String) = Unit
    override suspend fun delete(messageId: String) = Unit
    override suspend fun editMessage(messageId: String, parts: List<ChatMessagePart>): ChatMessage = error("测试假件不支持写")
    override suspend fun resetAfter(messageId: String) = Unit
}
