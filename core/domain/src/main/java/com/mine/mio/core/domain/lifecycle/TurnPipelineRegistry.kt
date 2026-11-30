package com.mine.mio.core.domain.lifecycle

import com.mine.mio.core.domain.prompt.pipeline.PromptContributor
import com.mine.mio.core.domain.tool.AgentHook
import com.mine.mio.core.domain.tool.AgentHookBus
import com.mine.mio.core.model.ChatMessagePart
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

// 落库前回复内容过滤器（如角色扮演场景记录校验/过滤）；内核不硬编码具体业务规则。
fun interface PersistencePartsFilter {
    fun filter(parts: List<ChatMessagePart>, completed: Boolean): List<ChatMessagePart>
}

// 动态注册句柄：调用 unregister() 即可热拔除对应钩子，不影响其他运行中会话。
fun interface HookRegistration {
    fun unregister()
}

// 进程级可插拔调度注册表：统一管理轮次级（Turn）、流程级（Flow）、步/工具级（Step/Tool）、会话级（Session）四类插入点。
// 支持 Global / Assistant / Session / Run 四级作用域隔离与按作用域批量回收，内核和执行器不再写死具体业务。
class TurnPipelineRegistry {
    private val seq = AtomicLong(0L)
    private val turnEntries = CopyOnWriteArrayList<Entry<TurnLifecycleHook>>()
    private val flowEntries = CopyOnWriteArrayList<Entry<FlowLifecycleHook>>()
    private val stepEntries = CopyOnWriteArrayList<Entry<AgentHook>>()
    private val sessionEntries = CopyOnWriteArrayList<Entry<SessionLifecycleHook>>()
    private val persistenceFilters = CopyOnWriteArrayList<Entry<PersistencePartsFilter>>()
    private val promptEntries = CopyOnWriteArrayList<Entry<PromptContributor>>()
    private val pendingSessionContexts = ConcurrentHashMap<String, List<String>>()

    private data class Entry<T>(
        val token: Long,
        val id: String,
        val priority: Int,
        val scope: HookScope,
        val hook: T,
    )

    fun registerTurnHook(hook: TurnLifecycleHook, scope: HookScope = HookScope.Global): HookRegistration {
        val entry = Entry(seq.incrementAndGet(), hook.id, hook.priority, scope, hook)
        turnEntries.removeIf { it.id == hook.id && it.scope == scope }
        turnEntries.add(entry)
        return HookRegistration { turnEntries.remove(entry) }
    }

    fun registerFlowHook(hook: FlowLifecycleHook, scope: HookScope = HookScope.Global): HookRegistration {
        val entry = Entry(seq.incrementAndGet(), hook.id, hook.priority, scope, hook)
        flowEntries.removeIf { it.id == hook.id && it.scope == scope }
        flowEntries.add(entry)
        return HookRegistration { flowEntries.remove(entry) }
    }

    fun registerStepHook(
        id: String,
        hook: AgentHook,
        priority: Int = 100,
        scope: HookScope = HookScope.Global,
    ): HookRegistration {
        val entry = Entry(seq.incrementAndGet(), id, priority, scope, hook)
        stepEntries.removeIf { it.id == id && it.scope == scope }
        stepEntries.add(entry)
        return HookRegistration { stepEntries.remove(entry) }
    }

    fun registerSessionHook(hook: SessionLifecycleHook, scope: HookScope = HookScope.Global): HookRegistration {
        val entry = Entry(seq.incrementAndGet(), hook.id, hook.priority, scope, hook)
        sessionEntries.removeIf { it.id == hook.id && it.scope == scope }
        sessionEntries.add(entry)
        return HookRegistration { sessionEntries.remove(entry) }
    }

    fun registerPersistencePartsFilter(
        id: String,
        filter: PersistencePartsFilter,
        priority: Int = 100,
        scope: HookScope = HookScope.Global,
    ): HookRegistration {
        val entry = Entry(seq.incrementAndGet(), id, priority, scope, filter)
        persistenceFilters.removeIf { it.id == id && it.scope == scope }
        persistenceFilters.add(entry)
        return HookRegistration { persistenceFilters.remove(entry) }
    }

    fun preparePartsForPersistence(
        parts: List<ChatMessagePart>,
        completed: Boolean,
        sessionId: String? = null,
        assistantId: String? = null,
        runId: String? = null,
    ): List<ChatMessagePart> = persistenceFilters.asSequence()
        .filter { it.scope.matches(sessionId, assistantId, runId) }
        .sortedWith(compareBy<Entry<PersistencePartsFilter>> { it.priority }.thenBy { it.token })
        .fold(parts) { acc, entry -> entry.hook.filter(acc, completed) }

    fun registerPromptContributor(
        contributor: PromptContributor,
        scope: HookScope = HookScope.Global,
    ): HookRegistration {
        val entry = Entry(seq.incrementAndGet(), contributor.id, contributor.priority, scope, contributor)
        promptEntries.removeIf { it.id == contributor.id && it.scope == scope }
        promptEntries.add(entry)
        return HookRegistration { promptEntries.remove(entry) }
    }

    fun hasPromptContributor(id: String): Boolean = promptEntries.any { it.id == id }

    fun promptContributors(
        sessionId: String? = null,
        assistantId: String? = null,
        runId: String? = null,
    ): List<PromptContributor> = promptEntries.asSequence()
        .filter { it.scope.matches(sessionId, assistantId, runId) }
        .sortedWith(compareBy<Entry<PromptContributor>> { it.priority }.thenBy { it.token })
        .map { it.hook }
        .toList()

    fun hasTurnHook(id: String): Boolean = turnEntries.any { it.id == id }

    fun hasStepHook(id: String): Boolean = stepEntries.any { it.id == id }

    // 按作用域批量卸载全部钩子、过滤器与提示词贡献者（如 Run 结束或 Session 删除时自动回收）。
    fun clearScope(scope: HookScope) {
        if (scope == HookScope.Global) return
        if (scope is HookScope.Session) pendingSessionContexts.remove(scope.sessionId)
        turnEntries.removeIf { it.scope == scope }
        flowEntries.removeIf { it.scope == scope }
        stepEntries.removeIf { it.scope == scope }
        sessionEntries.removeIf { it.scope == scope }
        persistenceFilters.removeIf { it.scope == scope }
        promptEntries.removeIf { it.scope == scope }
    }

    // 暂存会话启动期（STARTUP）钩子返回的上下文片段，供该会话首轮生成消费并自动清空。
    fun stashPendingSessionContexts(sessionId: String, contexts: List<String>) {
        val cleaned = contexts.map(String::trim).filter(String::isNotEmpty)
        if (sessionId.isBlank() || cleaned.isEmpty()) return
        pendingSessionContexts.compute(sessionId) { _, prev ->
            ((prev.orEmpty()) + cleaned).distinct()
        }
    }

    fun consumePendingSessionContexts(sessionId: String): List<String> =
        if (sessionId.isBlank()) emptyList() else pendingSessionContexts.remove(sessionId).orEmpty()

    fun turnHooks(sessionId: String? = null, assistantId: String? = null, runId: String? = null): List<TurnLifecycleHook> =
        turnEntries.asSequence()
            .filter { it.scope.matches(sessionId, assistantId, runId) }
            .sortedWith(compareBy<Entry<TurnLifecycleHook>> { it.priority }.thenBy { it.token })
            .map { it.hook }
            .toList()

    fun flowHooks(sessionId: String? = null, runId: String? = null): List<FlowLifecycleHook> =
        flowEntries.asSequence()
            .filter { it.scope.matches(sessionId = sessionId, runId = runId) }
            .sortedWith(compareBy<Entry<FlowLifecycleHook>> { it.priority }.thenBy { it.token })
            .map { it.hook }
            .toList()

    fun stepHooks(sessionId: String? = null, assistantId: String? = null, runId: String? = null): List<AgentHook> =
        stepEntries.asSequence()
            .filter { it.scope.matches(sessionId, assistantId, runId) }
            .sortedWith(compareBy<Entry<AgentHook>> { it.priority }.thenBy { it.token })
            .map { it.hook }
            .toList()

    fun sessionHooks(sessionId: String? = null, assistantId: String? = null): List<SessionLifecycleHook> =
        sessionEntries.asSequence()
            .filter { it.scope.matches(sessionId = sessionId, assistantId = assistantId) }
            .sortedWith(compareBy<Entry<SessionLifecycleHook>> { it.priority }.thenBy { it.token })
            .map { it.hook }
            .toList()

    fun turnPipeline(
        sessionId: String? = null,
        assistantId: String? = null,
        runId: String? = null,
        onRecord: (HookExecutionRecord) -> Unit = {},
    ): TurnLifecyclePipeline = TurnLifecyclePipeline(turnHooks(sessionId, assistantId, runId), onRecord)

    fun flowPipeline(
        sessionId: String? = null,
        runId: String? = null,
        onRecord: (HookExecutionRecord) -> Unit = {},
    ): FlowLifecyclePipeline = FlowLifecyclePipeline(flowHooks(sessionId, runId), onRecord)

    fun sessionPipeline(
        sessionId: String,
        assistantId: String? = null,
        onRecord: (HookExecutionRecord) -> Unit = {},
    ): SessionLifecyclePipeline = SessionLifecyclePipeline(sessionHooks(sessionId, assistantId), onRecord)

    // 为单次运行构造作用域限定的步/工具级总线：同时命中 Global / Assistant / Session / Run 钩子。
    fun stepHookBusFor(sessionId: String? = null, assistantId: String? = null, runId: String? = null): AgentHookBus =
        AgentHookBus.scopedDynamic { callSessionId ->
            stepHooks(callSessionId ?: sessionId, assistantId, runId)
        }

    // 进程级动态步/工具级钩子总线：按调用携带的 sessionId / assistantId / runId 解析四级作用域，热插拔立即生效。
    val stepHookBus: AgentHookBus = AgentHookBus.scopedDynamicFull { sid, aid, rid ->
        stepHooks(sessionId = sid, assistantId = aid, runId = rid)
    }
}
