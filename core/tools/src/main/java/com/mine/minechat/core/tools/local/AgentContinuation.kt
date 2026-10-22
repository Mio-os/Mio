package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.task.agent.TaskAgentOutcome
import com.mine.minechat.core.domain.task.agent.TaskAgentRunner
import com.mine.minechat.core.domain.task.agent.TaskAgentSpec
import com.mine.minechat.core.domain.tool.AgentEvent
import com.mine.minechat.core.domain.tool.AgentSessionContext
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.Provider
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

/**
 * 子代理**续聊投递**路径（agent_send 纯后台化 2026-10-22；自 [AgentBackgroundJobs] 拆出守 300 行硬门）：
 * 新 user 消息已由工具侧同步落库，这里在共享的计数发射上后台续跑回环 → 终稿挂链尾 → 报告帧通知。
 * 活跃计数与 start 共用 [AgentBackgroundJobs.launchCounted]（每会话上限 5 全局一致）。
 */

/** 续聊投递：占坑发射即回 true；满额 = false（调用方撤回已追加的 user 行并转可读错误）。 */
internal fun AgentBackgroundJobs.continueRun(
    subagentId: String,
    parentSessionId: String,
    seed: List<PromptMessage>,
    tailId: String?,
    replyId: String,
    wireId: String,
    provider: Provider,
    extraBody: JsonObject?,
    childGroups: List<String>,
    modelId: String?,
): Boolean = launchCounted(parentSessionId) {
    continueToEnd(subagentId, parentSessionId, seed, tailId, replyId, wireId, provider, extraBody, childGroups, modelId)
}

/** 续跑回环：seed = 工具侧重建的历史 + 新 user 消息；收尾挂链尾 + 完成通知。 */
private suspend fun AgentBackgroundJobs.continueToEnd(
    subagentId: String,
    parentSessionId: String,
    seed: List<PromptMessage>,
    tailId: String?,
    replyId: String,
    wireId: String,
    provider: Provider,
    extraBody: JsonObject?,
    childGroups: List<String>,
    modelId: String?,
) {
    val builder = SubagentPartsBuilder()
    val collector = com.mine.minechat.core.model.GenerationStatsCollector()
    deps.live?.markRunning(subagentId)
    var persisted = seed.size
    val onHistory: suspend (List<PromptMessage>) -> Unit = { history ->
        val fresh = history.drop(persisted)
        if (fresh.isNotEmpty()) builder.onStep(fresh)
        deps.live?.pushSteps(subagentId, builder.snapshot())
        persisted = history.size
    }
    suspend fun persistTurn(finalText: String): String? = try {
        appendReply(subagentId, replyId, builder.finalParts(finalText), modelId, tailId, collector.usage(), collector.stats())
        null
    } catch (e: Throwable) {
        "（⚠ 落库失败：${e.message ?: e.javaClass.simpleName}——本报告未存档）"
    }

    val outcome = try {
        TaskAgentRunner(deps.streams).run(
            TaskAgentSpec(
                seed = seed,
                wireModelId = wireId,
                provider = provider,
                // 续聊不再往下派发（边界收敛，同旧口径）
                tools = deps.childTools(childGroups, childDepth = AgentToolCore.MAX_DEPTH, maxDepth = AgentToolCore.MAX_DEPTH),
                maxSteps = AgentToolCore.MAX_STEPS,
                extraBody = extraBody,
                stats = collector,
                onHistory = onHistory,
                // 修三 2026-10-22：续跑同款——工具执行期即时可见（起跑 running 行 / 结果原位转完成）
                onProgress = { p ->
                    val tool = p.toolName
                    val result = p.resultText
                    when {
                        tool == null -> Unit
                        result == null -> deps.live?.pushRunningTool(subagentId, ChatMessagePart.Tool(tool, running = true))
                        else -> deps.live?.pushRunningTool(subagentId, ChatMessagePart.Tool(tool, result))
                    }
                },
                onTextDelta = { deps.live?.appendText(subagentId, it) },
                onThinkingDelta = {
                    builder.onThinking(it)
                    deps.live?.appendReasoning(subagentId, it)
                },
                toolContext = AgentSessionContext(subagentId, replyId),
            ),
        )
    } catch (e: CancellationException) {
        closeContinuation(subagentId, replyId, builder.finalParts("❌ 已取消。"), modelId, tailId, collector.usage(), collector.stats())
        throw e
    } catch (e: Throwable) {
        closeContinuation(subagentId, replyId, builder.finalParts("❌ 子代理失败：${e.message ?: e.javaClass.simpleName}"), modelId, tailId, collector.usage(), collector.stats())
        return
    }
    deps.live?.markEnded(subagentId)

    when (outcome) {
        is TaskAgentOutcome.Success -> {
            val report = outcome.result.text.trim()
            if (report.isEmpty()) {
                val warn = persistTurn("❌ 子代理未产出内容。")
                deps.events?.emit(AgentEvent(subagentId, parentSessionId, AgentEvent.Kind.FAILED, "❌ 子代理 $subagentId 未产出内容。${warn?.let { "\n$it" } ?: ""}"))
            } else {
                val warn = persistTurn(report)
                deps.events?.emit(
                    AgentEvent(
                        jobId = subagentId,
                        sessionId = parentSessionId,
                        kind = AgentEvent.Kind.FINISHED,
                        text = AgentToolCore.frame(subagentId, report, outcome.result) + (warn?.let { "\n$it" } ?: ""),
                    ),
                )
            }
        }
        is TaskAgentOutcome.StepsExhausted -> {
            val warn = persistTurn("❌ 达到 ${AgentToolCore.MAX_STEPS} 步上限仍未收尾（无报告）。")
            deps.events?.emit(AgentEvent(subagentId, parentSessionId, AgentEvent.Kind.FAILED, "❌ 子代理 $subagentId 达到步数上限（无报告）。${warn?.let { "\n$it" } ?: ""}"))
        }
        is TaskAgentOutcome.Failed -> {
            val warn = persistTurn("❌ 子代理失败：${outcome.reason}")
            deps.events?.emit(AgentEvent(subagentId, parentSessionId, AgentEvent.Kind.FAILED, "❌ 子代理 $subagentId 失败：${outcome.reason}${warn?.let { "\n$it" } ?: ""}"))
        }
    }
}

/** 续聊终稿落库：挂链尾（与派发轮同款），usage/stats 必写。 */
private suspend fun AgentBackgroundJobs.appendReply(
    subagentId: String,
    replyId: String,
    parts: List<com.mine.minechat.core.model.ChatMessagePart>,
    modelId: String?,
    tailId: String?,
    usage: com.mine.minechat.core.model.TokenUsage?,
    stats: com.mine.minechat.core.model.GenerationStats?,
) {
    if (parts.isEmpty()) return
    deps.messages.appendAssistant(subagentId, replyId, parentId = tailId ?: "", parts = parts, modelId = modelId, usage = usage, stats = stats)
    deps.sessions.touch(subagentId)
}

private suspend fun AgentBackgroundJobs.closeContinuation(
    subagentId: String,
    replyId: String,
    parts: List<com.mine.minechat.core.model.ChatMessagePart>,
    modelId: String?,
    tailId: String?,
    usage: com.mine.minechat.core.model.TokenUsage,
    stats: com.mine.minechat.core.model.GenerationStats?,
) {
    deps.live?.markEnded(subagentId)
    runCatching { appendReply(subagentId, replyId, parts, modelId, tailId, usage, stats) }
}
