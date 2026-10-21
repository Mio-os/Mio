package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.task.agent.TaskAgentOutcome
import com.mine.minechat.core.domain.tool.AgentEvent
import com.mine.minechat.core.domain.tool.AgentEventBus
import com.mine.minechat.core.domain.task.agent.TaskAgentRunner
import com.mine.minechat.core.domain.task.agent.TaskAgentSpec
import com.mine.minechat.core.domain.tool.AGENT_TOOL_ID
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.SubagentSession
import com.mine.minechat.core.model.SubagentStatus
import com.mine.minechat.core.model.TokenUsage
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 子代理后台运行器（T4b）：`agent_run(background=true)` 的实现——立即返回 jobId，子代理在进程级
 * scope 里跑完（不随工具调用结束取消）；收尾写子代理会话行 + 往父会话**补一条助手消息作为完成通知**。
 * jobId = 子代理会话 id（复用 T4a 的锚，UI「子代理」面板可查状态/回放）；取消 v1 未开放
 * （子代理仍在子会话面板可见其 RUNNING→终态；统一注册表接通后由 bg_cancel 覆盖 = 后续票）。
 */
internal class AgentBackgroundJobs(private val deps: AgentToolDeps) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val runners = ConcurrentHashMap<String, Job>()

    /** 启动后台子代理：返回 jobId（= 子代理会话 id，立即可查）。 */
    fun start(
        task: String,
        depth: Int,
        maxDepth: Int,
        sessionId: String,
        assistantLocalTools: List<String>,
        assistantId: String,
        modelId: String?,
        wireId: String,
        provider: com.mine.minechat.core.model.Provider,
    ): String {
        val childId = "sub-" + UUID.randomUUID().toString().take(8)
        val row = SubagentSession(
            id = childId,
            parentSessionId = sessionId,
            depth = depth,
            task = task,
            status = SubagentStatus.RUNNING,
            modelId = modelId,
            providerId = provider.id,
            createdAt = System.currentTimeMillis(),
        )
        scope.launch {
            var seq = 0
            var persisted = 0
            val onHistory: suspend (List<PromptMessage>) -> Unit = { history ->
                val fresh = history.drop(persisted)
                if (fresh.isNotEmpty()) {
                    runCatching { deps.subagents.appendMessages(fresh.map { it.toSubagentMessage(childId, seq++) }) }
                }
                persisted = history.size
            }
            val outcome = runCatching {
                deps.subagents.create(row)
                TaskAgentRunner(deps.streams).run(
                    TaskAgentSpec(
                        seed = listOf(
                            PromptMessage("system", listOf(AgentToolCore.SYSTEM_PROMPT)),
                            PromptMessage("user", listOf(task)),
                        ),
                        wireModelId = wireId,
                        provider = provider,
                        tools = deps.childTools(assistantLocalTools.filter { it != AGENT_TOOL_ID }, depth + 1, maxDepth),
                        maxSteps = AgentToolCore.MAX_STEPS,
                        onHistory = onHistory,
                    ),
                )
            }.getOrElse { error ->
                if (error is CancellationException) throw error
                finish(row, SubagentStatus.FAILED, error = error.message ?: error.javaClass.simpleName)
                notifyParent(row, "❌ 子代理失败：${error.message ?: error.javaClass.simpleName}")
                deps.events?.emit(AgentEvent(childId, sessionId, AgentEvent.Kind.FAILED, "子代理 $childId 失败：${error.message ?: "未知错误"}"))
                return@launch
            }
            when (outcome) {
                is TaskAgentOutcome.Success -> {
                    val report = outcome.result.text.trim()
                    if (report.isEmpty()) {
                        finish(row, SubagentStatus.FAILED, error = "子代理未产出内容。")
                        notifyParent(row, "❌ 子代理未产出内容。")
                    } else {
                        runCatching { deps.subagents.appendMessages(listOf(reportMessage(childId, seq, report))) }
                        finish(row, SubagentStatus.FINISHED, finalText = report, usage = outcome.result.usage)
                        notifyParent(row, "【子代理完成 · $childId】\n$report")
                        deps.events?.emit(
                            AgentEvent(
                                jobId = childId,
                                sessionId = sessionId,
                                kind = AgentEvent.Kind.FINISHED,
                                text = "（后台事件）子代理 $childId 已完成，报告见上一条助手消息",
                            ),
                        )
                    }
                }
                is TaskAgentOutcome.StepsExhausted -> {
                    finish(row, SubagentStatus.FAILED, error = "步数上限")
                    notifyParent(row, "❌ 子代理达到 ${AgentToolCore.MAX_STEPS} 步上限仍未收尾（无报告）。")
                }
                is TaskAgentOutcome.Failed -> {
                    finish(row, SubagentStatus.FAILED, error = outcome.reason)
                    notifyParent(row, "❌ 子代理失败：${outcome.reason}")
                }
            }
        }
        return childId
    }

    private suspend fun finish(
        row: SubagentSession,
        status: SubagentStatus,
        error: String? = null,
        finalText: String? = null,
        usage: TokenUsage? = null,
    ) {
        runCatching {
            deps.subagents.update(
                row.copy(status = status, finishedAt = System.currentTimeMillis(), error = error, finalText = finalText ?: row.finalText, usage = usage ?: row.usage),
            )
        }
    }

    /** 完成通知：往父会话尾部补一条助手消息（模型/面板下轮可见；不触发自动生成 = v1 口径）。 */
    private suspend fun notifyParent(row: SubagentSession, text: String) {
        val messages = deps.messages ?: return
        runCatching {
            val timeline = messages.getTimeline(row.parentSessionId)
            val tail = timeline.messages.lastOrNull { it.role == ChatRole.User }?.id
                ?: timeline.messages.lastOrNull()?.id
                ?: return
            messages.appendAssistant(
                sessionId = row.parentSessionId,
                id = "subnotice-" + UUID.randomUUID().toString().take(8),
                parentId = tail,
                parts = listOf(ChatMessagePart.Text(text)),
                modelId = row.modelId,
            )
        }
    }
}
