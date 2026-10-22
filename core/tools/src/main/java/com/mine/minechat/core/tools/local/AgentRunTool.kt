package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.task.agent.TaskAgentOutcome
import com.mine.minechat.core.domain.task.agent.TaskAgentRunner
import com.mine.minechat.core.domain.task.agent.TaskAgentSpec
import com.mine.minechat.core.domain.tool.AGENT_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.SubagentMessage
import com.mine.minechat.core.model.SubagentSession
import com.mine.minechat.core.model.SubagentStatus
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * 子代理派发工具（任务代理 D10/D14 + 工具异步 T4 真会话化）：
 * `invoke` = 建一条**子代理会话行**（subagent.db，状态 running）→ 跑一次 [TaskAgentRunner] 回环
 * （tools = 父助手已勾组 − agent、maxSteps = [AgentToolCore.MAX_STEPS]）→ 历史逐请求增量落库 →
 * 收尾更新会话行（finalText/usage/status）→ 报告帧作为工具结果回主模型。
 *
 * 设计要点：深度闸 ≤3；子会话真·持久（transcript 可回放/可续聊）；模型 = 会话当前模型回退助手默认；
 * 审批：spawn 本身不敲闸，子代理内的危险工具照走同一 ToolApprovalGate。
 */
class AgentRunTool(
    private val deps: AgentToolDeps,
    private val depth: Int = 0,
    private val maxDepth: Int = AgentToolCore.MAX_DEPTH,
) : Tool {

    private val runner = TaskAgentRunner(deps.streams)
    private val backgroundJobs by lazy { AgentBackgroundJobs(deps) }

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "把一件可独立完成的事派给子代理执行：子代理有独立上下文窗口、看不到当前对话，" +
            "完成后交回书面报告（同时登记一条可回放的子代理会话）。" +
            "适合需要大量检索/阅读/分析而不想把过程塞进当前对话的任务。task 必须自包含（背景 + 目标 + 预期产出）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "task",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "要子代理独立完成的任务：自包含的背景 + 目标 + 预期产出（子代理看不到当前对话）")
                        },
                    )
                    put(
                        "description",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "3-5 词短标题（供 UI 列表/页面标题显示；缺省回退任务原文单行，不进模型上下文）")
                        },
                    )
                    put(
                        "model_id",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "指定子代理模型 id（缺省继承当前会话模型；派发后锁定不可改）")
                        },
                    )
                    put(
                        "background",
                        buildJsonObject {
                            put("type", "boolean")
                            put("description", "true = 后台运行：立即返回 jobId，完成时往本会话补一条助手消息通知（默认 false = 同步等报告）")
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("task") })
        },
        source = ToolSource.LOCAL,
        group = AGENT_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject): ToolResultContent {
        val task = arguments["task"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
            ?.trim().orEmpty()
        if (task.isEmpty()) return ToolResultContent("❌ 子代理任务为空（task 必填）。", isError = true)

        val sessionId = deps.selection.selectedSessionId.value
            ?: return ToolResultContent("❌ 子代理缺少会话上下文（无选中会话）。", isError = true)
        val session = deps.sessions.getById(sessionId)
            ?: return ToolResultContent("❌ 子代理缺少会话上下文（会话已删除）。", isError = true)
        val assistantId = deps.selection.currentAssistantId.value.ifBlank { session.assistantId }
        val assistant = deps.assistants.getById(assistantId)
            ?: return ToolResultContent("❌ 子代理缺少助手上下文（助手已删除）。", isError = true)

        // 模型三链：显式指定（派发即锁定）→ 会话模型 → 助手默认；description = 显示用短标题（不进模型）
        val description = arguments["description"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val modelId = arguments["model_id"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            ?: session.modelId?.takeIf { it.isNotBlank() }
            ?: assistant.modelId
        val model = when (val m = AgentToolCore.resolveModel(deps.models, deps.providers, modelId)) {
            is AgentModel.Unavailable -> return ToolResultContent("❌ 子代理模型不可用：${m.reason}", isError = true)
            is AgentModel.Ready -> m
        }

        // T4b 后台模式：立即回 jobId（完成时补助手消息通知；过程可在「子代理」面板回放）
        // 思考档位继承：与主聊天同一行代码构建 extraBody
        val extraBody = AgentToolCore.buildExtraBody(assistant, model.provider)
        val background = arguments["background"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false
        if (background) {
            val jobId = backgroundJobs.start(
                task = task,
                description = description,
                extraBody = extraBody,
                depth = depth,
                maxDepth = maxDepth,
                sessionId = sessionId,
                assistantLocalTools = assistant.localTools.filter { it != AGENT_TOOL_ID },
                assistantId = assistantId,
                modelId = modelId,
                wireId = model.wireId,
                provider = model.provider,
            ) ?: return ToolResultContent(
                "❌ 后台子代理已达上限（每会话最多 ${AgentBackgroundJobs.MAX_ACTIVE_PER_SESSION} 个活跃），等一个完成再派。",
                isError = true,
            )
            return ToolResultContent(
                "✅ 已后台启动子代理 $jobId（完成时会在本会话补一条通知；过程可在「子代理」面板查看）。",
            )
        }

        val childId = "sub-" + UUID.randomUUID().toString().take(8)
        val startedAt = System.currentTimeMillis()
        var row = SubagentSession(
            id = childId,
            parentSessionId = sessionId,
            depth = depth,
            task = task,
            description = description,
            status = SubagentStatus.RUNNING,
            modelId = modelId,
            providerId = model.provider.id,
            createdAt = startedAt,
        )
        runCatching { deps.subagents.create(row) }
        var seq = 0
        var persisted = 0
        val reasoning = StringBuilder()
        val onHistory: suspend (List<PromptMessage>) -> Unit = { history ->
            val fresh = history.drop(persisted)
            if (fresh.isNotEmpty()) {
                val rows = mutableListOf<SubagentMessage>()
                val thought = reasoning.toString().trim()
                if (thought.isNotEmpty()) {
                    rows += SubagentMessage(id = UUID.randomUUID().toString(), subagentId = childId, seq = seq++, role = "reasoning", text = thought)
                    reasoning.setLength(0)
                }
                rows += fresh.map { it.toSubagentMessage(childId, seq++) }
                runCatching { deps.subagents.appendMessages(rows) }
                deps.live?.clear(childId)
            }
            persisted = history.size
        }

        val outcome = try {
            runner.run(
                TaskAgentSpec(
                    seed = listOf(
                        PromptMessage("system", listOf(AgentToolCore.SYSTEM_PROMPT)),
                        PromptMessage("user", listOf(task)),
                    ),
                    wireModelId = model.wireId,
                    provider = model.provider,
                    tools = deps.childTools(
                        assistant.localTools.filter { it != AGENT_TOOL_ID },
                        childDepth = depth + 1,
                        maxDepth = maxDepth,
                    ),
                    maxSteps = AgentToolCore.MAX_STEPS,
                    extraBody = extraBody,
                    onHistory = onHistory,
                    onTextDelta = { deps.live?.appendText(childId, it) },
                    onThinkingDelta = { reasoning.append(it); deps.live?.appendReasoning(childId, it) },
                ),
            )
        } catch (e: CancellationException) {
            row = finishRow(row, SubagentStatus.CANCELLED, error = "已取消")
            throw e
        } catch (e: Throwable) {
            row = finishRow(row, SubagentStatus.FAILED, error = e.message ?: e.javaClass.simpleName)
            throw e
        }

        return when (outcome) {
            is TaskAgentOutcome.Success -> {
                val report = outcome.result.text.trim()
                if (report.isEmpty()) {
                    finishRow(row, SubagentStatus.FAILED, error = "子代理未产出内容。")
                    ToolResultContent("❌ 子代理未产出内容。", isError = true)
                } else {
                    runCatching {
                        val finalThought = reasoning.toString().trim()
                        if (finalThought.isNotEmpty()) {
                            runCatching { deps.subagents.appendMessages(listOf(SubagentMessage(id = UUID.randomUUID().toString(), subagentId = childId, seq = seq++, role = "reasoning", text = finalThought))) }
                        }
                        deps.subagents.appendMessages(listOf(reportMessage(childId, seq, report)))
                    }
                    finishRow(
                        row,
                        SubagentStatus.FINISHED,
                        finalText = report,
                        usage = outcome.result.usage,
                    )
                    ToolResultContent(AgentToolCore.frame(childId, report, outcome.result))
                }
            }
            is TaskAgentOutcome.StepsExhausted -> {
                finishRow(row, SubagentStatus.FAILED, error = "达到 ${AgentToolCore.MAX_STEPS} 步上限仍未收尾（本次无报告）。")
                ToolResultContent("❌ 子代理达到 ${AgentToolCore.MAX_STEPS} 步上限仍未收尾（本次无报告）。", isError = true)
            }
            is TaskAgentOutcome.Failed -> {
                finishRow(row, SubagentStatus.FAILED, error = outcome.reason)
                ToolResultContent("❌ 子代理失败：${outcome.reason}", isError = true)
            }
        }
    }

    /** 收尾：写终态 + 清理保留帽（失败吞掉——持久化是旁路，不能拖垮工具结果）。 */
    private suspend fun finishRow(
        row: SubagentSession,
        status: SubagentStatus,
        error: String? = null,
        finalText: String? = null,
        usage: com.mine.minechat.core.model.TokenUsage? = null,
    ): SubagentSession {
        deps.live?.clear(row.id)
        val finished = row.copy(
            status = status,
            finishedAt = System.currentTimeMillis(),
            error = error,
            finalText = finalText ?: row.finalText,
            usage = usage ?: row.usage,
        )
        runCatching {
            deps.subagents.update(finished)
            deps.subagents.prune(finished.parentSessionId, AgentToolCore.KEEP_SESSIONS)
        }
        return finished
    }

    companion object {
        const val TOOL_NAME = "agent_run"
    }
}

/** PromptMessage → 子会话消息（seq 由调用方递增）。 */
internal fun PromptMessage.toSubagentMessage(subagentId: String, seq: Int) = SubagentMessage(
    id = UUID.randomUUID().toString(),
    subagentId = subagentId,
    seq = seq,
    role = role,
    text = texts.joinToString("\n"),
    toolCallsJson = AgentToolCore.serializeToolCalls(toolCalls),
    toolCallId = toolCallId,
    toolName = toolName,
    createdAt = System.currentTimeMillis(),
)

/** 终稿报告 → 子会话里的 assistant 消息。 */
internal fun reportMessage(subagentId: String, seq: Int, text: String) = SubagentMessage(
    id = UUID.randomUUID().toString(),
    subagentId = subagentId,
    seq = seq,
    role = "assistant",
    text = text,
    createdAt = System.currentTimeMillis(),
)
