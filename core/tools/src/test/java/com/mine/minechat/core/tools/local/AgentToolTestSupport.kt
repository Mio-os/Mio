package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.SelectionStore
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.SessionTurnRequest
import com.mine.minechat.core.domain.session.SessionTurnResult
import com.mine.minechat.core.domain.session.SessionTurnService
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.GenerationStats
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.SessionTimeline
import com.mine.minechat.core.model.StartupSnapshot
import com.mine.minechat.core.model.TokenUsage
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

/**
 * [AgentRunTool] / [AgentSendTool] 单测共用装具（真会话化 2026-10-22）：
 * 全部是假仓储（不碰 Android、不碰 Room）——子代理 = 主库真会话（FakeSessionRepository）+
 * 主消息树（FakeMessageRepository），不再有 subagent.db 假件。
 */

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

/** 记录型流式客户端：reply 按「请求 + 第几个请求」出事件；requests 记录请求体（顺序 = 开始 collect 序）。 */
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
    override suspend fun getById(id: String): ChatSession? = byId[id]
    override fun observeById(id: String): Flow<ChatSession?> = MutableStateFlow(byId[id])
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
}

/**
 * 后台路径轮询等待（纯后台化 2026-10-22）：AgentBackgroundJobs 跑在 Dispatchers.IO，
 * 工具 invoke 即回 ⇒ 断言前须等子会话行/请求/落库等异步产物就位；条件成立即真，超时回末次判定。
 */
internal fun awaitUntil(timeoutMs: Long = 5_000, cond: () -> Boolean): Boolean {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
        if (cond()) return true
        Thread.sleep(20)
    }
    return cond()
}

/** 选中态仓储假件：snapshot 供 ChatSelection 构造期预填（三指针同步读）；写方法只回写内存流。 */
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

/**
 * 生成服务假件（方案 A）：只记录请求并按 [resultFor] 立即回调终局；
 * `resultFor = null` = 永不收尾（用来占满活跃计数）。
 */
internal class FakeTurnService : SessionTurnService {
    val requests = Collections.synchronizedList(mutableListOf<SessionTurnRequest>())
    val cancelled = Collections.synchronizedList(mutableListOf<String>())
    var resultFor: ((SessionTurnRequest) -> SessionTurnResult?)? = { req ->
        SessionTurnResult("a-${req.sessionId}", listOf(ChatMessagePart.Text("报告")), null, SessionTurnResult.Status.COMPLETED)
    }

    override fun start(request: SessionTurnRequest): Boolean {
        requests.add(request)
        resultFor?.invoke(request)?.let { request.onFinished(it) }
        return true
    }

    override fun cancel(sessionId: String) {
        cancelled.add(sessionId)
    }
}

/** 主消息树假件（真会话化）：按会话记录 user/assistant 追加；getTimeline 回放（顺序 = 追加序）。 */
internal class FakeMessageRepository : MessageRepository {
    val bySession = mutableMapOf<String, MutableList<ChatMessage>>()
    val appendedUsers = Collections.synchronizedList(mutableListOf<ChatMessage>())
    val appendedAssistants = Collections.synchronizedList(mutableListOf<ChatMessage>())
    /** delete 真删并记录（满额撤回 user 行的断言面）；生产语义 = 删行 + 孤儿扫除口（假件不模拟后者）。 */
    val deleted = Collections.synchronizedList(mutableListOf<String>())

    fun messagesOf(sessionId: String): List<ChatMessage> = bySession[sessionId]?.toList().orEmpty()

    override suspend fun getTimeline(sessionId: String): SessionTimeline =
        SessionTimeline(messages = messagesOf(sessionId), versions = emptyMap())

    override suspend fun hasAnyMessage(sessionId: String): Boolean = !messagesOf(sessionId).isEmpty()

    override suspend fun appendUser(sessionId: String, id: String, parts: List<ChatMessagePart>, parentId: String?): ChatMessage =
        ChatMessage(id = id, role = com.mine.minechat.core.model.ChatRole.User, parts = parts, parentId = parentId)
            .also { bySession.getOrPut(sessionId) { mutableListOf() }.add(it); appendedUsers.add(it) }

    override suspend fun seedGreeting(sessionId: String, groupId: String, texts: List<String>, selectedIndex: Int, createdAt: Long): ChatMessage =
        ChatMessage(id = groupId, role = com.mine.minechat.core.model.ChatRole.Assistant, parts = texts.map { ChatMessagePart.Text(it) })
            .also { bySession.getOrPut(sessionId) { mutableListOf() }.add(it) }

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
    ): ChatMessage =
        ChatMessage(id = id, role = com.mine.minechat.core.model.ChatRole.Assistant, parts = parts, parentId = parentId, modelId = modelId, usage = usage)
            .also { bySession.getOrPut(sessionId) { mutableListOf() }.add(it); appendedAssistants.add(it) }

    override suspend fun regenerate(existingId: String, id: String, parts: List<ChatMessagePart>, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, createdAt: Long, finishedAt: Long?): ChatMessage =
        ChatMessage(id = id, role = com.mine.minechat.core.model.ChatRole.Assistant, parts = parts, modelId = modelId)

    override suspend fun insertSummary(sessionId: String, id: String, content: String, foldedFromId: String, foldedToId: String, modelId: String?): ChatMessage =
        ChatMessage(id = id, role = com.mine.minechat.core.model.ChatRole.Assistant, parts = listOf(ChatMessagePart.Text(content)), modelId = modelId)

    override suspend fun unfoldSummary(summaryId: String) = Unit
    override suspend fun versionsOf(messageId: String): List<ChatMessage> = emptyList()
    override suspend fun selectVersion(messageId: String) = Unit
    override suspend fun delete(messageId: String) {
        deleted.add(messageId)
        bySession.values.forEach { list -> list.removeAll { it.id == messageId } }
    }
    override suspend fun editMessage(messageId: String, parts: List<ChatMessagePart>): ChatMessage =
        ChatMessage(id = messageId, role = com.mine.minechat.core.model.ChatRole.User, parts = parts)
    override suspend fun resetAfter(messageId: String) = Unit
}
