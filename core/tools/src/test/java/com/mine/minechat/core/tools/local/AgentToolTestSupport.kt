package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.SelectionStore
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.SubagentSessionRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.StartupSnapshot
import com.mine.minechat.core.model.SubagentMessage
import com.mine.minechat.core.model.SubagentSession
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

/**
 * [AgentRunTool] 单测共用装具（非测试类；`AgentRunToolTest` 消费）。
 * 全部是假仓储（不碰 Android、不碰 Room），对齐 `CompressionTestSupport` 套路。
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
    private val byId = mutableMapOf<String, ChatSession>()
    fun add(s: ChatSession) { byId[s.id] = s }
    override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> =
        flowOf(byId.values.filter { it.assistantId == assistantId })
    override suspend fun getById(id: String): ChatSession? = byId[id]
    override fun observeById(id: String): Flow<ChatSession?> = MutableStateFlow(byId[id])
    override suspend fun upsert(session: ChatSession) { byId[session.id] = session }
    override suspend fun delete(id: String) { byId.remove(id) }
    override suspend fun delete(ids: List<String>) { ids.forEach { byId.remove(it) } }
    override suspend fun setPinned(id: String, pinned: Boolean) = Unit
    override suspend fun setPinned(ids: List<String>, pinned: Boolean) = Unit
    override suspend fun rename(id: String, title: String) = Unit
    override suspend fun touch(id: String) = Unit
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

/** 子代理会话仓储假件：内存 map + 消息表（T4 真会话化：run 建行、逐请求落消息、收尾更新）。 */
internal class FakeSubagentRepository : SubagentSessionRepository {
    val sessions = mutableMapOf<String, SubagentSession>()
    val messageLog = mutableMapOf<String, MutableList<SubagentMessage>>()

    override suspend fun create(session: SubagentSession) { sessions[session.id] = session }
    override suspend fun update(session: SubagentSession) { sessions[session.id] = session }
    override suspend fun getById(id: String): SubagentSession? = sessions[id]
    override fun observeByParent(parentSessionId: String): Flow<List<SubagentSession>> =
        MutableStateFlow(sessions.values.filter { it.parentSessionId == parentSessionId })
    override suspend fun appendMessages(messages: List<SubagentMessage>) {
        messages.forEach { m -> messageLog.getOrPut(m.subagentId) { mutableListOf() }.add(m) }
    }
    override suspend fun getMessages(subagentId: String): List<SubagentMessage> =
        messageLog[subagentId]?.sortedBy { it.seq }.orEmpty()
    override fun observeMessages(subagentId: String): Flow<List<SubagentMessage>> =
        MutableStateFlow(messageLog[subagentId]?.sortedBy { it.seq }.orEmpty())
    override suspend fun deleteByParent(parentSessionId: String) {
        sessions.values.filter { it.parentSessionId == parentSessionId }.forEach { sessions.remove(it.id) }
    }
    override suspend fun markRunningAsInterrupted() = Unit
    override suspend fun prune(parentSessionId: String, keep: Int) = Unit
}
