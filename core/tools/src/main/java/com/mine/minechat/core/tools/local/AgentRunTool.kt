package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.tool.AGENT_TOOL_ID
import com.mine.minechat.core.domain.tool.AgentSessionContext
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlin.coroutines.coroutineContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * 子代理派发工具（**纯后台化 2026-10-22，用户拍板对齐 DSH**：同步路径整删——子代理的本分是后台
 * 找东西，主聊天生成永不为它阻塞；前台"现在就要"的东西归秒级工具〔search_knowledge/memory 等〕）：
 * agent_run 单件 + AGENT_TOOL_ID 组；invoke = 同步校验（可读错误）→ 建后台子代理（[AgentBackgroundJobs]
 * 进程级 scope 跑回环）→ **立即回 jobId**；报告完成后经 AgentEvent 以**报告帧通知**送达父会话
 * （可见且空闲自动拉起一轮，忙则排队合并）；过程与流式随时在「子代理」面板可看。
 * 归属与出生锚随 [AgentSessionContext]（2026-10-22 归属修正）；深度闸 ≤3 不变；每会话活跃上限 5。
 */
class AgentRunTool(
    private val deps: AgentToolDeps,
    private val depth: Int = 0,
    private val maxDepth: Int = AgentToolCore.MAX_DEPTH,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "把一件可独立完成的事派给子代理在后台执行：立即返回子代理 id（不阻塞当前对话），" +
            "子代理有独立上下文窗口、看不到当前对话，跑完交回书面报告（完成时自动在本会话收到一条带报告的通知，" +
            "过程可在「子代理」面板查看）。适合需要大量检索/阅读/分析的长任务。task 必须自包含（背景 + 目标 + 预期产出）。" +
            "派出后你可以继续做别的或先收尾本轮，不必等待。",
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

        // 归属修正（2026-10-22）：父归属从**派发上下文**读（谁在跑这轮生成就挂谁名下），不再读
        // 全局选中——生成跨会话存活期间用户切会话不再串台；孙代经子代理回环的 toolContext
        // 自然挂到子代理名下。回退全局选中仅保非生成直调面（测试），并留哨兵日志。
        val ambient = coroutineContext[AgentSessionContext]
        val sessionId = ambient?.sessionId
            ?: deps.selection.selectedSessionId.value.also {
                com.mine.minechat.core.model.log.MineLog.w("Subagent", "agent_run 无派发上下文，回退全局选中（归属可能错位）")
            }
            ?: return ToolResultContent("❌ 子代理缺少会话上下文（无选中会话）。", isError = true)
        val session = deps.sessions.getById(sessionId)
            ?: return ToolResultContent("❌ 子代理缺少会话上下文（会话已删除）。", isError = true)
        // 助手取会话行（真源）：会话归属哪个助手就带哪个助手的勾组与思考配置，不看全局选中
        val assistant = deps.assistants.getById(session.assistantId)
            ?: return ToolResultContent("❌ 子代理缺少助手上下文（助手已删除）。", isError = true)

        val description = arguments["description"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val modelId = arguments["model_id"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            ?: session.modelId?.takeIf { it.isNotBlank() }
            ?: assistant.modelId
        val model = when (val m = AgentToolCore.resolveModel(deps.models, deps.providers, modelId)) {
            is AgentModel.Unavailable -> return ToolResultContent("❌ 子代理模型不可用：${m.reason}", isError = true)
            is AgentModel.Ready -> m
        }
        val extraBody = AgentToolCore.buildExtraBody(assistant, model.provider)
        val childGroups = assistant.localTools.filter { it != AGENT_TOOL_ID }

        val jobId = deps.backgroundJobs.start(
            task = task,
            description = description,
            extraBody = extraBody,
            depth = depth,
            maxDepth = maxDepth,
            sessionId = sessionId,
            assistantId = session.assistantId,
            childGroups = childGroups,
            modelId = modelId,
            wireId = model.wireId,
            provider = model.provider,
            originMessageId = ambient?.replyId,
        ) ?: return ToolResultContent(
            "❌ 后台子代理已达上限（每会话最多 ${AgentBackgroundJobs.MAX_ACTIVE_PER_SESSION} 个活跃），等一个完成再派。",
            isError = true,
        )
        return ToolResultContent(
            "✅ 已后台启动子代理 $jobId（不阻塞当前对话；完成后会收到一条带书面报告的通知，过程可在「子代理」面板查看）。",
        )
    }

    companion object {
        const val TOOL_NAME = "agent_run"
    }
}
