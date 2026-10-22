package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.task.agent.TaskAgentOutcome
import com.mine.minechat.core.domain.task.agent.TaskAgentRunner
import com.mine.minechat.core.domain.task.agent.TaskAgentSpec
import com.mine.minechat.core.domain.tool.AGENT_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.SubagentMessage
import com.mine.minechat.core.model.SubagentStatus
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * 子代理续聊工具（T4 续聊，对齐 DSH 本地子会话的 `send_message`）：给一个已结束的子代理会话
 * 追加一条 user 消息 → 用**存库的完整历史**重建上下文继续跑 → 报告帧回主模型。
 * 同步语义（与 run 一致）；只能对「当前父会话名下、非运行中」的子代理使用。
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
                    put("subagent_id", prop("子代理会话 id（报告帧里的 sub-xxxxxxxx）"))
                    put("message", prop("要追加给子代理的消息（自包含；它会带着自己的历史继续干活）"))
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

        val row = deps.subagents.getById(subagentId)
            ?: return err("未找到子代理会话 $subagentId（可能已被清理，或属于其他进程）。")
        if (row.status == SubagentStatus.RUNNING) return err("子代理正在运行，等它结束后再发消息。")
        val currentSessionId = deps.selection.selectedSessionId.value
            ?: return err("缺少会话上下文（无选中会话）。")
        if (currentSessionId != row.parentSessionId) return err("该子代理不属于当前会话，无法续聊。")
        val parentSession = deps.sessions.getById(row.parentSessionId)
            ?: return err("父会话已删除，无法续聊。")
        val assistantId = deps.selection.currentAssistantId.value.ifBlank { parentSession.assistantId }
        val assistant = deps.assistants.getById(assistantId)
            ?: return err("助手已删除，无法续聊。")
        val modelId = row.modelId?.takeIf { it.isNotBlank() } ?: assistant.modelId
        val model = when (val m = AgentToolCore.resolveModel(deps.models, deps.providers, modelId)) {
            is AgentModel.Unavailable -> return err("子代理模型不可用：${m.reason}")
            is AgentModel.Ready -> m
        }

        val extraBody = AgentToolCore.buildExtraBody(assistant, model.provider)
        val messages = deps.subagents.getMessages(subagentId)
        if (messages.isEmpty()) return err("子代理历史为空，无法续聊。")
        val lastSeq = messages.last().seq
        runCatching {
            deps.subagents.appendMessages(
                listOf(
                    SubagentMessage(
                        id = UUID.randomUUID().toString(),
                        subagentId = subagentId,
                        seq = lastSeq + 1,
                        role = "user",
                        text = message,
                        createdAt = System.currentTimeMillis(),
                    ),
                ),
            )
            // 运行态标记（UI 可显示 running；失败吞掉不阻断）
            deps.subagents.update(row.copy(status = SubagentStatus.RUNNING, error = null, finishedAt = null))
        }

        val history = messages.map { it.toPromptMessage() } + PromptMessage("user", listOf(message))
        var seq = lastSeq + 2
        var persisted = history.size
        val reasoning = StringBuilder()
        val onHistory: suspend (List<PromptMessage>) -> Unit = { h ->
            val fresh = h.drop(persisted)
            if (fresh.isNotEmpty()) {
                val rows = mutableListOf<SubagentMessage>()
                val thought = reasoning.toString().trim()
                if (thought.isNotEmpty()) {
                    rows += SubagentMessage(id = UUID.randomUUID().toString(), subagentId = subagentId, seq = seq++, role = "reasoning", text = thought)
                    reasoning.setLength(0)
                }
                rows += fresh.map { it.toSubagentMessage(subagentId, seq++) }
                runCatching { deps.subagents.appendMessages(rows) }
                deps.live?.clear(subagentId)
            }
            persisted = h.size
        }

        val outcome = try {
            runner.run(
                TaskAgentSpec(
                    seed = history,
                    wireModelId = model.wireId,
                    provider = model.provider,
                    tools = deps.childTools(
                        assistant.localTools.filter { it != AGENT_TOOL_ID },
                        childDepth = row.depth + 1,
                        maxDepth = AgentToolCore.MAX_DEPTH,
                    ),
                    maxSteps = AgentToolCore.MAX_STEPS,
                    extraBody = extraBody,
                    onHistory = onHistory,
                    onTextDelta = { deps.live?.appendText(subagentId, it) },
                    onThinkingDelta = { reasoning.append(it); deps.live?.appendReasoning(subagentId, it) },
                ),
            )
        } catch (e: CancellationException) {
            finish(subagentId, SubagentStatus.CANCELLED, error = "已取消")
            throw e
        } catch (e: Throwable) {
            finish(subagentId, SubagentStatus.FAILED, error = e.message ?: e.javaClass.simpleName)
            throw e
        }

        return when (outcome) {
            is TaskAgentOutcome.Success -> {
                val report = outcome.result.text.trim()
                if (report.isEmpty()) {
                    finish(subagentId, SubagentStatus.FAILED, error = "子代理未产出内容。")
                    err("子代理未产出内容。")
                } else {
                    val finalThought = reasoning.toString().trim()
                    if (finalThought.isNotEmpty()) {
                        runCatching { deps.subagents.appendMessages(listOf(SubagentMessage(id = UUID.randomUUID().toString(), subagentId = subagentId, seq = seq++, role = "reasoning", text = finalThought))) }
                    }
                    runCatching { deps.subagents.appendMessages(listOf(reportMessage(subagentId, seq, report))) }
                    finish(
                        subagentId,
                        SubagentStatus.FINISHED,
                        finalText = report,
                        usage = plus(row.usage, outcome.result.usage),
                    )
                    ToolResultContent(AgentToolCore.frame(subagentId, report, outcome.result))
                }
            }
            is TaskAgentOutcome.StepsExhausted -> {
                finish(subagentId, SubagentStatus.FAILED, error = "达到 ${AgentToolCore.MAX_STEPS} 步上限仍未收尾（本次无报告）。")
                err("子代理达到 ${AgentToolCore.MAX_STEPS} 步上限仍未收尾（本次无报告）。")
            }
            is TaskAgentOutcome.Failed -> {
                finish(subagentId, SubagentStatus.FAILED, error = outcome.reason)
                err("子代理失败：${outcome.reason}")
            }
        }
    }

    private suspend fun finish(
        subagentId: String,
        status: SubagentStatus,
        error: String? = null,
        finalText: String? = null,
        usage: TokenUsage? = null,
    ) {
        deps.live?.clear(subagentId)
        val row = deps.subagents.getById(subagentId) ?: return
        runCatching {
            deps.subagents.update(
                row.copy(
                    status = status,
                    finishedAt = System.currentTimeMillis(),
                    error = error,
                    finalText = finalText ?: row.finalText,
                    usage = usage ?: row.usage,
                ),
            )
        }
    }

    private fun plus(base: TokenUsage?, add: TokenUsage?): TokenUsage? {
        if (base == null) return add
        if (add == null) return base
        return TokenUsage(
            promptTokens = base.promptTokens + add.promptTokens,
            cachedTokens = base.cachedTokens + add.cachedTokens,
            completionTokens = base.completionTokens + add.completionTokens,
        )
    }

    private fun err(message: String) = ToolResultContent("❌ $message", isError = true)

    private fun prop(description: String) = buildJsonObject {
        put("type", "string")
        put("description", description)
    }

    companion object {
        const val TOOL_NAME = "agent_send"
    }
}

/** 子会话消息 → PromptMessage（续聊重建历史；工具调用 JSON 坏则丢调用、保文本）。 */
internal fun SubagentMessage.toPromptMessage() = PromptMessage(
    role = role,
    texts = listOf(text),
    toolCalls = AgentToolCore.parseToolCalls(toolCallsJson),
    toolCallId = toolCallId,
    toolName = toolName,
)
