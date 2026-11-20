package com.mine.minechat.core.memory.tool

import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.ConversationMemoryOwner
import com.mine.minechat.core.domain.session.resolveMemoryOwner
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.memory.db.MemoryDatabase
import com.mine.minechat.core.memory.store.MemoryBatch
import com.mine.minechat.core.memory.store.MemoryRepositoryImpl
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.model.ToolResultContent
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.JsonObject

class MemoryToolRuns internal constructor(
    private val sessions: SessionRepository,
    private val db: MemoryDatabase,
    private val repo: MemoryRepositoryImpl,
    private val messages: com.mine.minechat.core.domain.repository.MessageRepository,
) : com.mine.minechat.core.domain.automation.AutomationWindowEffects {
    private val active = ConcurrentHashMap<String, MemoryBatch>()

    internal fun batch(id: String, scope: MemoryScope, owner: ConversationMemoryOwner, sources: List<String>,
                       sourceTimes: Map<String, Long> = emptyMap(), evidenceSession: String = owner.sessionId.orEmpty()) =
        MemoryBatch(id, scope, sources, owner, sessions, db, repo, sourceTimes, evidenceSession)

    internal suspend fun <T> using(batch: MemoryBatch, block: suspend () -> T): T {
        check(active.putIfAbsent(batch.id, batch) == null)
        return try { block() } finally { active.remove(batch.id, batch) }
    }

    override fun applies(config: com.mine.minechat.core.model.SessionConfig) =
        com.mine.minechat.core.domain.tool.MEMORY_TOOL_ID in config.localTools

    override suspend fun excludedSources(sourceSession: String) =
        db.memoryChangeDao().forgottenSources(sourceSession).toSet()

    override suspend fun committed(executionSession: String, inputs: List<String>): Boolean =
        inputs.isNotEmpty() && db.memoryProgressDao().getConsolidatedMessageIds("AUTOMATION_RUN", executionSession).toSet().containsAll(inputs)

    override suspend fun execute(
        executionSession: String, sourceSession: String, assistantId: String,
        messages: List<com.mine.minechat.core.model.ChatMessage>,
        requireRead: Boolean, run: suspend () -> com.mine.minechat.core.domain.automation.AutomationDeliveryResult,
    ): com.mine.minechat.core.domain.automation.AutomationDeliveryResult {
        val owner = ConversationMemoryOwner(sourceSession, assistantId)
        val ids = messages.map { it.id }
        val draft = batch(executionSession, MemoryScope.session(sourceSession), owner, ids, messages.associate { it.id to it.createdAt })
        return using(draft) {
            val result = run()
            if (result.status == com.mine.minechat.core.model.AutomationRunStatus.COMPLETED) {
                draft.commit(if (draft.used || requireRead) ids else emptyList(), requireRead = requireRead || draft.used, receipt = ids)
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
                val scope = owner.sessionId?.let(MemoryScope::session) ?: MemoryScope.global()
                val source = call.userMessageId ?: call.replyId ?: return tool.invoke(arguments, call)
                val sourceAt = messages.messageVersion(source)?.createdAt ?: System.currentTimeMillis()
                val draft = batch(UUID.randomUUID().toString(), scope, owner, listOf(source), mapOf(source to sourceAt), call.sessionId)
                val result = draft.invoke(name, arguments, call)
                if (result.isError) return result
                return try {
                    draft.commit(emptyList(), requireRead = false)
                    result
                } catch (e: IllegalStateException) {
                    ToolResultContent(e.message.orEmpty(), isError = true)
                }
            }
        }
    }
}
