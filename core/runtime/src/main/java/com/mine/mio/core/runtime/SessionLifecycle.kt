package com.mine.mio.core.runtime

import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.SessionLifecycleCommands
import com.mine.mio.core.domain.tool.TodoListStore
import com.mine.mio.core.kernel.AgentKernel
import com.mine.mio.core.session.SessionRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

class SessionLifecycle(
    private val runtime: AgentRuntime,
    private val sessions: SessionRepository,
    private val memory: MemoryRepository,
    private val automation: AutomationRepository,
    private val todos: TodoListStore,
    private val timeline: RuntimeTimeline,
    private val stepStore: com.mine.mio.core.agent.orchestrate.InterventionStepStore? = null,
    private val sessionRecorder: SessionRecorder? = null,
    private val onDeleteSession: (String) -> Unit = {},
    private val pipelineRegistry: com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry? = null,
) : SessionLifecycleCommands {
    private suspend fun notifyDeleted(id: String) = notifySessionDeleted(pipelineRegistry, id)

    suspend fun withStoppedAssistantSessions(ids: List<String>, delete: suspend () -> Unit) {
        val kernel = runtime.awaitReady()
        holdSessionTree(kernel, sessions, ids.toSet()) { affected ->
            delete()
            affected.forEach { id -> if (sessions.getById(id) == null) {
                kernel.forget(id)
                stepStore?.deleteSession(id)
                sessionRecorder?.deleteSession(id)
                onDeleteSession(id)
                notifyDeleted(id)
            } }
        }
    }

    override suspend fun deleteSessions(ids: List<String>) {
        val kernel = runtime.awaitReady()
        val targets = ids.filter(String::isNotBlank).toSet()
        if (targets.isEmpty()) return
        holdSessionTree(kernel, sessions, targets) { affected ->
            sessions.delete(targets.toList())
            withContext(Dispatchers.IO) {
                affected.forEach { id ->
                    kernel.forget(id)
                    memory.deleteSessionMemory(id)
                    automation.deleteByAnchor(id)
                    todos.delete(id)
                    stepStore?.deleteSession(id)
                    sessionRecorder?.deleteSession(id)
                    onDeleteSession(id)
                    notifyDeleted(id)
                    timeline.changed(id)
                }
            }
        }
    }
}

internal suspend fun holdSessionTree(
    kernel: AgentKernel,
    sessions: SessionRepository,
    roots: Set<String>,
    staleBindingFilter: ((String) -> String?)? = null,
    change: suspend (Set<String>) -> Unit,
) {
    val seen = linkedSetOf<String>()
    suspend fun hold(level: Set<String>) {
        val current = level.filterTo(linkedSetOf()) { seen.add(it) }
        if (current.isEmpty()) {
            change(seen)
            return
        }
        kernel.withSessionSuspended(current, staleBindingFilter) {
            val children = current.flatMap { id ->
                sessions.observeChildren(id).first()
            }
            hold(children.mapTo(linkedSetOf()) { it.id })
        }
    }
    hold(roots)
}

internal suspend fun notifySessionDeleted(
    pipelineRegistry: com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry?,
    sessionId: String,
) {
    pipelineRegistry?.sessionPipeline(sessionId)?.run(
        com.mine.mio.core.domain.lifecycle.SessionLifecycleInput(
            sessionId = sessionId,
            source = com.mine.mio.core.domain.lifecycle.SessionLifecycleSource.DELETE,
        ),
    )
    pipelineRegistry?.clearScope(com.mine.mio.core.domain.lifecycle.HookScope.Session(sessionId))
}
