package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.domain.automation.AutomationRoundsCounter
import com.mine.minechat.core.domain.automation.AutomationDeliveryClaim
import com.mine.minechat.core.domain.automation.AutomationDeliveryLedger
import com.mine.minechat.core.domain.automation.AutomationTurnPort
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.model.AutomationPosition
import com.mine.minechat.core.model.isSupportedSetup
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.AutomationAction
import com.mine.minechat.core.model.AutomationEvent
import com.mine.minechat.core.model.AutomationRun
import com.mine.minechat.core.model.AutomationRunStatus
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.MessageSource
import com.mine.minechat.core.model.SessionType
import com.mine.minechat.core.model.ExecutionKind
import com.mine.minechat.core.model.appliesTo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

// 手动触发口（feature:automation 消费面——VM 只认此接口，测试可 fake）
interface AutomationDispatcher {
    fun runNow(taskId: String)

    // Rounds 冷启补评：全部主会话逐会话评估（进程被杀前攒够 N 轮没来得及跑的，启动即补）
    fun evaluateRoundsColdStart()
}

enum class TriggerSource { MANUAL, TIME, ROUNDS }

// 时间与轮次共用派发。执行类型决定投递方式，显式动作决定配方。
class AutomationOrchestrator(
    private val taskRepo: AutomationRepository,
    private val childEngine: AutomationChildEngine,
    eventBus: AutomationEventBus,
    private val deliverBus: AutomationDeliverBus,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    private val roundsCounter: AutomationRoundsCounter,
    private val messageRepo: MessageRepository,
    private val presets: PresetRepository? = null,
    deliveryLedger: AutomationDeliveryLedger,
    turns: Lazy<AutomationTurnPort>,
    effects: com.mine.minechat.core.domain.automation.AutomationWindowEffects? = null,
) : AutomationDispatcher, com.mine.minechat.core.domain.consolidation.MemoryAutomationLauncher {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val delivery = AutomationRunDelivery(sessionRepo, assistantRepo, deliveryLedger, turns, scope)

    private val configured = ConfiguredAutomationDispatch(sessionRepo, assistantRepo, messageRepo, presets,
        taskRepo, deliveryLedger, turns, deliverBus, effects)
    suspend fun reconcileDeliveries() = delivery.reconcile(configured::recover)

    // 任务运行器：定时和轮次执行的专用动作实现此接口接入引擎。
    // payload = Rounds 命中的会话 id。
    interface TaskRunner {
        // 该 runner 处理的动作
        val action: AutomationAction

        // 执行一次 run（编排器已过闸门，runner 只管跑）
        suspend fun execute(task: AutomationTask, source: TriggerSource, payload: String?): AutomationRun
    }

    private val runners = mutableMapOf<AutomationAction, TaskRunner>()

    // 启动时注册动作运行器
    fun registerRunner(runner: TaskRunner) {
        runners[runner.action] = runner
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
                    val ids = kotlinx.serialization.json.Json.decodeFromString<List<String>>(requireNotNull(payload))
                    evaluateRounds(ids[0], ids[1])
                }
            }
        }
    }

    // Rounds 评估：turn_finished（带会话）→ 现查启用中含 Rounds 的任务 → 范围过滤 → 阈值判定 → 派发。
    // payload = 攒够轮次的那个会话，本次执行的目标会话（DELIVER 投进它 / CHILD fork 它 / MEMORY 整理它）。
    private suspend fun evaluateRounds(sessionId: String?, replyId: String? = null) {
        if (sessionId.isNullOrBlank()) return
        val session = sessionRepo.getById(sessionId) ?: return
        val tasks = taskRepo.tasks.first()
            .filter { task -> task.enabled && task.action.usesSchedule && task.triggers.any { it is AutomationTrigger.Rounds } }
        var ordinaryTurns: List<Long>? = null
        for (task in tasks) {
            if (!task.appliesTo(sessionId, session.assistantId) || task.runsInsideReply()) continue
            val threshold = task.roundThreshold() ?: continue
            if (task.recipe != null) {
                if (session.sessionType == SessionType.MAIN) configured.dispatch(task, sessionId, threshold, null, replyId)
                continue
            }
            val reached = if (task.usesMemoryRunner()) {
                session.sessionType == SessionType.MAIN && roundsCounter.pendingTurns(sessionId) >= threshold
            } else if (session.sessionType == SessionType.MAIN ||
                (session.sessionType == SessionType.SUBAGENT && task.anchorType == "SESSION")
            ) {
                val turns = ordinaryTurns ?: completedHumanTurns(sessionId).also { ordinaryTurns = it }
                if (task.execution == ExecutionKind.DELIVER) {
                    dispatch(task, TriggerSource.ROUNDS, sessionId, AutomationDeliveryClaim.Rounds(sessionId, turns, threshold))
                    continue
                }
                taskRepo.claimRounds(task, sessionId, turns, threshold)
            } else {
                false
            }
            if (reached) dispatch(task, source = TriggerSource.ROUNDS, payload = sessionId)
        }
    }

    private suspend fun completedHumanTurns(sessionId: String): List<Long> {
        val messages = messageRepo.getTimeline(sessionId).messages
        val completedParents = messages.asSequence()
            .filter { it.role == ChatRole.Assistant && it.finishedAt != null }
            .mapNotNull { it.parentId }
            .toHashSet()
        return messages.asSequence()
            .filter { it.role == ChatRole.User && it.source == MessageSource.USER && it.id in completedParents }
            .map { it.createdAt }
            .sorted()
            .toList()
    }

    // 冷启补评：全部主会话逐会话走同一评估（对齐时间触发器的补跑语义）
    override fun evaluateRoundsColdStart() {
        scope.launch {
            runCatching {
                val scopedIds = taskRepo.tasks.first().asSequence()
                    .filter { it.enabled && it.anchorType == "SESSION" && it.triggers.any { trigger -> trigger is AutomationTrigger.Rounds } }
                    .map { it.anchorId }
                (sessionRepo.mainSessionIds().asSequence() + scopedIds).distinct().forEach { evaluateRounds(it) }
            }
        }
    }

    // 手动触发入口（用户点「立即运行」）
    override fun runNow(taskId: String) {
        scope.launch {
            taskRepo.getById(taskId)?.let { dispatch(it, source = TriggerSource.MANUAL, payload = null) }
        }
    }

    override suspend fun runMemory(taskId: String, sessionId: String?) = scope.async {
        val task = taskRepo.getById(taskId)?.takeIf { it.enabled && it.usesMemoryRunner() } ?: return@async
        if (sessionId != null) {
            val target = sessionRepo.getById(sessionId) ?: return@async
            if (target.sessionType != SessionType.MAIN || !task.appliesTo(target.id, target.assistantId)) return@async
        }
        dispatch(task, TriggerSource.MANUAL, sessionId)
    }.await()

    internal fun runScheduled(task: AutomationTask) {
        scope.launch {
            val current = taskRepo.getById(task.id)?.takeIf { it.updatedAt == task.updatedAt } ?: return@launch
            dispatch(current, source = TriggerSource.TIME, payload = null)
        }
    }

    internal suspend fun runScheduledDelivery(task: AutomationTask, nextFireAt: Long?, firedAt: Long) =
        dispatch(task, TriggerSource.TIME, null, AutomationDeliveryClaim.Scheduled(nextFireAt, firedAt))

    // 独立派发。内置沉淀的默认执行配置沿用待整理进度和记忆运行器。
    private suspend fun dispatch(
        task: AutomationTask, source: TriggerSource, payload: String?, claim: AutomationDeliveryClaim? = null,
    ) {
        if (task.recipe != null) {
            if (source == TriggerSource.TIME && claim is AutomationDeliveryClaim.Scheduled) configured.dispatch(task, null, null, claim)
            return
        }
        if (!task.enabled || !task.action.usesSchedule || !task.isSupportedSetup() ||
            task.execution == ExecutionKind.INJECT) return
        val unavailable = when {
            !task.scopeAvailable -> "目标会话已不存在，请重新选择。"
            presets != null && (task.presetId.isBlank() || presets.getById(task.presetId) == null) ->
                "任务范围缺少有效预设，可更新默认配置或绑定任务预设。"
            else -> null
        }
        if (unavailable != null) {
            if (task.execution == ExecutionKind.DELIVER) delivery.recordSkip(task, claim, payload, unavailable)
            else taskRepo.recordRun(AutomationRun(taskId = task.id, sessionId = payload,
                startedAt = System.currentTimeMillis(), status = AutomationRunStatus.SKIPPED, error = unavailable))
            return
        }
        runners[task.action]?.takeIf { task.usesMemoryRunner() }?.let { runner ->
            val targets = when {
                payload != null -> listOf(payload)
                task.anchorType == "SESSION" -> listOf(task.anchorId)
                task.anchorType == "ASSISTANT" -> sessionRepo.observeByAssistant(task.anchorId).first().filter { it.sessionType == SessionType.MAIN }.map { it.id }
                else -> sessionRepo.mainSessionIds()
            }
            if (targets.isEmpty()) taskRepo.recordRun(AutomationRun(taskId = task.id,
                startedAt = System.currentTimeMillis(), status = AutomationRunStatus.SKIPPED, error = "范围内没有会话"))
            for (id in targets) taskRepo.recordRun(runner.execute(task, source, id).copy(sessionId = id))
            return
        }

        when (task.execution) {
            ExecutionKind.DELIVER -> delivery.dispatch(task, payload, claim)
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
            result.status == com.mine.minechat.core.domain.session.SessionTurnResult.Status.COMPLETED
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
                    com.mine.minechat.core.domain.session.SessionTurnResult.Status.COMPLETED ->
                        if (undelivered) AutomationRunStatus.SKIPPED else AutomationRunStatus.COMPLETED
                    else -> AutomationRunStatus.FAILED
                },
                error = result.error ?: "目标会话已删除或有一轮尚未结束，结果留在子会话。".takeIf { undelivered },
                durationMs = result.durationMs,
            ),
        )
    }
}

internal fun AutomationTask.usesMemoryRunner(): Boolean =
    action == AutomationAction.MEMORY_CONSOLIDATE && execution == ExecutionKind.CHILD && !returnResult

internal fun AutomationTask.runsInsideReply(): Boolean =
    recipe == null && (execution == ExecutionKind.INJECT || execution == ExecutionKind.CHILD &&
        (position == AutomationPosition.BEFORE_REPLY || returnResult))

internal fun AutomationTask.roundThreshold(): Int? =
    triggers.filterIsInstance<AutomationTrigger.Rounds>().minOfOrNull { it.everyNTurns }
