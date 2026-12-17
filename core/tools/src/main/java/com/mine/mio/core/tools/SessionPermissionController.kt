package com.mine.mio.core.tools

import com.mine.mio.core.domain.observability.FlowTelemetryHub
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.tool.PermissionEnvironmentSource
import com.mine.mio.core.domain.tool.SessionPermissionStore
import com.mine.mio.core.domain.tool.SessionPermissions
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.domain.tool.WORKENV_TOOL_ID
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.RunAuthority
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.domain.tool.runRoot
import com.mine.mio.core.model.SessionPermission
import com.mine.mio.core.model.SessionPermissionRecords
import com.mine.mio.core.model.SessionPermissionState
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.observability.FlowModules
import com.mine.mio.core.model.observability.FlowPhase
import com.mine.mio.core.model.observability.FlowPorts
import com.mine.mio.core.model.observability.classifyToolPort
import com.mine.mio.core.model.log.MineLog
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
    private val questions: com.mine.mio.core.domain.tool.QuestionBus? = null,
    private val hooks: com.mine.mio.core.domain.tool.AgentHookBus = com.mine.mio.core.domain.tool.AgentHookBus.EMPTY,
    private val policyRegistry: ToolPolicyRegistry = SessionToolPolicy.defaultRegistry,
    private val flowHub: FlowTelemetryHub = FlowTelemetryHub.shared,
) : SessionPermissions, com.mine.mio.core.domain.tool.ToolOfferPolicy {
    private data class Challenge(val id: String, val host: String)
    private data class Session(
        val challenge: Challenge? = null,
        val stopping: Boolean = false,
    )
    private data class Execution(val ids: Set<String>, val job: Job)
    private data class AdmittedCall(
        val call: ToolCallContext,
        val authorized: ToolCallContext,
        val root: String,
        val mode: SessionPermission,
        val grantId: String?,
        val target: String?,
        val targetMode: SessionPermission?,
        val eval: PolicyEvaluation,
        val admission: ToolAdmission,
    )
    private sealed interface AdmissionOutcome {
        data class Denied(val result: ToolResultContent) : AdmissionOutcome
        data class Ready(val request: AdmittedCall) : AdmissionOutcome
    }

    private val lock = Mutex()
    private val states = MutableStateFlow<Map<String, Session>>(emptyMap())
    private val executions = mutableSetOf<Execution>()
    private val approvals = SessionApprovalQueue()
    // 进程内会话级已记忆命令前缀（按根会话 ID 存储，降档/删除/工作区换绑自动清空，不落盘）
    private val rememberedPrefixes = mutableMapOf<String, Set<String>>()
    private val rememberedBindings = mutableMapOf<String, String>()

    init {
        scope.launch {
            sessions.observeMainSessions().map { rows -> rows.mapTo(hashSetOf()) { it.id } }
                .distinctUntilChanged().collect { ids ->
                lock.withLock {
                    val records = store.records.first()
                    val tracked = states.value.keys + records.planned + records.fullGrants.keys + executions.flatMap { it.ids }
                    val stillPresent = tracked.filter { it !in ids && sessions.getById(it) != null }
                    val existing = ids + stillPresent
                    tracked.filterNot { it in existing }.forEach { id ->
                        clear(id)
                        clearRemembered(id)
                        invalidate(id)
                        questions?.cancelSession(id)
                        questions?.cancelOwner(id)
                    }
                    store.retainSessions(existing)
                }
            }
        }
    }

    override fun observe(sessionId: String) = combine(store.records, states) { records, states ->
        val session = states[sessionId]
        SessionPermissionState(
            mode = if (sessionId in records.fullGrants) SessionPermission.FULL else baseline(sessionId, records.planned),
            challengeId = session?.challenge?.id,
            stopping = session?.stopping == true,
        )
    }

    override suspend fun requestChange(sessionId: String, mode: SessionPermission) {
        lock.withLock {
            if (sessionId.isBlank() || sessions.getById(sessionId)?.sessionType != com.mine.mio.core.model.SessionType.MAIN) return
            val state = state(sessionId)
            val records = store.records.first()
            if (mode == SessionPermission.FULL) {
                val host = approvals.hostToken(sessionId) ?: return
                if (sessionId !in records.fullGrants && state.challenge?.host != host) {
                    set(sessionId, state.copy(challenge = Challenge(UUID.randomUUID().toString(), host)))
                }
                return
            }
            if (sessionId !in records.fullGrants && state.challenge == null && baseline(sessionId, records.planned) == mode) return
            store.setPlanned(sessionId, mode == SessionPermission.PLAN)
            MineLog.w("SessionPermission", "session=$sessionId mode=$mode")
            clear(sessionId)
            clearRemembered(sessionId)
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
            store.setFull(sessionId, challenge.id)
            set(sessionId, state(sessionId).copy(challenge = null))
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
    override fun resolve(sessionId: String, requestId: String, allow: Boolean, rememberPattern: String?) =
        approvals.resolve(sessionId, requestId, allow, rememberPattern)

    override suspend fun filterOffers(identity: TurnIdentity, tools: List<ToolDefinition>): List<ToolDefinition> = lock.withLock {
        val root = rootFor(identity.sessionId)
        val mode = modeFor(identity.sessionId, root, identity.context, store.records.first(), identity.maxPermissionMode)
        val canAsk = identity.context.authority?.interactive == true && hasInteractionHost(root)
        tools.filter {
            if (it.requiresInteractionHost && !canAsk) return@filter false
            SessionToolPolicy.canOffer(mode, it, canAsk, policyRegistry)
        }
    }

    suspend fun execute(call: ToolCallContext, invoke: suspend (ToolCallContext) -> ToolResultContent): ToolResultContent =
        supervisorScope {
            precheckCall(call)?.let { return@supervisorScope it }
            val root = rootFor(call.sessionId)
            if (call.tool.definition.requiresInteractionHost && !canInteractWithHost(call, root)) {
                return@supervisorScope denied("INTERACTION_UNAVAILABLE: 当前没有可用的会话交互宿主")
            }
            val (lease, worker) = lock.withLock {
                when (val outcome = evaluateAdmissionLocked(call, root)) {
                    is AdmissionOutcome.Denied -> return@supervisorScope outcome.result
                    is AdmissionOutcome.Ready -> {
                        val req = outcome.request
                        val job = async(start = CoroutineStart.LAZY) { runAdmittedCall(req, invoke) }
                        Execution(setOfNotNull(call.sessionId, root, req.target), job).also(executions::add) to job
                    }
                }
            }
            awaitAndReleaseExecution(lease, worker)
        }

    private fun precheckCall(call: ToolCallContext): ToolResultContent? =
        if (call.tool.definition.group == com.mine.mio.core.domain.tool.APP_CONFIG_TOOL_ID &&
            call.arguments.keys.any { it in executionConfigKeys }
        ) {
            denied("执行能力设置只能由用户更改。")
        } else {
            null
        }

    private fun canInteractWithHost(call: ToolCallContext, root: String): Boolean =
        call.context.authority?.interactive == true && hasInteractionHost(root)

    private suspend fun evaluateAdmissionLocked(call: ToolCallContext, root: String): AdmissionOutcome {
        val records = store.records.first()
        val mode = modeFor(call, root, records)
        val target = targetSession(call, policyRegistry)
        val targetMode = if (mode == SessionPermission.FULL) null else target?.let { baseline(it, records.planned) }
        val environment = if (call.tool.definition.group == WORKENV_TOOL_ID) {
            environments.getForRun(call.sessionId, call.runtimeConfig)
        } else {
            null
        }
        syncRememberedBindingLocked(root, environment?.bindingId)
        val prefixes = if (call.context.authority?.interactive == true) rememberedPrefixes[root].orEmpty() else emptySet()
        val eval = SessionToolPolicy.evaluate(mode, call.tool.definition, call.arguments, prefixes, policyRegistry)
        val admission = if (targetMode == null) {
            eval.admission
        } else {
            maxOf(eval.admission, SessionToolPolicy.decide(targetMode, call.tool.definition, policyRegistry))
        }
        if (admission == ToolAdmission.DENY) {
            emitPermissionDeniedFlow(call)
            return AdmissionOutcome.Denied(denied("PERMISSION_DENIED: 当前会话权限禁止此操作。"))
        }
        val grantId = records.fullGrants[root].takeIf { mode == SessionPermission.FULL }
        val authorized = call.copy(
            permission = mode,
            permissionEnvironment = environment,
            rootSessionId = root,
            context = call.context.copy(authority = call.context.authority?.copy(grantId = grantId)),
        )
        return AdmissionOutcome.Ready(
            AdmittedCall(call, authorized, root, mode, grantId, target, targetMode, eval, admission),
        )
    }

    // 工作区换绑（bindingId 变化）时清空该根会话已记忆的命令前缀，防止跨工作区沿用旧放行
    private fun syncRememberedBindingLocked(root: String, currentBinding: String?) {
        if (currentBinding == null) return
        val prevBinding = rememberedBindings[root]
        if (prevBinding != null && prevBinding != currentBinding) {
            rememberedPrefixes.remove(root)
        }
        rememberedBindings[root] = currentBinding
    }

    private fun emitPermissionDeniedFlow(call: ToolCallContext) {
        flowHub.emitInstant(
            from = FlowModules.TOOLS,
            to = FlowModules.GUARD,
            label = "权限策略拒绝 · ${call.name}",
            phase = FlowPhase.DENY,
            sessionId = call.sessionId,
            parentSessionId = call.rootSessionId,
            runId = call.runId ?: call.replyId,
            fromPort = classifyToolPort(call.name),
            toPort = FlowPorts.GUARD_PERMISSION,
            subTarget = "permission",
        )
    }

    private suspend fun runAdmittedCall(
        admitted: AdmittedCall,
        invoke: suspend (ToolCallContext) -> ToolResultContent,
    ): ToolResultContent {
        if (admitted.admission == ToolAdmission.ASK) {
            obtainApprovalIfNeeded(admitted)?.let { return it }
        }
        if (!isPermissionStillValid(admitted)) {
            return denied("会话权限已变更，请重新发起操作。")
        }
        currentCoroutineContext().ensureActive()
        return invoke(admitted.authorized)
    }

    private suspend fun obtainApprovalIfNeeded(admitted: AdmittedCall): ToolResultContent? {
        val hookDecision = hooks.evaluatePermissionRequest(
            com.mine.mio.core.domain.tool.PermissionRequestContext(
                call = admitted.authorized,
                mode = admitted.mode,
                riskWarning = admitted.eval.riskWarning,
            ),
        )
        return when (hookDecision) {
            is com.mine.mio.core.domain.tool.PermissionHookDecision.Deny ->
                denied("PERMISSION_DENIED: ${hookDecision.reason}")
            com.mine.mio.core.domain.tool.PermissionHookDecision.Allow -> null
            com.mine.mio.core.domain.tool.PermissionHookDecision.Pass -> requestInteractiveApproval(admitted)
        }
    }

    private suspend fun requestInteractiveApproval(admitted: AdmittedCall): ToolResultContent? {
        if (admitted.call.context.authority?.interactive != true) {
            return denied("INTERACTION_UNAVAILABLE: 此操作需要前台会话审批。")
        }
        val answer = askApprovalWithTelemetry(admitted)
        if (!answer.allow) {
            return denied("操作未获当前会话批准。")
        }
        answer.rememberPattern?.let { recordRememberedPrefix(admitted.call, admitted.root, it) }
        return null
    }

    private suspend fun askApprovalWithTelemetry(admitted: AdmittedCall): ApprovalAnswer {
        val call = admitted.call
        val approvalFlow = flowHub.begin(
            from = FlowModules.TOOLS,
            to = FlowModules.GUARD,
            label = "审批 ${call.name}",
            sessionId = call.sessionId,
            parentSessionId = call.rootSessionId,
            runId = call.runId ?: call.replyId,
            fromPort = classifyToolPort(call.name),
            toPort = FlowPorts.GUARD_APPROVAL,
            subTarget = "approval",
        )
        approvalFlow.markWaiting("等待用户审批 · ${call.name}")
        return try {
            com.mine.mio.core.domain.session.traceInterval(
                "approval",
                { if (it.allow) "allowed" else "denied" },
            ) {
                approvals.ask(admitted.root, admitted.authorized, admitted.eval.rememberOption, admitted.eval.riskWarning)
            }.also { res ->
                approvalFlow.finish(
                    phase = if (res.allow) FlowPhase.OK else FlowPhase.DENY,
                    label = if (res.allow) "已批准 · ${call.name}" else "用户拒绝 · ${call.name}",
                )
            }
        } finally {
            approvalFlow.close()
        }
    }

    private suspend fun recordRememberedPrefix(call: ToolCallContext, root: String, pattern: String) {
        lock.withLock {
            val current = store.records.first()
            if (modeFor(call, root, current) == SessionPermission.GUARDED) {
                rememberedPrefixes[root] = rememberedPrefixes[root].orEmpty() + pattern
            }
        }
    }

    private suspend fun isPermissionStillValid(admitted: AdmittedCall): Boolean = lock.withLock {
        val current = store.records.first()
        val sameMode = admitted.mode == modeFor(admitted.call, admitted.root, current)
        val sameGrant = admitted.grantId == null || admitted.grantId == current.fullGrants[admitted.root]
        val sameTarget = admitted.target == null || admitted.targetMode == null ||
            admitted.targetMode == baseline(admitted.target, current.planned)
        sameMode && sameGrant && sameTarget
    }

    private suspend fun awaitAndReleaseExecution(
        lease: Execution,
        worker: kotlinx.coroutines.Deferred<ToolResultContent>,
    ): ToolResultContent = try {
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

    private fun modeFor(call: ToolCallContext, root: String, records: SessionPermissionRecords) = modeFor(
        call.sessionId, root, call.context, records, call.maxPermissionMode,
    )

    private fun modeFor(
        sessionId: String,
        root: String,
        context: RunContext,
        records: SessionPermissionRecords,
        maxMode: SessionPermission? = null,
    ): SessionPermission {
        val authority = context.authority
        check(authority == null || authority.ownerSessionId == root) { "AUTHORITY_EXPIRED: 任务根归属已改变" }
        val scoped = baseline(sessionId, records.planned)
        val base = minOf(scoped, baseline(root, records.planned))
        val activeGrant = records.fullGrants[root] ?: return base.narrowWith(maxMode)
        if (authority?.interactive != true || (sessionId != root && scoped == SessionPermission.PLAN)) return base.narrowWith(maxMode)
        if (authority.role == RunAuthority.Role.DELEGATED && authority.grantId != activeGrant) return base.narrowWith(maxMode)
        return SessionPermission.FULL.narrowWith(maxMode)
    }

    private suspend fun rootFor(sessionId: String) = sessions.runRoot(sessionId)

    private fun clear(sessionId: String) {
        set(sessionId, Session(stopping = state(sessionId).stopping))
    }

    private fun clearRemembered(sessionId: String) {
        rememberedPrefixes.remove(sessionId)
        rememberedBindings.remove(sessionId)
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
