package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.session.AgentConfigResolver
import com.mine.mio.core.domain.session.SubagentSettlement
import com.mine.mio.core.domain.tool.AGENT_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// 子代理派发工具 agent_run：同步校验（可读错误）→ 建后台子代理（真会话行）→ 立即回 jobId。
// 子代理生成走普通会话管线（SessionTurnService），完成后经 AgentEvent 把报告送回直接父会话；
// 每会话活跃上限 5。
class AgentRunTool(private val deps: AgentToolDeps) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "后台派遣子代理完成任务，立即返回子代理 ID，完成后自动向本会话回报。" +
            "默认使用独立上下文；fork_parent=true 时携带父会话近期记录。" +
            "当最终答复需要这份结果，或用户明确要求等齐后汇总时，对每个必需的派遣设置 require_result=true。" +
            "等待期间可继续做其他工作或报告进度，收到所有必需结果后再汇总，分别说明失败和已停止的任务。普通后台派遣可先收尾。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("require_result", buildJsonObject {
                        put("type", "boolean")
                        put("description", "本轮最终答复需要读取这次子执行的结算结果时设为 true，默认 false。")
                    })
                    put(
                        "task",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "任务目标与预期产出；未携带父会话记录时须提供必要背景")
                        },
                    )
                    put(
                        "title",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "简短任务标题；省略时取任务前 24 字")
                        },
                    )
                    put(
                        "model_id",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "子代理模型 ID；默认继承当前会话模型")
                        },
                    )
                    put(
                        "fork_parent",
                        buildJsonObject {
                            put("type", "boolean")
                            put("description", "是否携带父会话近期记录作为背景，默认 false")
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("task") })
        },
        source = ToolSource.LOCAL,
        group = AGENT_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val task = arguments["task"]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
            ?.trim().orEmpty()
        if (task.isEmpty()) return ToolResultContent("❌ 子代理任务为空（task 必填）。", isError = true)
        val requireResult = arguments["require_result"]?.let { value ->
            (value as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
                ?: return ToolResultContent("❌ require_result 须为布尔值 true 或 false。", isError = true)
        } ?: false
        if (requireResult && !call.acceptsRequiredReceipts) {
            return ToolResultContent("❌ 当前执行不支持等齐子代理报告。此次派遣未启动。", isError = true)
        }

        // 父归属读调用身份（谁在跑这轮生成就挂谁名下）；出生锚 = 本轮终稿行
        val sessionId = call.sessionId.takeIf { it.isNotBlank() }
            ?: return ToolResultContent("❌ 子代理缺少会话上下文（无选中会话）。", isError = true)
        val session = deps.sessions.getById(sessionId)
            ?: return ToolResultContent("❌ 子代理缺少会话上下文（会话已删除）。", isError = true)
        if (session.depth >= AgentToolCore.MAX_DEPTH) {
            return ToolResultContent(
                "❌ 子代理深度已达上限（最多 ${AgentToolCore.MAX_DEPTH} 层），不能再派发。",
                isError = true,
            )
        }
        val assistant = deps.assistants.getById(session.assistantId)
            ?: return ToolResultContent("❌ 子代理缺少助手上下文（助手已删除）。", isError = true)

        val title = arguments["title"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val modelId = arguments["model_id"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            ?: (call.runtimeConfig ?: AgentConfigResolver.forSession(session, assistant)).chatModelId
        AgentToolCore.modelError(deps.models, deps.providers, modelId)?.let {
            return ToolResultContent("❌ 子代理模型不可用：$it", isError = true)
        }

        // fork：真 fork——父会话最近窗口（预算 FORK_MAX_CHARS，切口对齐轮边界）按消息树结构拷进子会话
        val fork = arguments["fork_parent"]?.jsonPrimitive?.booleanOrNull ?: false
        val forkIds = if (fork) {
            deps.messageRepo?.let { repo ->
                runCatching { forkWindowIds(repo.getTimeline(sessionId).messages, FORK_MAX_CHARS) }.getOrNull()
            }.orEmpty()
        } else {
            emptyList()
        }

        val started = deps.backgroundJobs.start(
            parentContext = call.context,
            parentConfig = call.runtimeConfig ?: call.workspaceConfig,
            task = task,
            title = title ?: task,
            sessionId = sessionId,
            assistantId = session.assistantId,
            modelId = modelId,
            originMessageId = call.replyId,
            forkSourceSessionId = sessionId.takeIf { forkIds.isNotEmpty() },
            forkMessageIds = forkIds,
            requireResult = requireResult,
        )
        return when (started) {
            is AgentBackgroundJobs.StartOutcome.Started -> {
                val jobId = started.jobId
                if (requireResult) {
                    ToolResultContent(
                        "✅ 已后台启动子代理 $jobId。本轮将收到这次执行的报告，读到结果后再完成最终答复。",
                        requiredReceiptId = SubagentSettlement.receiptId(jobId, started.executionId),
                    )
                } else {
                    ToolResultContent("✅ 已后台启动子代理 $jobId（不阻塞当前对话；完成后会收到一条带书面报告的通知，过程可在「子代理」面板查看）。")
                }
            }
            AgentBackgroundJobs.StartOutcome.AtCapacity -> ToolResultContent(
                "❌ 后台子代理已达上限（每会话最多 ${AgentBackgroundJobs.MAX_ACTIVE_PER_SESSION} 个活跃），等一个完成再派。",
                isError = true,
            )
            is AgentBackgroundJobs.StartOutcome.Failed -> ToolResultContent(
                "❌ 子代理启动失败：${started.reason}",
                isError = true,
            )
        }
    }

    companion object {
        const val TOOL_NAME = "agent_run"
    }
}

// fork 窗口字符预算：父会话最近对话的拷贝上限（保尾弃头，切口对齐轮边界）。
internal const val FORK_MAX_CHARS = 8_000
