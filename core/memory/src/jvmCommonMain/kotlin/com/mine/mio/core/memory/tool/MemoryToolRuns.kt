package com.mine.mio.core.memory.tool

import com.mine.mio.core.domain.memory.MemoryExtractionPort
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.ConversationMemoryOwner
import com.mine.mio.core.domain.session.resolveMemoryOwner
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.memory.db.MemoryDatabase
import com.mine.mio.core.memory.entity.MemoryProgressEntity
import com.mine.mio.core.memory.store.MemoryBatch
import com.mine.mio.core.memory.store.MemoryRepositoryImpl
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.ToolResultContent
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.JsonObject

class MemoryToolRuns internal constructor(
    private val sessions: SessionRepository,
    private val db: MemoryDatabase,
    private val repo: MemoryRepositoryImpl,
    private val messages: com.mine.mio.core.domain.repository.MessageRepository,
) : MemoryExtractionPort {
    private val active = ConcurrentHashMap<String, MemoryBatch>()

    internal fun batch(
        id: String,
        scope: MemoryScope,
        owner: ConversationMemoryOwner,
        sources: List<String>,
        sourceTimes: Map<String, Long> = emptyMap(),
        evidenceSession: String = owner.sessionId.orEmpty(),
    ) = MemoryBatch(id, scope, sources, owner, sessions, db, repo, sourceTimes, evidenceSession)

    internal suspend fun <T> using(batch: MemoryBatch, block: suspend () -> T): T {
        check(active.putIfAbsent(batch.id, batch) == null)
        return try { block() } finally { active.remove(batch.id, batch) }
    }

    override suspend fun getCursor(sessionId: String): String? =
        db.memoryRunDao().getExtractionCursor(sessionId)

    override suspend fun setCursor(sessionId: String, messageId: String, timestamp: Long) {
        val dao = db.memoryRunDao()
        dao.clearExtractionCursor(sessionId)
        dao.insertReceipt(MemoryProgressEntity("EXTRACT_CURSOR", sessionId, messageId, timestamp))
    }

    override suspend fun clearCursor(sessionId: String) {
        db.memoryRunDao().clearExtractionCursor(sessionId)
    }

    override suspend fun forgottenSources(sessionId: String): Set<String> =
        db.memoryChangeDao().forgottenSources(sessionId).toSet()

    override suspend fun sweepExpired(cutoff: Long) {
        db.memoryRunDao().deleteExpiredWindowReceipts(cutoff)
    }

    override suspend fun <T> runBatch(
        batchId: String,
        sessionId: String,
        assistantId: String,
        messages: List<ChatMessage>,
        shouldCommit: (T) -> Boolean,
        block: suspend () -> T,
    ): T {
        val owner = sessions.resolveMemoryOwner(sessionId) ?: ConversationMemoryOwner(sessionId, null)
        val scope = owner.workspaceId?.let(MemoryScope::workspace) ?: MemoryScope.global()
        val ids = messages.map { it.id }
        val draft = batch(
            id = batchId,
            scope = scope,
            owner = owner,
            sources = ids,
            sourceTimes = messages.associate { it.id to it.createdAt },
        )
        return using(draft) {
            val result = block()
            if (shouldCommit(result) && draft.used) {
                draft.commit(requireRead = false, recordReceipt = false)
            }
            result
        }
    }

    internal fun tools(): List<Tool> = memoryFileTools(sessions, repo).map { tool ->
        object : Tool by tool {
            override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
                val name = tool.definition.name
                active[call.sessionId]?.let {
                    val result = it.invoke(name, arguments, call)
                    return if (name == "memory_read" || result.isError) result else result.copy(text = "本批已暂存。" + result.text)
                }
                if (call.runSource == RunSource.MEMORY) return ToolResultContent("整理批次已结束。", isError = true)
                if (name == "memory_read") return tool.invoke(arguments, call)
                val owner = sessions.resolveMemoryOwner(call.sessionId) ?: ConversationMemoryOwner(null, null)
                val scope = owner.workspaceId?.let(MemoryScope::workspace) ?: MemoryScope.global()
                val source = call.userMessageId ?: call.replyId ?: return tool.invoke(arguments, call)
                val sourceAt = messages.messageVersion(source)?.createdAt ?: System.currentTimeMillis()
                val draft = batch(UUID.randomUUID().toString(), scope, owner, listOf(source), mapOf(source to sourceAt), call.sessionId)
                val result = draft.invoke(name, arguments, call)
                if (result.isError) return result
                return try {
                    draft.commit(requireRead = false)
                    result
                } catch (e: IllegalStateException) {
                    ToolResultContent(e.message.orEmpty(), isError = true)
                }
            }
        }
    }
}
