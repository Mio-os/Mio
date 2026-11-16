package com.mine.minechat.core.tools

import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.PermissionEnvironment
import com.mine.minechat.core.domain.tool.PermissionEnvironmentSource
import com.mine.minechat.core.domain.tool.SessionPermissionStore
import com.mine.minechat.core.domain.tool.SessionPermissions
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.domain.tool.TurnIdentity
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.model.SessionPermission
import com.mine.minechat.core.model.SessionPermissionState
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

class SessionPermissionController(
    private val store: SessionPermissionStore,
    private val environments: PermissionEnvironmentSource,
    private val sessions: SessionRepository,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : SessionPermissions {
    private data class Challenge(val id: String, val environment: PermissionEnvironment, val host: String)
    private data class Session(
        val full: PermissionEnvironment? = null,
        val grantId: String? = null,
        val challenge: Challenge? = null,
        val stopping: Boolean = false,
    )
    private data class Execution(val ids: Set<String>, val job: Job)

    private val lock = Mutex()
    private val states = MutableStateFlow<Map<String, Session>>(emptyMap())
    private val executions = mutableSetOf<Execution>()
    private val watches = mutableMapOf<String, Job>()
    private val approvals = SessionApprovalQueue()

    init {
        scope.launch {
            sessions.observeMainSessions().map { rows -> rows.mapTo(hashSetOf()) { it.id } }
                .distinctUntilChanged().collect { ids ->
                lock.withLock {
                    val tracked = states.value.keys + store.planned.first() + executions.flatMap { it.ids }
                    val stillPresent = tracked.filter { it !in ids && sessions.getById(it) != null }
                    val existing = ids + stillPresent
                    tracked.filterNot { it in existing }.forEach { id ->
                        clear(id)
                        invalidate(id)
                    }
                    store.retainSessions(existing)
                }
            }
        }
    }

    override fun observe(sessionId: String) = combine(
        store.planned, states, environments.observe(sessionId),
    ) { planned, states, environment ->
        val session = states[sessionId]
        SessionPermissionState(
            mode = if (session?.full == environment) SessionPermission.FULL else baseline(sessionId, planned),
            challengeId = session?.challenge?.takeIf { it.environment == environment }?.id,
            storage = environment.storage,
            stopping = session?.stopping == true,
        )
    }

    override suspend fun requestChange(sessionId: String, mode: SessionPermission) {
        lock.withLock {
            if (sessionId.isBlank() || sessions.getById(sessionId)?.sessionType != com.mine.minechat.core.model.SessionType.MAIN) return
            val state = state(sessionId)
            if (mode == SessionPermission.FULL) {
                val host = approvals.hostToken(sessionId) ?: return
                val environment = environments.get(sessionId)
                if (environment != state.full) {
                    set(sessionId, state.copy(challenge = Challenge(UUID.randomUUID().toString(), environment, host)))
                    watch(sessionId, environment)
                }
                return
            }
            if (state.full == null && state.challenge == null && baseline(sessionId, store.planned.first()) == mode) return
            store.setPlanned(sessionId, mode == SessionPermission.PLAN)
            MineLog.w("SessionPermission", "session=$sessionId mode=$mode")
            clear(sessionId)
            invalidate(sessionId)
        }
    }

    override suspend fun confirmChange(sessionId: String, challengeId: String) {
        lock.withLock {
            val state = state(sessionId)
            val challenge = state.challenge?.takeIf { it.id == challengeId } ?: return
            if (sessions.getById(sessionId) == null || challenge.environment != environments.get(sessionId) ||
                challenge.host != approvals.hostToken(sessionId)
            ) {
                clear(sessionId)
                invalidate(sessionId)
                return
            }
            invalidate(sessionId)
            set(sessionId, state(sessionId).copy(challenge = null, full = challenge.environment, grantId = challenge.id))
            MineLog.w("SessionPermission", "session=$sessionId mode=FULL")
        }
    }

    override suspend fun cancelChange(sessionId: String, challengeId: String) {
        lock.withLock {
            if (state(sessionId).challenge?.id == challengeId) clear(sessionId)
        }
    }

    override fun attachApprovalHost(sessionId: String): AutoCloseable {
        val registration = approvals.attach(sessionId)
        val host = approvals.hostToken(sessionId)
        return AutoCloseable {
            registration.close()
            if (approvals.hostToken(sessionId) != host) scope.launch {
                lock.withLock {
                    if (state(sessionId).challenge?.host == host) clear(sessionId)
                }
            }
        }
    }
    override fun pending(sessionId: String) = approvals.pending(sessionId)
    override fun resolve(sessionId: String, requestId: String, allow: Boolean) = approvals.resolve(sessionId, requestId, allow)

    suspend fun filterOffers(identity: TurnIdentity, tools: List<ToolDefinition>): List<ToolDefinition> = lock.withLock {
        val mode = modeFor(identity.sessionId, rootFor(identity.sessionId), identity.runSource,
            identity.interactiveDelegation, identity.permissionGrantId, identity.runtimeConfig)
        val environment = environments.getForRun(identity.sessionId, identity.runtimeConfig)
        val canAsk = interactive(identity.sessionId, identity.runSource, identity.interactiveDelegation)
        tools.filter {
            when (SessionToolPolicy.decide(mode, it, environment)) {
                ToolAdmission.ALLOW -> true
                ToolAdmission.ASK -> canAsk
                ToolAdmission.DENY -> false
            }
        }
    }

    suspend fun execute(call: ToolCallContext, invoke: suspend (ToolCallContext) -> ToolResultContent): ToolResultContent =
        supervisorScope {
            if (call.tool.definition.group == com.mine.minechat.core.domain.tool.APP_CONFIG_TOOL_ID &&
                call.arguments.keys.any { it in executionConfigKeys }
            ) return@supervisorScope denied("执行能力设置只能由用户更改。")
            val root = rootFor(call.sessionId)
            val execution = lock.withLock {
                val mode = modeFor(call, root)
                val environment = environments.getForRun(call.sessionId, call.runtimeConfig)
                val target = targetSession(call)
                val targetMode = target?.let { baseline(it, store.planned.first()) }
                val decision = SessionToolPolicy.decide(mode, call.tool.definition, environment)
                val admission = if (targetMode == null) decision else maxOf(
                    decision, SessionToolPolicy.decide(targetMode, call.tool.definition, PermissionEnvironment()),
                )
                if (admission == ToolAdmission.DENY) {
                    MineLog.w("SessionPermission", "session=${call.sessionId} root=$root mode=$mode decision=DENY")
                    return@supervisorScope denied("当前会话权限禁止此操作。")
                }
                if (admission == ToolAdmission.ASK && !interactive(call)) {
                    return@supervisorScope denied("此操作需要前台会话审批。")
                }
                val grantId = state(root).grantId.takeIf { mode == SessionPermission.FULL }
                val authorized = call.copy(
                    permission = mode, permissionEnvironment = environment, rootSessionId = root,
                    permissionGrantId = grantId, interactiveDelegation = interactive(call),
                )
                val worker = async(start = CoroutineStart.LAZY) {
                    if (admission == ToolAdmission.ASK && !approvals.ask(root, authorized)) {
                        return@async denied("操作未获当前会话批准。")
                    }
                    lock.withLock {
                        if (mode != modeFor(call, root) || environment != environments.getForRun(call.sessionId, call.runtimeConfig) ||
                            (grantId != null && grantId != state(root).grantId) ||
                            (target != null && targetMode != baseline(target, store.planned.first()))
                        ) {
                            return@async denied("会话权限或工作环境已变更，请重新发起操作。")
                        }
                    }
                    currentCoroutineContext().ensureActive()
                    invoke(authorized)
                }
                Execution(setOfNotNull(call.sessionId, root, target), worker).also(executions::add) to worker
            }
            val (lease, worker) = execution
            try {
                worker.await()
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                denied("会话权限已变更，工具执行已取消。")
            } finally {
                withContext(NonCancellable) {
                    worker.join()
                    lock.withLock {
                        executions.remove(lease)
                        lease.ids.forEach { id -> set(id, state(id).copy(stopping = isStopping(id))) }
                    }
                }
            }
        }

    private suspend fun modeFor(call: ToolCallContext, root: String) = modeFor(
        call.sessionId, root, call.runSource, call.interactiveDelegation, call.permissionGrantId, call.runtimeConfig,
    )

    private suspend fun modeFor(
        sessionId: String, root: String, source: RunSource?, delegated: Boolean, grantId: String?,
        runtimeConfig: com.mine.minechat.core.model.SessionConfig?,
    ): SessionPermission {
        val planned = store.planned.first()
        val scoped = baseline(sessionId, planned)
        val base = minOf(scoped, baseline(root, planned))
        val full = state(root).full ?: return base
        if (!interactive(sessionId, source, delegated) || (sessionId != root && scoped == SessionPermission.PLAN)) return base
        if (sessionId != root && grantId != state(root).grantId) return base
        if (sessions.getById(root) == null || full != environments.get(root)) {
            clear(root)
            invalidate(root)
            return base
        }
        if ((sessionId != root || runtimeConfig != null) && full != environments.getForRun(sessionId, runtimeConfig)) return base
        return SessionPermission.FULL
    }

    private suspend fun rootFor(sessionId: String): String {
        var id = sessionId
        val visited = hashSetOf(id)
        while (id.isNotEmpty()) {
            val parent = sessions.getById(id)?.parentSessionId ?: break
            check(visited.add(parent)) { "会话父级出现循环" }
            id = parent
        }
        return id
    }

    private fun watch(sessionId: String, expected: PermissionEnvironment) {
        watches.remove(sessionId)?.cancel()
        watches[sessionId] = scope.launch {
            environments.observe(sessionId).first { it != expected }
            lock.withLock {
                val state = state(sessionId)
                if (state.full == expected || state.challenge?.environment == expected) {
                    watches.remove(sessionId)
                    set(sessionId, Session(stopping = state.stopping))
                    invalidate(sessionId)
                }
            }
        }
    }

    private fun clear(sessionId: String) {
        watches.remove(sessionId)?.cancel()
        set(sessionId, Session(stopping = state(sessionId).stopping))
    }

    private fun invalidate(sessionId: String) {
        executions.filter { sessionId in it.ids }.forEach { it.job.cancel() }
        set(sessionId, state(sessionId).copy(stopping = isStopping(sessionId)))
    }

    private fun isStopping(sessionId: String) =
        executions.any { (sessionId in it.ids) && it.job.isCancelled }

    private fun state(sessionId: String) = states.value[sessionId] ?: Session()
    private fun set(sessionId: String, state: Session) {
        states.value = if (state == Session()) states.value - sessionId else states.value + (sessionId to state)
    }

    private fun baseline(sessionId: String, planned: Set<String>) =
        if (sessionId in planned) SessionPermission.PLAN else SessionPermission.GUARDED

    private fun denied(reason: String) = ToolResultContent(reason, isError = true)

    private companion object {
        val executionConfigKeys = setOf("local_tools", "workenv_id")
    }
}
