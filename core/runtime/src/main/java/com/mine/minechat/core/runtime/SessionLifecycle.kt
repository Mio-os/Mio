package com.mine.minechat.core.runtime

import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.SessionLifecycleCommands
import com.mine.minechat.core.domain.tool.TodoListStore
import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.model.MemoryScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

class SessionLifecycle(
    private val runtime: AgentRuntime,
    private val sessions: SessionRepository,
    private val messages: MessageRepository,
    private val memory: MemoryRepository,
    private val automation: AutomationRepository,
    private val todos: TodoListStore,
    private val timeline: RuntimeTimeline,
    private val stepStore: com.mine.minechat.core.agent.orchestrate.InterventionStepStore? = null,
) : SessionLifecycleCommands {
    suspend fun withStoppedAssistantSessions(ids: List<String>, delete: suspend () -> Unit) {
        val kernel = runtime.awaitReady()
        holdSessionTree(kernel, sessions, ids.toSet()) { affected ->
            delete()
            affected.forEach { id -> if (sessions.getById(id) == null) {
                kernel.forget(id)
                stepStore?.deleteSession(id)
            } }
        }
    }

    override suspend fun deleteSessions(ids: List<String>) {
        val kernel = runtime.awaitReady()
        val targets = ids.filter(String::isNotBlank).toSet()
        if (targets.isEmpty()) return
        holdSessionTree(kernel, sessions, targets) { affected ->
            val messageIds = affected.flatMap { id -> messages.getTimeline(id).messages.map { it.id } }
            sessions.delete(targets.toList())
            withContext(Dispatchers.IO) {
                affected.forEach { id ->
                    kernel.forget(id)
                    memory.deleteSessionMemory(id)
                    memory.clearRuns(MemoryScope.session(id))
                    automation.deleteByAnchor(id)
                    todos.delete(id)
                    stepStore?.deleteSession(id)
                    timeline.changed(id)
                }
                if (messageIds.isNotEmpty()) memory.deleteGlobalProgressByMessages(messageIds)
            }
        }
    }
}

internal suspend fun holdSessionTree(
    kernel: AgentKernel,
    sessions: SessionRepository,
    roots: Set<String>,
    change: suspend (Set<String>) -> Unit,
) {
    val seen = linkedSetOf<String>()
    suspend fun hold(level: Set<String>) {
        val current = level.filterTo(linkedSetOf()) { seen.add(it) }
        if (current.isEmpty()) {
            change(seen)
            return
        }
        kernel.reconfigureSessions(current) {
            val children = current.flatMap { id ->
                sessions.observeChildren(id).first() + sessions.observeMemorySessions(id).first()
            }
            hold(children.mapTo(linkedSetOf()) { it.id })
        }
    }
    hold(roots)
}
