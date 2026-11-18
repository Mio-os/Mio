package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.domain.session.AgentConfigResolver
import com.mine.minechat.core.model.AgentConfigSource
import com.mine.minechat.core.model.AgentConfigScope
import com.mine.minechat.core.domain.automation.AutomationRoundsCounter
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
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.MessageSource
import com.mine.minechat.core.model.SessionType
import com.mine.minechat.core.model.ExecutionKind
import com.mine.minechat.core.model.SYSTEM_ASSISTANT_ID
import com.mine.minechat.core.model.appliesTo
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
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
) : AutomationDispatcher {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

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
            if (event == AutomationEvent.TURN_FINISHED) evaluateRounds(payload)
        }
    }

    // Rounds 评估：turn_finished（带会话）→ 现查启用中含 Rounds 的任务 → 范围过滤 → 阈值判定 → 派发。
    // payload = 攒够轮次的那个会话，本次执行的目标会话（DELIVER 投进它 / CHILD fork 它 / MEMORY 整理它）。
    private suspend fun evaluateRounds(sessionId: String?) {
        if (sessionId.isNullOrBlank()) return
        val session = sessionRepo.getById(sessionId) ?: return
        val tasks = taskRepo.tasks.first()
            .filter { task -> task.enabled && task.action.usesSchedule && task.triggers.any { it is AutomationTrigger.Rounds } }
        var ordinaryTurns: List<Long>? = null
        for (task in tasks) {
            if (!task.appliesTo(sessionId, session.assistantId) || task.runsInsideReply()) continue
            val threshold = task.roundThreshold() ?: continue
            val reached = if (task.usesMemoryRunner()) {
                roundsCounter.pendingTurns(sessionId) >= threshold
            } else if (session.sessionType == SessionType.MAIN ||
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

    internal fun runScheduled(task: AutomationTask) {
        scope.launch {
            val current = taskRepo.getById(task.id)?.takeIf { it.updatedAt == task.updatedAt } ?: return@launch
            dispatch(current, source = TriggerSource.TIME, payload = null)
        }
    }

    // 独立派发。内置沉淀的默认执行配置沿用待整理进度和记忆运行器。
    private suspend fun dispatch(task: AutomationTask, source: TriggerSource, payload: String?) {
        if (!task.enabled || !task.action.usesSchedule || !task.isSupportedSetup() ||
            task.execution == ExecutionKind.INJECT) return
        val unavailable = when {
            !task.scopeAvailable -> "目标会话已不存在，请重新选择。"
            presets != null && (task.presetId.isBlank() || presets.getById(task.presetId) == null) ->
                "任务范围缺少有效预设，可更新默认配置或绑定任务预设。"
            else -> null
        }
        if (unavailable != null) {
            taskRepo.recordRun(AutomationRun(taskId = task.id, sessionId = payload,
                startedAt = System.currentTimeMillis(), status = AutomationRunStatus.SKIPPED, error = unavailable))
            return
        }
        runners[task.action]?.takeIf { task.usesMemoryRunner() }?.let { runner ->
            taskRepo.recordRun(runner.execute(task, source, payload))
            return
        }

        when (task.execution) {
            ExecutionKind.DELIVER -> dispatchDeliver(task, payload)
            ExecutionKind.CHILD -> dispatchChild(task, payload)
            ExecutionKind.INJECT -> Unit
        }
    }

    // ---- 主线程（DELIVER）：提示词投进目标会话当一轮对话 ----

    private suspend fun dispatchDeliver(task: AutomationTask, payload: String?) {
        // Rounds 命中：攒够轮次的会话自己收这句话（范围判定已在评估层保证）
        if (!payload.isNullOrBlank()) {
            deliverInto(task, payload)
            return
        }
        when (task.anchorType) {
            // 指定会话：保留目标会话，使用任务的单轮配置
            "SESSION" -> deliverInto(task, task.anchorId)
            // 指定助手：为目标助手新建会话，使用任务出生基线
            "ASSISTANT" -> deliverInto(task, createDeliverSession(task, task.anchorId), useFrozenConfig = true)
            // 全部助手：fan-out 逐助手各执行一次（每次单开），逐目标独立记账
            else -> assistantRepo.assistantsNow()
                .filterNot { it.id == SYSTEM_ASSISTANT_ID }
                .forEach { assistant -> deliverInto(task, createDeliverSession(task, assistant.id), useFrozenConfig = true) }
        }
    }

    // 投递 + 记账（锚悬空 = SKIPPED 不静默）
    private suspend fun deliverInto(task: AutomationTask, sessionId: String, useFrozenConfig: Boolean = false) {
        val started = System.currentTimeMillis()
        if (sessionRepo.getById(sessionId) == null) {
            taskRepo.recordRun(
                AutomationRun(
                    taskId = task.id,
                    startedAt = started,
                    finishedAt = System.currentTimeMillis(),
                    status = AutomationRunStatus.SKIPPED,
                    error = "目标会话不存在（可能已删除）。",
                ),
            )
            return
        }
        deliverBus.emit(
            DeliverRequest(
                taskId = task.id,
                sessionId = sessionId,
                prompt = if (useFrozenConfig) "自动化任务已触发。" else "[自动化] ${task.title}",
                useFrozenConfig = useFrozenConfig,
            ),
        )
        taskRepo.recordRun(
            AutomationRun(
                taskId = task.id,
                sessionId = sessionId,
                startedAt = started,
                finishedAt = System.currentTimeMillis(),
                status = AutomationRunStatus.COMPLETED,
                durationMs = 0,
            ),
        )
    }

    // 投递新会话使用任务基线，目标助手决定该会话归属。
    private suspend fun createDeliverSession(task: AutomationTask, assistantId: String): String {
        val config = AgentConfigResolver.forAutomation(task)
        val id = UUID.randomUUID().toString()
        sessionRepo.createWithBaseline(
            ChatSession(id = id, title = task.title, assistantId = assistantId),
            config,
            AgentConfigSource(AgentConfigScope.AUTOMATION, task.id),
        )
        return id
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
    execution == ExecutionKind.INJECT || execution == ExecutionKind.CHILD &&
        (position == AutomationPosition.BEFORE_REPLY || returnResult)

internal fun AutomationTask.roundThreshold(): Int? =
    triggers.filterIsInstance<AutomationTrigger.Rounds>().minOfOrNull { it.everyNTurns }
