package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.task.agent.TaskAgentOutcome
import com.mine.minechat.core.domain.task.agent.TaskAgentRunner
import com.mine.minechat.core.domain.task.agent.TaskAgentSpec
import com.mine.minechat.core.domain.tool.AGENT_TOOL_ID
import com.mine.minechat.core.domain.tool.AgentSessionContext
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.ToolCall
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * 子代理续聊工具（真会话化 2026-10-22）：给一个已结束的子代理**真会话**追加消息——
 * 从主消息树重建历史（Text/Tool parts → PromptMessages）→ 追加 user → 继续回环 →
 * 收尾再一条 assistant 消息。只能对当前父会话名下、非运行中的子代理使用。
 */
class AgentSendTool(private val deps: AgentToolDeps) : Tool {

    private val runner = TaskAgentRunner(deps.streams)

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "给一个已结束的子代理会话追加消息并继续执行（同步等待新报告）。" +
            "subagent_id 取报告帧里的 id（sub-xxxxxxxx）；只能对当前会话名下的子代理使用。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("subagent_id", buildJsonObject { put("type", "string"); put("description", "子代理会话 id（报告帧里的 sub-xxxxxxxx）") })
                    put("message", buildJsonObject { put("type", "string"); put("description", "要追加给子代理的消息（自包含；它会带着自己的历史继续干活）") })
                },
            )
            put("required", buildJsonArray { add("subagent_id"); add("message") })
        },
        source = ToolSource.LOCAL,
        group = AGENT_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject): ToolResultContent {
        val subagentId = arguments["subagent_id"]?.jsonPrimitive?.content?.trim().orEmpty()
        val message = arguments["message"]?.jsonPrimitive?.content?.trim().orEmpty()
        if (subagentId.isEmpty()) return err("缺少参数 subagent_id。")
        if (message.isEmpty()) return err("缺少参数 message。")

        val session = deps.sessions.getById(subagentId)
            ?: return err("未找到子代理会话 $subagentId（可能已被清理）。")
        if (session.parentSessionId == null) return err("$subagentId 不是子代理会话。")
        // 归属修正（2026-10-22）：续聊守卫读**派发上下文**（发起这轮生成的会话），生成期间切会话不再误判；
        // 回退全局选中仅保非生成直调面。
        val ambient = coroutineContext[AgentSessionContext]
        val currentSessionId = ambient?.sessionId
            ?: deps.selection.selectedSessionId.value
            ?: return err("缺少会话上下文（无选中会话）。")
        if (currentSessionId != session.parentSessionId) return err("该子代理不属于当前会话，无法续聊。")
        if (deps.live?.runningIds?.value?.contains(subagentId) == true) return err("子代理正在运行，等它结束后再发消息。")

        val timeline = deps.messages.getTimeline(subagentId)
        if (timeline.messages.isEmpty()) return err("子代理历史为空，无法续聊。")
        val parentSessionId = session.parentSessionId ?: return err("子代理会话缺少父会话标记。")
        val parentSession = deps.sessions.getById(parentSessionId)
            ?: return err("父会话已删除，无法续聊。")
        val assistant = deps.assistants.getById(parentSession.assistantId)
            ?: return err("助手已删除，无法续聊。")
        val modelId = session.modelId?.takeIf { it.isNotBlank() } ?: assistant.modelId
        val model = when (val m = AgentToolCore.resolveModel(deps.models, deps.providers, modelId)) {
            is AgentModel.Unavailable -> return err("子代理模型不可用：${m.reason}")
            is AgentModel.Ready -> m
        }
        val extraBody = AgentToolCore.buildExtraBody(assistant, model.provider)

        // 历史重建：主消息树 → PromptMessages（Text → texts；Tool part → 工具调用 + 结果；Thinking 不回传）
        val history = mutableListOf<PromptMessage>()
        timeline.messages.forEach { chatMessage ->
            when (chatMessage.role) {
                ChatRole.User -> history += PromptMessage(
                    role = "user",
                    texts = chatMessage.parts.filterIsInstance<ChatMessagePart.Text>().map { it.content },
                )
                ChatRole.Assistant -> {
                    val tools = chatMessage.parts.filterIsInstance<ChatMessagePart.Tool>()
                    val texts = chatMessage.parts.filterIsInstance<ChatMessagePart.Text>().map { it.content }
                    if (tools.isEmpty()) {
                        if (texts.isNotEmpty()) history += PromptMessage("assistant", texts)
                    } else {
                        val calls = tools.mapIndexed { index, part ->
                            ToolCall(id = "call-$index-${part.name}", name = part.name, arguments = AgentToolCore.parseArguments(part.arguments))
                        }
                        history += PromptMessage("assistant", texts, toolCalls = calls)
                        tools.forEachIndexed { index, part ->
                            history += PromptMessage(
                                role = "tool",
                                texts = listOf(part.content),
                                toolCallId = calls[index].id,
                                toolName = part.name,
                            )
                        }
                    }
                }
            }
        }
        // 追加新 user 消息（挂链尾）——硬前提：失败即返可读错误（不白跑一场无处存档的活）
        val tailId = timeline.messages.lastOrNull()?.id
        val newUserMessageId = "su-$subagentId-" + UUID.randomUUID().toString().take(6)
        try {
            deps.messages.appendUser(subagentId, newUserMessageId, listOf(ChatMessagePart.Text(message)), parentId = tailId)
            deps.sessions.touch(subagentId)
        } catch (e: Throwable) {
            return err("消息追加失败：${e.message ?: e.javaClass.simpleName}")
        }

        val builder = SubagentPartsBuilder()
        val collector = com.mine.minechat.core.model.GenerationStatsCollector()
        // 续聊终稿消息 id 预生成（归属修正）：既是本轮回环的出生锚（孙代挂它名下），也是收尾落库的行 id。
        val replyId = "sa-$subagentId-" + UUID.randomUUID().toString().take(6)
        deps.live?.markRunning(subagentId)
        val seed = history + PromptMessage("user", listOf(message))
        var persisted = seed.size
        val onHistory: suspend (List<PromptMessage>) -> Unit = { h ->
            val fresh = h.drop(persisted)
            if (fresh.isNotEmpty()) builder.onStep(fresh)
            // 流式修复：步边界推送已收尾块（连续生长不清槽；增量缓冲成块清零）
            deps.live?.pushSteps(subagentId, builder.snapshot())
            persisted = h.size
        }
        // 收尾落库：usage/stats 必写（provider 不回 = 真实 0 值；与主聊天 persistReply 同口径）；
        // 落库失败浮出为报告尾注（不吞）。
        suspend fun persistTurn(finalText: String): String? = try {
            appendReply(subagentId, replyId, builder.finalParts(finalText), modelId, tailId, collector.usage(), collector.stats())
            null
        } catch (e: Throwable) {
            "（⚠ 落库失败：${e.message ?: e.javaClass.simpleName}——本报告未存档）"
        }

        val outcome = try {
            runner.run(
                TaskAgentSpec(
                    seed = seed,
                    wireModelId = model.wireId,
                    provider = model.provider,
                    tools = deps.childTools(
                        assistant.localTools.filter { it != AGENT_TOOL_ID },
                        childDepth = AgentToolCore.MAX_DEPTH, // 续聊不再往下派发（边界收敛）
                        maxDepth = AgentToolCore.MAX_DEPTH,
                    ),
                    maxSteps = AgentToolCore.MAX_STEPS,
                    extraBody = extraBody,
                    stats = collector,
                    onHistory = onHistory,
                    onTextDelta = { deps.live?.appendText(subagentId, it) },
                    onThinkingDelta = {
                        builder.onThinking(it)
                        deps.live?.appendReasoning(subagentId, it)
                    },
                    // 归属修正：续聊回环同款自报家门——孙代（续聊期间再派发）挂本子代理名下、锚 = 本轮终稿。
                    toolContext = AgentSessionContext(subagentId, replyId),
                ),
            )
        } catch (e: CancellationException) {
            finishQuietly(subagentId, replyId, builder.finalParts("❌ 已取消。"), modelId, tailId, collector.usage(), collector.stats())
            throw e
        } catch (e: Throwable) {
            finishQuietly(subagentId, replyId, builder.finalParts("❌ 子代理失败：${e.message ?: e.javaClass.simpleName}"), modelId, tailId, collector.usage(), collector.stats())
            throw e
        }
        deps.live?.markEnded(subagentId)

        return when (outcome) {
            is TaskAgentOutcome.Success -> {
                val report = outcome.result.text.trim()
                if (report.isEmpty()) {
                    val warn = persistTurn("❌ 子代理未产出内容。")
                    err("子代理未产出内容。${warn?.let { "\n$it" } ?: ""}")
                } else {
                    val warn = persistTurn(report)
                    ToolResultContent(AgentToolCore.frame(subagentId, report, outcome.result) + (warn?.let { "\n$it" } ?: ""))
                }
            }
            is TaskAgentOutcome.StepsExhausted -> {
                val warn = persistTurn("❌ 达到 ${AgentToolCore.MAX_STEPS} 步上限仍未收尾（本次无报告）。")
                err("子代理达到 ${AgentToolCore.MAX_STEPS} 步上限仍未收尾（本次无报告）。${warn?.let { "\n$it" } ?: ""}")
            }
            is TaskAgentOutcome.Failed -> {
                val warn = persistTurn("❌ 子代理失败：${outcome.reason}")
                err("子代理失败：${outcome.reason}${warn?.let { "\n$it" } ?: ""}")
            }
        }
    }

    private suspend fun appendReply(
        subagentId: String,
        replyId: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        tailId: String?,
        usage: com.mine.minechat.core.model.TokenUsage? = null,
        stats: com.mine.minechat.core.model.GenerationStats? = null,
    ) {
        if (parts.isEmpty()) return
        // 挂在最新 user 消息之后（续聊轮次各自一条 assistant，链式追加）；id 由调用方预生成（锚同源）
        deps.messages.appendAssistant(subagentId, replyId, parentId = tailId ?: "", parts = parts, modelId = modelId, usage = usage, stats = stats)
        deps.sessions.touch(subagentId)
    }

    private suspend fun finishQuietly(
        subagentId: String,
        replyId: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        tailId: String?,
        usage: com.mine.minechat.core.model.TokenUsage,
        stats: com.mine.minechat.core.model.GenerationStats?,
    ) {
        deps.live?.markEnded(subagentId)
        runCatching { appendReply(subagentId, replyId, parts, modelId, tailId, usage, stats) }
    }

    private fun err(message: String) = ToolResultContent("❌ $message", isError = true)

    companion object {
        const val TOOL_NAME = "agent_send"
    }
}
