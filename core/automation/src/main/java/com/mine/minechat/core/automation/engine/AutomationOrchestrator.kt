package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.domain.automation.AutomationRoundsCounter
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.AutomationEvent
import com.mine.minechat.core.model.AutomationRun
import com.mine.minechat.core.model.AutomationRunStatus
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.ExecutionKind
import com.mine.minechat.core.model.SYSTEM_ASSISTANT_ID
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

// 自动化编排器（2026-11-09 v2 四轴：执行类型 × 范围 × 触发器集合 × 三件套）：
// 时间面 = TimeTriggerEngine 到期回调 runNow；轮次面 = turn_finished 信号 → Rounds 逐任务逐会话评估；
// 派发按执行类型分流（注册 runner / 主线程 DELIVER / 子代理 CHILD），范围矩阵在各自分流内解析。
// 内置系统任务（记忆沉淀）通过 TaskRunner 接口接入——编排器不关心任务具体做什么。
class AutomationOrchestrator(
    private val taskRepo: AutomationRepository,
    private val childEngine: AutomationChildEngine,
    eventBus: AutomationEventBus,
    private val deliverBus: AutomationDeliverBus,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    private val roundsCounter: AutomationRoundsCounter,
) : AutomationDispatcher {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // 任务运行器：内置系统任务（记忆沉淀等）实现此接口接入引擎。
    // event = 触发信号（null = 手动档）；payload = 载荷（Rounds 命中的会话 id）。
    interface TaskRunner {
        // 该 runner 处理哪些任务 id
        val taskIds: Set<String>

        // 执行一次 run（编排器已过闸门，runner 只管跑）
        suspend fun execute(task: AutomationTask, event: String?, payload: String?): AutomationRun
    }

    private val runners = mutableMapOf<String, TaskRunner>()

    // 注册任务运行器（内置系统任务在启动装配时调用）
    fun registerRunner(runner: TaskRunner) {
        runner.taskIds.forEach { runners[it] = runner }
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
            .filter { task -> task.enabled && task.triggers.any { it is AutomationTrigger.Rounds } }
        for (task in tasks) {
            // 范围过滤：指定会话只认锚会话；指定助手只认该助手名下会话；全部 = 任何会话
            val inScope = when (task.anchorType) {
                "SESSION" -> sessionId == task.anchorId
                "ASSISTANT" -> session.assistantId == task.anchorId
                else -> true
            }
            if (!inScope) continue
            val threshold = task.triggers.filterIsInstance<AutomationTrigger.Rounds>()
                .minOfOrNull { it.everyNTurns } ?: continue
            if (roundsCounter.pendingTurns(sessionId) >= threshold) {
                dispatch(task, event = AutomationEvent.TURN_FINISHED, payload = sessionId)
            }
        }
    }

    // 冷启补评：全部主会话逐会话走同一评估（对齐时间触发器的补跑语义）
    override fun evaluateRoundsColdStart() {
        scope.launch {
            runCatching { sessionRepo.mainSessionIds().forEach { evaluateRounds(it) } }
        }
    }

    // 手动触发入口（用户点「立即运行」）
    override fun runNow(taskId: String) {
        scope.launch {
            taskRepo.getById(taskId)?.let { dispatch(it, event = null, payload = null) }
        }
    }

    // 派发一次 run（闸门 → 选 runner → 执行 → 记账）
    private suspend fun dispatch(task: AutomationTask, event: String?, payload: String?) {
        if (!task.enabled) return

        val runner = runners[task.id]
        if (runner != null) {
            // 内置系统任务：走注册的 runner（MEMORY 配方——沉淀执行体）
            val run = runner.execute(task, event, payload)
            taskRepo.recordRun(run)
            return
        }

        // 用户任务按执行类型分流（Rounds 命中 = payload 定目标；时间/手动 = 范围矩阵解析）
        when (task.execution) {
            ExecutionKind.DELIVER -> dispatchDeliver(task, payload)
            ExecutionKind.CHILD -> dispatchChild(task, payload)
            // MEMORY 型用户不可建（D6）；未注册 runner 的 MEMORY 行如实记跳过
            ExecutionKind.MEMORY -> taskRepo.recordRun(
                AutomationRun(
                    taskId = task.id,
                    startedAt = System.currentTimeMillis(),
                    finishedAt = System.currentTimeMillis(),
                    status = AutomationRunStatus.SKIPPED,
                    error = "记忆型任务未注册执行体。",
                ),
            )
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
            // 指定会话：沿用（会话自己的配置生效——三件套不覆盖，进别人的房子用别人的规矩）
            "SESSION" -> deliverInto(task, task.anchorId)
            // 指定助手：每次单开新会话收消息（三件套生效）
            "ASSISTANT" -> deliverInto(task, createDeliverSession(task, task.anchorId))
            // 全部助手：fan-out 逐助手各执行一次（每次单开），逐目标独立记账
            else -> assistantRepo.assistantsNow()
                .filterNot { it.id == SYSTEM_ASSISTANT_ID }
                .forEach { assistant -> deliverInto(task, createDeliverSession(task, assistant.id)) }
        }
    }

    // 投递 + 记账（锚悬空 = SKIPPED 不静默）
    private suspend fun deliverInto(task: AutomationTask, sessionId: String) {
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
                prompt = "[自动化] ${task.prompt}",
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

    // 每次单开的新会话行：助手配置 + 三件套覆盖（模型链：任务 > 助手默认）
    private suspend fun createDeliverSession(task: AutomationTask, assistantId: String): String {
        val base = assistantRepo.assistantConfig(assistantId)
        val config = base.copy(
            presetId = task.presetId.ifBlank { base.presetId },
            localTools = task.toolGroups.ifEmpty { base.localTools },
        )
        val modelId = task.modelId.ifBlank { assistantRepo.getById(assistantId)?.modelId ?: "" }
        val id = UUID.randomUUID().toString()
        sessionRepo.upsert(
            ChatSession(
                id = id,
                title = task.title,
                assistantId = assistantId,
                modelId = modelId.takeIf { it.isNotBlank() },
                config = config,
            ),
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
        taskRepo.recordRun(
            AutomationRun(
                taskId = task.id,
                sessionId = result.sessionId,
                startedAt = started,
                finishedAt = System.currentTimeMillis(),
                status = when (result.status) {
                    com.mine.minechat.core.domain.session.SessionTurnResult.Status.COMPLETED ->
                        AutomationRunStatus.COMPLETED
                    else -> AutomationRunStatus.FAILED
                },
                error = result.error,
                durationMs = result.durationMs,
            ),
        )
    }
}
