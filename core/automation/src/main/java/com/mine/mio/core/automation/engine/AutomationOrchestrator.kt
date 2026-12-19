package com.mine.mio.core.automation.engine

import com.mine.mio.core.domain.automation.AutomationDeliveryClaim
import com.mine.mio.core.domain.automation.AutomationDeliveryLedger
import com.mine.mio.core.domain.automation.AutomationTurnPort
import com.mine.mio.core.domain.automation.ManualAutomation
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.SessionForkRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.SessionTurnResult
import com.mine.mio.core.model.AutomationEvent
import com.mine.mio.core.model.AutomationPosition
import com.mine.mio.core.model.AutomationRun
import com.mine.mio.core.model.AutomationRunStatus
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.AutomationTrigger
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ExecutionKind
import com.mine.mio.core.model.MessageSource
import com.mine.mio.core.model.SessionType
import com.mine.mio.core.model.appliesTo
import com.mine.mio.core.model.inheritsSessionWakeConfig
import com.mine.mio.core.model.isSupportedSetup
import com.mine.mio.core.model.log.MineLog
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

enum class TriggerSource { TIME, ROUNDS }

// 时间与轮次共用派发。执行类型决定投递方式，显式动作决定配方。
class AutomationOrchestrator(
    private val taskRepo: AutomationRepository,
    private val childEngine: AutomationChildEngine,
    eventBus: AutomationEventBus,
    private val deliverBus: AutomationDeliverBus,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    forks: SessionForkRepository,
    private val messageRepo: MessageRepository,
    private val presets: PresetRepository? = null,
    deliveryLedger: AutomationDeliveryLedger,
    turns: Lazy<AutomationTurnPort>,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : ManualAutomation {
    private val delivery = AutomationRunDelivery(sessionRepo, deliveryLedger, turns, scope)

    private val configured = ConfiguredAutomationDispatch(sessionRepo, assistantRepo, messageRepo, presets,
        taskRepo, forks, deliveryLedger, turns, deliverBus)
    suspend fun reconcileDeliveries() = delivery.reconcile(configured::recover)

    override suspend fun start(taskId: String, sessionId: String): String {
        val child = CompletableDeferred<String>()
        val job = scope.async {
            val task = requireNotNull(taskRepo.getById(taskId)) { "任务已删除" }
            check(task.recipe != null && task.isSupportedSetup()) { "请检查任务配置" }
            val trigger = AutomationDeliveryClaim.Manual(UUID.randomUUID().toString())
            configured.dispatch(task, sessionId, null, trigger, onChild = { child.complete(it) })
        }
        job.invokeOnCompletion { failure ->
            if (!child.isCompleted) child.completeExceptionally(failure ?: IllegalStateException("任务配置已变更，请重试"))
        }
        return child.await()
    }

    init {
        // 订阅全部事件：命中哪些任务每次现查 DB（任务增删改不必重订）
        eventBus.subscribeAll { event, payload -> onEvent(event, payload) }
    }

    // 事件入口（v2 只剩 turn_finished 一条在用——Rounds 触发器的评估信号）
    fun onEvent(event: String, payload: String?) {
        scope.launch {
            when (event) {
                AutomationEvent.TURN_FINISHED -> evaluateRounds(payload)
                AutomationEvent.TURN_COMMITTED -> {
                    val ids = Json.decodeFromString<List<String>>(requireNotNull(payload))
                    evaluateRounds(ids[0], ids[1])
                }
            }
        }
    }

    // Rounds 评估：turn_finished（带会话）→ 现查启用中含 Rounds 的任务 → 范围过滤 → 阈值判定 → 派发。
    // payload 是达到轮次阈值的来源会话。
    private suspend fun evaluateRounds(sessionId: String?, replyId: String? = null) {
        if (sessionId.isNullOrBlank()) return
        val session = sessionRepo.getById(sessionId) ?: return
        val tasks = taskRepo.tasks.first()
            .filter { task -> task.enabled && task.action.usesSchedule && task.triggers.any { it is AutomationTrigger.Rounds } }
        var ordinaryTurns: List<Long>? = null
        for (task in tasks) {
            if (!task.appliesTo(sessionId, session.assistantId) || task.runsInsideReply()) continue
            val threshold = task.roundThreshold() ?: continue
            if (task.execution == ExecutionKind.SESSION_WAKE) continue
            if (task.recipe != null) {
                if (session.sessionType == SessionType.MAIN) configured.dispatch(task, sessionId, threshold, null, replyId)
                continue
            }
            val reached = if (session.sessionType == SessionType.MAIN ||
                (session.sessionType == SessionType.SUBAGENT && task.anchorType == "SESSION")
            ) {
                val turns = ordinaryTurns ?: completedHumanTurns(sessionId).also { ordinaryTurns = it }
                taskRepo.claimRounds(task, sessionId, turns, threshold)
            } else {
                false
            }
            if (reached) dispatch(task, source = TriggerSource.ROUNDS, payload = sessionId)
        }
    }

    private suspend fun completedHumanTurns(sessionId: String): List<Long> {
        val messages = messageRepo.getTimeline(sessionId).messages
        val completedUsers = hashSetOf<String>()
        var pendingUser: ChatMessage? = null
        for (m in messages) {
            when (m.role) {
                ChatRole.User -> pendingUser = m.takeIf { it.source == MessageSource.USER }
                ChatRole.Assistant -> if (m.finishedAt != null) pendingUser?.let { completedUsers += it.id }
            }
        }
        return messages.asSequence()
            .filter { it.role == ChatRole.User && it.source == MessageSource.USER && it.id in completedUsers }
            .map { it.createdAt }
            .sorted()
            .toList()
    }

    // 冷启补评：全部主会话逐会话走同一评估（对齐时间触发器的补跑语义）
    fun evaluateRoundsColdStart() {
        scope.launch {
            runSuspendCatching {
                val scopedIds = taskRepo.tasks.first().asSequence()
                    .filter { it.enabled && it.anchorType == "SESSION" && it.triggers.any { trigger -> trigger is AutomationTrigger.Rounds } }
                    .map { it.anchorId }
                (sessionRepo.mainSessionIds().asSequence() + scopedIds).distinct().forEach { evaluateRounds(it) }
            }.onFailure { MineLog.w("AutomationOrchestrator", "冷启补评轮次自动化失败", it) }
        }
    }

    internal fun runScheduled(task: AutomationTask) {
        scope.launch {
            val current = taskRepo.getById(task.id)?.takeIf { it.updatedAt == task.updatedAt } ?: return@launch
            dispatch(current, source = TriggerSource.TIME, payload = null)
        }
    }

    internal suspend fun runScheduledDelivery(task: AutomationTask, nextFireAt: Long?, firedAt: Long) =
        dispatch(task, TriggerSource.TIME, null, AutomationDeliveryClaim.Scheduled(nextFireAt, firedAt))

    // 配置模板共用子会话派发入口。
    private suspend fun dispatch(
        task: AutomationTask, source: TriggerSource, payload: String?, claim: AutomationDeliveryClaim? = null,
    ) {
        if (task.recipe != null) {
            if (source == TriggerSource.TIME && claim is AutomationDeliveryClaim.Scheduled) configured.dispatch(task, null, null, claim)
            return
        }
        if (!task.enabled || !task.action.usesSchedule || !task.isSupportedSetup() ||
            task.execution == ExecutionKind.INJECT) return
        val inheritsSessionConfig = task.inheritsSessionWakeConfig()
        val unavailable = when {
            !task.scopeAvailable -> "目标会话已不存在，请重新选择。"
            !inheritsSessionConfig && presets != null && (task.presetId.isBlank() || presets.getById(task.presetId) == null) ->
                "任务范围缺少有效预设，可更新默认配置或绑定任务预设。"
            else -> null
        }
        if (unavailable != null) {
            if (task.execution == ExecutionKind.SESSION_WAKE) delivery.recordSkip(task, claim, payload, unavailable)
            else taskRepo.recordRun(AutomationRun(taskId = task.id, sessionId = payload,
                startedAt = System.currentTimeMillis(), status = AutomationRunStatus.SKIPPED, error = unavailable))
            return
        }
        when (task.execution) {
            ExecutionKind.SESSION_WAKE -> delivery.wakeSession(task, claim)
            ExecutionKind.CHILD -> dispatchChild(task, payload)
            ExecutionKind.INJECT -> Unit
        }
    }

    // ---- 子代理（CHILD）：派子会话处理，不回主线 ----

    private suspend fun dispatchChild(task: AutomationTask, payload: String?) {
        val started = System.currentTimeMillis()
        taskRepo.recordRun(
            AutomationRun(taskId = task.id, startedAt = started, status = AutomationRunStatus.RUNNING),
        )
        val result = childEngine.run(task, payload)
        var undelivered = false
        if (task.returnResult && task.anchorType == "SESSION" &&
            result.status == SessionTurnResult.Status.COMPLETED
        ) {
            val output = result.parts.filter { it is ChatMessagePart.Text || it is ChatMessagePart.Image ||
                it is ChatMessagePart.Document || it is ChatMessagePart.Deliverable }
            if (output.isNotEmpty()) {
                undelivered = sessionRepo.getById(task.anchorId) == null ||
                    !messageRepo.publishAutomationResult(task.anchorId, output)
                if (!undelivered) deliverBus.resultSaved(task.anchorId)
            }
        }
        taskRepo.recordRun(
            AutomationRun(
                taskId = task.id,
                sessionId = result.sessionId,
                startedAt = started,
                finishedAt = System.currentTimeMillis(),
                status = when (result.status) {
                    SessionTurnResult.Status.COMPLETED ->
                        if (undelivered) AutomationRunStatus.SKIPPED else AutomationRunStatus.COMPLETED
                    else -> AutomationRunStatus.FAILED
                },
                error = result.error ?: "目标会话已删除或有一轮尚未结束，结果留在子会话。".takeIf { undelivered },
                durationMs = result.durationMs,
            ),
        )
    }
}

internal fun AutomationTask.runsInsideReply(): Boolean =
    recipe == null && (execution == ExecutionKind.INJECT || execution == ExecutionKind.CHILD &&
        (position == AutomationPosition.BEFORE_REPLY || returnResult))

internal fun AutomationTask.roundThreshold(): Int? =
    triggers.filterIsInstance<AutomationTrigger.Rounds>().minOfOrNull { it.everyNTurns }
