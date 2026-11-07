package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.automation.engine.AutomationRunEngine.IsolatedRequest
import com.mine.minechat.core.automation.engine.AutomationRunEngine.IsolatedResult
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.AutomationRun
import com.mine.minechat.core.model.AutomationRunStatus
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.ExecutionKind
import com.mine.minechat.core.model.SYSTEM_ASSISTANT_ID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

// 自动化编排器：接收触发（事件总线 / 时间引擎）→ 查任务 → 闸门 → 派发 RunEngine → 记 run。
// 记忆沉淀等内置系统任务通过 TaskRunner 接口接入——编排器不关心任务具体做什么。
class AutomationOrchestrator(
    private val taskRepo: AutomationRepository,
    private val runEngine: AutomationRunEngine,
    private val eventBus: AutomationEventBus,
    private val deliverBus: AutomationDeliverBus,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // 任务运行器：内置系统任务（记忆沉淀等）实现此接口接入引擎
    interface TaskRunner {
        // 该 runner 处理哪些任务 id
        val taskIds: Set<String>

        // 执行一次 run（编排器已过闸门，runner 只管跑）
        suspend fun execute(task: AutomationTask, onProgress: ((String) -> Unit)?): AutomationRun
    }

    private val runners = mutableMapOf<String, TaskRunner>()

    // 注册任务运行器（内置系统任务在 DI 装配时调用）
    fun registerRunner(runner: TaskRunner) {
        runner.taskIds.forEach { runners[it] = runner }
    }

    // 事件触发入口（事件总线订阅回调）
    fun onEvent(event: String) {
        scope.launch {
            taskRepo.tasks.collect { tasks ->
                tasks.filter { task ->
                    task.enabled && task.trigger is com.mine.minechat.core.model.AutomationTrigger.Event &&
                        (task.trigger as com.mine.minechat.core.model.AutomationTrigger.Event).events.contains(event)
                }.forEach { task ->
                    dispatch(task)
                }
            }
        }
    }

    // 手动触发入口（用户点「立即运行」）
    fun runNow(taskId: String) {
        scope.launch {
            taskRepo.getById(taskId)?.let { dispatch(it) }
        }
    }

    // 派发一次 run（闸门 → 选 runner → 执行 → 记账）
    private suspend fun dispatch(task: AutomationTask) {
        if (!task.enabled) return

        val runner = runners[task.id]
        if (runner != null) {
            // 内置系统任务：走注册的 runner
            val run = runner.execute(task) { /* progress */ }
            taskRepo.recordRun(run)
            return
        }

        // 用户任务：双轨分发
        when (task.execution) {
            ExecutionKind.DELIVER -> dispatchDeliver(task)
            ExecutionKind.ISOLATED -> dispatchIsolated(task)
        }
    }

    // DELIVER 轨：投递请求发上总线，壳层桥接程序化提交口（prompt 进锚会话当一轮对话）
    private suspend fun dispatchDeliver(task: AutomationTask) {
        val sessionId = task.anchorId
        if (sessionRepo.getById(sessionId) == null) return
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
                startedAt = System.currentTimeMillis(),
                finishedAt = System.currentTimeMillis(),
                status = AutomationRunStatus.COMPLETED,
                durationMs = 0,
            ),
        )
    }

    // ISOLATED 轨派发：解析锚 → 构建请求 → RunEngine → 记 run
    private suspend fun dispatchIsolated(task: AutomationTask) {
        val started = System.currentTimeMillis()
        val run = AutomationRun(
            taskId = task.id,
            startedAt = started,
            status = AutomationRunStatus.RUNNING,
        )
        taskRepo.recordRun(run)

        // 解析锚：会话锚取会话的助手；全局锚用系统代理
        val (assistantId, parentSessionId) = when (task.anchorType) {
            "SESSION" -> {
                val session = sessionRepo.getById(task.anchorId) ?: return
                session.assistantId to task.anchorId
            }
            "ASSISTANT" -> task.anchorId to null
            else -> SYSTEM_ASSISTANT_ID to null
        }
        val assistant = assistantRepo.getById(assistantId) ?: return

        // TODO P2: 模型解析（当前用助手模型；后续支持任务级模型选择）
        // TODO P2: 工具清单解析（当前空清单 + pause_self；后续从锚的 config 解析 + denylist 裁剪）
        // 安全面：denylist 剔除任务管理工具 + pause_self 注入（停止条件自停口）
        val tools = com.mine.minechat.core.automation.safety.AutomationDenylist.filter(emptyList<Tool>()) +
            com.mine.minechat.core.automation.safety.AutomationPauseSelfTool(task.id, taskRepo)

        val result = runEngine.runIsolated(
            IsolatedRequest(
                taskId = task.id,
                title = task.title,
                prompt = task.prompt,
                system = "You are an automation agent executing a scheduled task. " +
                    "If the stop condition described in the task is met, call automation_pause_self.",
                wireModelId = assistant.modelId,
                provider = com.mine.minechat.core.model.Provider(
                    id = "", name = "", type = com.mine.minechat.core.model.ProviderType.OpenAI,
                    baseUrl = "", apiKey = "", path = "",
                ),
                tools = tools,
                anchorAssistantId = assistantId,
                anchorSessionId = parentSessionId,
            ),
        )

        // 记 run 终态
        taskRepo.recordRun(
            run.copy(
                sessionId = result.autoSessionId,
                finishedAt = System.currentTimeMillis(),
                status = when (result.outcome) {
                    is com.mine.minechat.core.domain.task.agent.TaskAgentOutcome.Success ->
                        AutomationRunStatus.COMPLETED
                    is com.mine.minechat.core.domain.task.agent.TaskAgentOutcome.Failed ->
                        AutomationRunStatus.FAILED
                    is com.mine.minechat.core.domain.task.agent.TaskAgentOutcome.StepsExhausted ->
                        AutomationRunStatus.COMPLETED
                },
                error = if (result.outcome is com.mine.minechat.core.domain.task.agent.TaskAgentOutcome.Failed) {
                    (result.outcome as com.mine.minechat.core.domain.task.agent.TaskAgentOutcome.Failed).reason
                } else null,
                durationMs = result.durationMs,
            ),
        )
    }
}
