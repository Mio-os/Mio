package com.mine.mio.core.domain.session

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.greeting.GreetingPreview
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.SessionConfig
import kotlinx.serialization.json.JsonObject
import com.mine.mio.core.model.session.SessionEvent
import com.mine.mio.core.model.session.SessionEventDraft
import kotlinx.coroutines.flow.Flow

// 会话领域核心接口与轻量值对象收口（同包合并历史小文件）。

interface SessionLifecycleCommands {
    suspend fun deleteSessions(ids: List<String>)
}

data class HistoryMessage(
    val id: String,
    val role: String,
    val time: Long,
    val ended: Long?,
    val preview: String,
    val input: Int?,
    val output: Int?,
    val requests: Int?,
    val modelMs: Long?,
    val toolMs: Long?,
    val firstSum: Long?,
    val firstCount: Int?,
)

fun interface HistoryMessages {
    fun observe(id: String): Flow<List<HistoryMessage>>
}

data class HistoryRun(val id: String, val time: Long, val state: String, val source: String, val reply: String?)

fun interface HistoryRuns {
    fun observe(id: String): Flow<List<HistoryRun>>
}

data class RuntimeTimelineUpdate(
    val sessionId: String,
    val replyId: String? = null,
    val parts: List<ChatMessagePart> = emptyList(),
    // 仅在 SSE 断线重连且已拉齐权威快照确认空闲时为 true；普通消息失效（如用户消息刚落库）严禁误清在飞气泡。
    val reconcileIdle: Boolean = false,
    // 落库后的权威终态消息（对齐 Responses API response.completed）：客户端收到后 0ms 原位升格，免收尾 HTTP reload。
    val committedMessage: ChatMessage? = null,
    // 同槽位版本 ID 列表（重生成/新回复直接同步切版状态，零额外查库）。
    val slotVersions: List<String>? = null,
)

interface RuntimeTimelineUpdates {
    val updates: Flow<RuntimeTimelineUpdate>
}

// 会话任务解析口：sessionId → 会话 + 可选挂载角色卡（不挂载或已删角色卡均合法，返回 assistant = null）。
interface SessionTaskResolver {
    suspend fun resolve(sessionId: String, assistantId: String? = null): SessionResolution
}

sealed class SessionResolution {
    data class Resolved(val session: ChatSession, val assistant: Assistant?) : SessionResolution() {
        val effectiveAssistant: Assistant get() = assistant ?: Assistant.NONE
        val config get() = AgentConfigResolver.forSession(session)
    }

    enum class Reason { SESSION_MISSING }
    data class Failed(val reason: Reason) : SessionResolution()
}

// 会话事件日志写口：业务侧唯一入口；实现须不抛、非阻塞、允许丢。
interface SessionLogSink {
    fun append(draft: SessionEventDraft)
    fun flush()
    fun deleteSession(sessionId: String) {}
}

// 会话事件日志读口：供重放/审计/调试读取事件流与 prompt 快照。
interface SessionLogSource {
    fun read(sessionId: String): List<SessionEvent>
    fun observe(sessionId: String): Flow<List<IndexedSessionEvent>>
    fun pageBefore(sessionId: String, before: IndexedSessionEvent?, limit: Int): List<IndexedSessionEvent>
    fun detail(sessionId: String, entry: IndexedSessionEvent): SessionEvent?
    fun promptSnapshot(hash: String): String?
}

/** 摘要用于列表与归并；原始载荷按文件位置读取。 */
data class IndexedSessionEvent(val event: SessionEvent, val segment: Int, val offset: Long, val bytes: Int)

// 工具执行时的会话事实：助手身份 + 会话 config 快照；缺快照回退全局/会话默认。
data class SessionRuntime(
    val assistant: Assistant,
    val config: SessionConfig,
)

suspend fun resolveSessionRuntime(
    sessionId: String?,
    selection: ChatSelection,
    sessionRepo: SessionRepository,
    assistantRepo: AssistantRepository,
    runtimeConfig: SessionConfig? = null,
): SessionRuntime? {
    val session = sessionId?.takeIf { it.isNotBlank() }?.let { sessionRepo.getById(it) }
    if (runtimeConfig != null && session == null) return null
    val assistantId = session?.assistantId?.takeIf { it.isNotBlank() } ?: selection.currentAssistantId.value
    val assistant = assistantId.takeIf { it.isNotBlank() }?.let { assistantRepo.getById(it) }
    if (session == null && assistant == null) return null
    return SessionRuntime(
        assistant = assistant ?: Assistant.NONE,
        config = runtimeConfig ?: AgentConfigResolver.sessionSnapshot(session?.config),
    )
}

data class NewChat(
    val assistantId: String = "",
    val modelId: String = "",
    val workspace: SessionConfig? = null,
    val workspaceId: String? = null,
    val draftConfig: JsonObject? = null,
    val permissionMode: com.mine.mio.core.model.SessionPermission? = null,
)

data class SendChat(
    val sessionId: String?,
    val newChat: NewChat,
    val parts: List<ChatMessagePart>,
    val requestId: String,
    val greeting: GreetingPreview? = null,
) {
    val messageId: String get() = "user_$requestId"
}

sealed interface SendChatResult {
    data class Accepted(val sessionId: String, val runId: String, val queued: Boolean) : SendChatResult
    data class Rejected(val message: String) : SendChatResult
}

interface SessionSendCommands {
    suspend fun create(input: NewChat): ChatSession
    suspend fun send(input: SendChat): SendChatResult
}
