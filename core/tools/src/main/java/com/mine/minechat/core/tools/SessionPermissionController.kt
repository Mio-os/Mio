package com.mine.minechat.core.tools

import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.PermissionEnvironmentSource
import com.mine.minechat.core.domain.tool.SessionPermissionStore
import com.mine.minechat.core.domain.tool.SessionPermissions
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.domain.tool.TurnIdentity
import com.mine.minechat.core.domain.tool.WORKENV_TOOL_ID
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.RunAuthority
import com.mine.minechat.core.model.RunContext
import com.mine.minechat.core.domain.tool.runRoot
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
    private val questions: com.mine.minechat.core.domain.tool.QuestionBus? = null,
) : SessionPermissions, com.mine.minechat.core.domain.tool.ToolOfferPolicy {
    private data class Challenge(val id: String, val host: String)
    private data class Session(
        val grantId: String? = null,
        val challenge: Challenge? = null,
        val stopping: Boolean = false,
    )
    private data class Execution(val ids: Set<String>, val job: Job)

    private val lock = Mutex()
    private val states = MutableStateFlow<Map<String, Session>>(emptyMap())
    private val executions = mutableSetOf<Execution>()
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
                        questions?.cancelSession(id)
                        questions?.cancelOwner(id)
                    }
                    store.retainSessions(existing)
                }
            }
        }
    }

    override fun observe(sessionId: String) = combine(store.planned, states) { planned, states ->
        val session = states[sessionId]
        SessionPermissionState(
            mode = if (session?.grantId != null) SessionPermission.FULL else baseline(sessionId, planned),
            challengeId = session?.challenge?.id,
            stopping = session?.stopping == true,
        )
    }

    override suspend fun requestChange(sessionId: String, mode: SessionPermission) {
        lock.withLock {
            if (sessionId.isBlank() || sessions.getById(sessionId)?.sessionType != com.mine.minechat.core.model.SessionType.MAIN) return
            val state = state(sessionId)
            if (mode == SessionPermission.FULL) {
                val host = approvals.hostToken(sessionId) ?: return
                if (state.grantId == null && state.challenge?.host != host) {
                    set(sessionId, state.copy(challenge = Challenge(UUID.randomUUID().toString(), host)))
                }
                return
            }
            if (state.grantId == null && state.challenge == null && baseline(sessionId, store.planned.first()) == mode) return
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
            if (sessions.getById(sessionId) == null || challenge.host != approvals.hostToken(sessionId)) {
                clear(sessionId)
                invalidate(sessionId)
                return
            }
            invalidate(sessionId)
            set(sessionId, state(sessionId).copy(challenge = null, grantId = challenge.id))
            MineLog.w("SessionPermission", "session=$sessionId mode=FULL")
        }
    }

    override suspend fun cancelChange(sessionId: String, challengeId: String) {
        lock.withLock {
            if (state(sessionId).challenge?.id == challengeId) clear(sessionId)
        }
    }

    override fun hasInteractionHost(sessionId: String) = approvals.hostToken(sessionId) != null

    override fun attachApprovalHost(sessionId: String): AutoCloseable {
        val registration = approvals.attach(sessionId)
        val host = approvals.hostToken(sessionId)
        return AutoCloseable {
            registration.close()
            if (!hasInteractionHost(sessionId)) questions?.cancelOwner(sessionId)
            if (approvals.hostToken(sessionId) != host) scope.launch {
                lock.withLock {
                    if (state(sessionId).challenge?.host == host) clear(sessionId)
                }
            }
        }
    }
    override fun pending(sessionId: String) = approvals.pending(sessionId)
    override fun resolve(sessionId: String, requestId: String, allow: Boolean) = approvals.resolve(sessionId, requestId, allow)

    override suspend fun filterOffers(identity: TurnIdentity, tools: List<ToolDefinition>): List<ToolDefinition> = lock.withLock {
        val root = rootFor(identity.sessionId)
        val mode = modeFor(identity.sessionId, root, identity.context)
        val canAsk = identity.context.authority?.interactive == true && hasInteractionHost(root)
        tools.filter {
            if (it.name == "ask_user_question" && !canAsk) return@filter false
            when (SessionToolPolicy.decide(mode, it)) {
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
            if (call.name == "ask_user_question" && (call.context.authority?.interactive != true || !hasInteractionHost(root))) {
                return@supervisorScope denied("INTERACTION_UNAVAILABLE: 当前没有可用的会话交互宿主")
            }
            val execution = lock.withLock {
                val mode = modeFor(call, root)
                val target = targetSession(call)
                val targetMode = if (mode == SessionPermission.FULL) null else target?.let { baseline(it, store.planned.first()) }
                val decision = SessionToolPolicy.decide(mode, call.tool.definition)
                val admission = if (targetMode == null) decision else maxOf(
                    decision, SessionToolPolicy.decide(targetMode, call.tool.definition),
                )
                if (admission == ToolAdmission.DENY) {
                    return@supervisorScope denied("PERMISSION_DENIED: 当前会话权限禁止此操作。")
                }
                if (admission == ToolAdmission.ASK && call.context.authority?.interactive != true) {
                    return@supervisorScope denied("INTERACTION_UNAVAILABLE: 此操作需要前台会话审批。")
                }
                val grantId = state(root).grantId.takeIf { mode == SessionPermission.FULL }
                val environment = if (call.tool.definition.group == WORKENV_TOOL_ID) {
                    environments.getForRun(call.sessionId, call.runtimeConfig)
                } else null
                val authorized = call.copy(
                    permission = mode, permissionEnvironment = environment, rootSessionId = root,
                    context = call.context.copy(authority = call.context.authority?.copy(grantId = grantId)),
                )
                val worker = async(start = CoroutineStart.LAZY) {
                    if (admission == ToolAdmission.ASK && !com.mine.minechat.core.domain.session.traceInterval(
                            "approval", { if (it) "allowed" else "denied" },
                        ) { approvals.ask(root, authorized) }) {
                        return@async denied("操作未获当前会话批准。")
                    }
                    lock.withLock {
                        if (mode != modeFor(call, root) ||
                            (grantId != null && grantId != state(root).grantId) ||
                            (target != null && targetMode != null && targetMode != baseline(target, store.planned.first()))
                        ) {
                            return@async denied("会话权限已变更，请重新发起操作。")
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
        call.sessionId, root, call.context,
    )

    private suspend fun modeFor(
        sessionId: String, root: String, context: RunContext,
    ): SessionPermission {
        val authority = context.authority
        check(authority == null || authority.ownerSessionId == root) { "AUTHORITY_EXPIRED: 任务根归属已改变" }
        val planned = store.planned.first()
        val scoped = baseline(sessionId, planned)
        val base = minOf(scoped, baseline(root, planned))
        val activeGrant = state(root).grantId ?: return base
        if (authority?.interactive != true || (sessionId != root && scoped == SessionPermission.PLAN)) return base
        if (authority.role == RunAuthority.Role.DELEGATED && authority.grantId != activeGrant) return base
        return SessionPermission.FULL
    }

    private suspend fun rootFor(sessionId: String) = sessions.runRoot(sessionId)

    private fun clear(sessionId: String) {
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
