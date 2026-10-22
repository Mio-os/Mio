package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.task.agent.TaskAgentOutcome
import com.mine.minechat.core.domain.task.agent.TaskAgentRunner
import com.mine.minechat.core.domain.task.agent.TaskAgentSpec
import com.mine.minechat.core.domain.tool.AGENT_TOOL_ID
import com.mine.minechat.core.domain.tool.AgentSessionContext
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.PromptMessage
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
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * 子代理派发工具（真会话化 2026-10-22）：子代理 = **主库真会话**（parentSessionId 标记，不进侧边栏），
 * transcript = 主消息树（任务 = user 消息；整轮 = 收尾一条 assistant 消息的 parts，与主聊天同构）。
 * `background=true` 立即回 jobId；同步模式阻塞至报告。深度闸 ≤3；思考档位经 extraBody 继承。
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
            "完成后交回书面报告（过程登记为一条可回放的子代理会话）。" +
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
                            put("description", "true = 后台运行：立即返回 jobId，完成时往本会话补一条通知（默认 false = 同步等报告）")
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
        val childId = "sub-" + UUID.randomUUID().toString().take(8)
        val childGroups = assistant.localTools.filter { it != AGENT_TOOL_ID }

        // T4b 后台模式：立即回 jobId（收尾注入完成通知；过程可在「子代理」面板回放）
        val background = arguments["background"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false
        if (background) {
            val jobId = backgroundJobs.start(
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
                "✅ 已后台启动子代理 $jobId（完成时会在本会话补一条通知；过程可在「子代理」面板查看）。",
            )
        }

        // 同步模式：建真会话 → 跑回环（parts 累积 + 实时总线）→ 收尾一条 assistant 消息
        val store = SubagentRunStore(deps.sessions, deps.messages)
        // 建会话 = 硬前提：失败即返可读错误（不白跑一场无处存档的活——不静默吞）
        try {
            store.openChild(childId, sessionId, session.assistantId, modelId, description, task, ambient?.replyId)
        } catch (e: Throwable) {
            return ToolResultContent("❌ 子代理会话创建失败：${e.message ?: e.javaClass.simpleName}", isError = true)
        }
        val builder = SubagentPartsBuilder()
        val collector = com.mine.minechat.core.model.GenerationStatsCollector()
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
        // 落库失败浮出为报告尾注（不吞）。
        suspend fun persistTurn(finalText: String): String? = try {
            store.closeChild(childId, builder.finalParts(finalText), modelId, collector.usage(), collector.stats())
            null
        } catch (e: Throwable) {
            "（⚠ 落库失败：${e.message ?: e.javaClass.simpleName}——本报告与过程未存档）"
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
                    tools = deps.childTools(childGroups, childDepth = depth + 1, maxDepth = maxDepth),
                    maxSteps = AgentToolCore.MAX_STEPS,
                    extraBody = extraBody,
                    stats = collector,
                    onHistory = onHistory,
                    onTextDelta = { deps.live?.appendText(childId, it) },
                    onThinkingDelta = {
                        builder.onThinking(it)
                        deps.live?.appendReasoning(childId, it)
                    },
                    // 归属修正：子代理回环自报家门——孙代经此挂到 childId 名下（不再冒充主会话兄弟），
                    // 出生锚 = 本子代理终稿消息 "sa-<childId>"（行随消息存亡）。
                    toolContext = AgentSessionContext(childId, "sa-$childId"),
                ),
            )
        } catch (e: CancellationException) {
            closeQuietly(store, childId, builder.finalParts("❌ 已取消。"), modelId, collector.usage(), collector.stats())
            throw e
        } catch (e: Throwable) {
            closeQuietly(store, childId, builder.finalParts("❌ 子代理失败：${e.message ?: e.javaClass.simpleName}"), modelId, collector.usage(), collector.stats())
            throw e
        }
        deps.live?.markEnded(childId)

        return when (outcome) {
            is TaskAgentOutcome.Success -> {
                val report = outcome.result.text.trim()
                if (report.isEmpty()) {
                    val warn = persistTurn("❌ 子代理未产出内容。")
                    ToolResultContent("❌ 子代理未产出内容。${warn?.let { "\n$it" } ?: ""}", isError = true)
                } else {
                    val warn = persistTurn(report)
                    ToolResultContent(AgentToolCore.frame(childId, report, outcome.result) + (warn?.let { "\n$it" } ?: ""))
                }
            }
            is TaskAgentOutcome.StepsExhausted -> {
                val warn = persistTurn("❌ 达到 ${AgentToolCore.MAX_STEPS} 步上限仍未收尾（本次无报告）。")
                ToolResultContent("❌ 子代理达到 ${AgentToolCore.MAX_STEPS} 步上限仍未收尾（本次无报告）。${warn?.let { "\n$it" } ?: ""}", isError = true)
            }
            is TaskAgentOutcome.Failed -> {
                val warn = persistTurn("❌ 子代理失败：${outcome.reason}")
                ToolResultContent("❌ 子代理失败：${outcome.reason}${warn?.let { "\n$it" } ?: ""}", isError = true)
            }
        }
    }

    private suspend fun closeQuietly(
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
        const val TOOL_NAME = "agent_run"
    }
}
