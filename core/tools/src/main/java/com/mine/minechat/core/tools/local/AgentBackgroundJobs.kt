package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.task.agent.TaskAgentOutcome
import com.mine.minechat.core.domain.task.agent.TaskAgentRunner
import com.mine.minechat.core.domain.task.agent.TaskAgentSpec
import com.mine.minechat.core.domain.tool.AgentEvent
import com.mine.minechat.core.domain.tool.AgentSessionContext
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.Provider
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/**
 * 子代理后台运行器（**纯后台化 2026-10-22，用户拍板对齐 DSH**）：`agent_run` / `agent_send`
 * 两工具的唯一执行体——工具侧只做同步校验与落任务，回环在这里的进程级 scope 跑完；
 * 收尾 = 主消息树一条 assistant 消息 + 父会话完成通知（报告帧）。主聊天生成永不为子代理阻塞。
 * 每父会话活跃上限 5（满额拒绝不排队，同 DSH）。**唯一实例**住 [AgentToolDeps.backgroundJobs]
 * （活跃计数按会话全局唯一）；续聊路径在同包 [AgentContinuation.kt]（守 300 行硬门拆出）。
 */
internal class AgentBackgroundJobs(internal val deps: AgentToolDeps) {

    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val active = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()

    /**
     * 计数发射（两条派发路径共用唯一计数）：占坑 → launch → 终局退坑；满额 = false（调用方转可读错误）。
     * 计数在**发射协程内**同步占退，与子代理实际起跑无关 ⇒ 满额判定无竞态。
     */
    internal fun launchCounted(sessionId: String, block: suspend () -> Unit): Boolean {
        val counter = active.getOrPut(sessionId) { java.util.concurrent.atomic.AtomicInteger(0) }
        if (counter.incrementAndGet() > MAX_ACTIVE_PER_SESSION) {
            counter.decrementAndGet()
            return false
        }
        scope.launch {
            try {
                block()
            } finally {
                counter.decrementAndGet()
            }
        }
        return true
    }

    /** 启动后台子代理：返回 jobId（= 子会话 id）；活跃满 5 = null（调用方转可读错误）。 */
    fun start(
        task: String,
        description: String?,
        extraBody: JsonObject?,
        depth: Int,
        maxDepth: Int,
        sessionId: String,
        assistantId: String,
        childGroups: List<String>,
        modelId: String?,
        wireId: String,
        provider: Provider,
        /** 出生锚（v36）：派发消息 id——行随消息存亡，随被删消息一并扫除。 */
        originMessageId: String?,
    ): String? {
        val childId = "sub-" + UUID.randomUUID().toString().take(8)
        val launched = launchCounted(sessionId) {
            runToEnd(task, description, extraBody, depth, maxDepth, sessionId, assistantId, childGroups, modelId, wireId, provider, childId, originMessageId)
        }
        return if (launched) childId else null
    }

    private suspend fun runToEnd(
        task: String,
        description: String?,
        extraBody: JsonObject?,
        depth: Int,
        maxDepth: Int,
        sessionId: String,
        assistantId: String,
        childGroups: List<String>,
        modelId: String?,
        wireId: String,
        provider: Provider,
        childId: String,
        originMessageId: String?,
    ) {
        val store = SubagentRunStore(deps.sessions, deps.assistants, deps.messages)
        val builder = SubagentPartsBuilder()
        val collector = com.mine.minechat.core.model.GenerationStatsCollector()
        // 建会话 = 硬前提：失败发 FAILED 事件即撤（不白跑一场无处存档的活——不静默吞）
        try {
            store.openChild(childId, sessionId, assistantId, modelId, description, task, originMessageId)
        } catch (e: Throwable) {
            deps.live?.markEnded(childId)
            deps.events?.emit(
                AgentEvent(childId, sessionId, AgentEvent.Kind.FAILED, "❌ 子代理 $childId 会话创建失败：${e.message ?: e.javaClass.simpleName}"),
            )
            return
        }
        deps.live?.markRunning(childId)
        var persisted = 0
        val onHistory: suspend (List<PromptMessage>) -> Unit = { history ->
            val fresh = history.drop(persisted)
            if (fresh.isNotEmpty()) builder.onStep(fresh)
            // 流式修复：步边界推送已收尾块（连续生长不清槽；增量缓冲成块清零）
            deps.live?.pushSteps(childId, builder.snapshot())
            persisted = history.size
        }
        // 收尾落库：usage/stats 必写（provider 不回 = 真实 0 值；与主聊天 persistReply 同口径）；
        // 落库失败浮出为通知尾注（不吞）。
        suspend fun persistTurn(finalText: String): String? = try {
            store.closeChild(childId, builder.finalParts(finalText), modelId, collector.usage(), collector.stats())
            null
        } catch (e: Throwable) {
            "（⚠ 落库失败：${e.message ?: e.javaClass.simpleName}——本报告与过程未存档）"
        }

        val outcome = try {
            TaskAgentRunner(deps.streams).run(
                TaskAgentSpec(
                    seed = listOf(
                        PromptMessage("system", listOf(AgentToolCore.SYSTEM_PROMPT)),
                        PromptMessage("user", listOf(task)),
                    ),
                    wireModelId = wireId,
                    provider = provider,
                    tools = deps.childTools(childGroups, childDepth = depth + 1, maxDepth = maxDepth),
                    maxSteps = AgentToolCore.MAX_STEPS,
                    extraBody = extraBody,
                    stats = collector,
                    onHistory = onHistory,
                    // 修三 2026-10-22：工具执行期即时可见——起跑即显「执行中」行、结果落地原位转完成
                    //（主聊天 ToolCallStart→running 占位行 的回环版；步边界快照接管）。
                    onProgress = { p ->
                        val tool = p.toolName
                        val result = p.resultText
                        when {
                            tool == null -> Unit // 步始：轮间转圈另有判据
                            result == null -> deps.live?.pushRunningTool(childId, ChatMessagePart.Tool(tool, running = true))
                            else -> deps.live?.pushRunningTool(childId, ChatMessagePart.Tool(tool, result))
                        }
                    },
                    onTextDelta = { deps.live?.appendText(childId, it) },
                    onThinkingDelta = {
                        builder.onThinking(it)
                        deps.live?.appendReasoning(childId, it)
                    },
                    // 归属修正：后台子代理的回环同款自报家门——孙代挂 childId 名下、锚 = "sa-$childId"。
                    toolContext = AgentSessionContext(childId, "sa-$childId"),
                ),
            )
        } catch (e: CancellationException) {
            closeRun(store, childId, builder.finalParts("❌ 已取消。"), modelId, collector.usage(), collector.stats())
            throw e
        } catch (e: Throwable) {
            closeRun(store, childId, builder.finalParts("❌ 子代理失败：${e.message ?: e.javaClass.simpleName}"), modelId, collector.usage(), collector.stats())
            return
        }
        // 运行态统一在此落地（纯后台化顺带修暗伤：旧版三分支〔空报告/步数尽/失败〕不 markEnded，
        // runningIds 永挂 ⇒ 面板永远「运行中」+ 续聊被永久拒绝）
        deps.live?.markEnded(childId)

        when (outcome) {
            is TaskAgentOutcome.Success -> {
                val report = outcome.result.text.trim()
                if (report.isEmpty()) {
                    val warn = persistTurn("❌ 子代理未产出内容。")
                    deps.events?.emit(AgentEvent(childId, sessionId, AgentEvent.Kind.FAILED, "❌ 子代理 $childId 未产出内容。${warn?.let { "\n$it" } ?: ""}"))
                } else {
                    val warn = persistTurn(report)
                    deps.events?.emit(
                        AgentEvent(
                            jobId = childId,
                            sessionId = sessionId,
                            kind = AgentEvent.Kind.FINISHED,
                            // 完成通知 = 报告帧（步数/usage 头 + 非指令声明；纯后台化统一：run/send 同一帧）
                            text = AgentToolCore.frame(childId, report, outcome.result) + (warn?.let { "\n$it" } ?: ""),
                        ),
                    )
                }
            }
            is TaskAgentOutcome.StepsExhausted -> {
                val warn = persistTurn("❌ 达到 ${AgentToolCore.MAX_STEPS} 步上限仍未收尾（无报告）。")
                deps.events?.emit(AgentEvent(childId, sessionId, AgentEvent.Kind.FAILED, "❌ 子代理 $childId 达到步数上限（无报告）。${warn?.let { "\n$it" } ?: ""}"))
            }
            is TaskAgentOutcome.Failed -> {
                val warn = persistTurn("❌ 子代理失败：${outcome.reason}")
                deps.events?.emit(AgentEvent(childId, sessionId, AgentEvent.Kind.FAILED, "❌ 子代理 $childId 失败：${outcome.reason}${warn?.let { "\n$it" } ?: ""}"))
            }
        }
    }

    private suspend fun closeRun(
        store: SubagentRunStore,
        childId: String,
        parts: List<com.mine.minechat.core.model.ChatMessagePart>,
        modelId: String?,
        usage: com.mine.minechat.core.model.TokenUsage,
        stats: com.mine.minechat.core.model.GenerationStats?,
    ) {
        deps.live?.markEnded(childId)
        runCatching { store.closeChild(childId, parts, modelId, usage, stats) }
    }

    companion object {
        const val MAX_ACTIVE_PER_SESSION = 5
    }
}
