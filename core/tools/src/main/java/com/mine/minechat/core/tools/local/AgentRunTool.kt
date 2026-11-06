package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.tool.AGENT_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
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
                        "title",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "3-5 词短标题（供 UI 列表/页面标题显示；缺省回退任务原文前 24 字，不进模型上下文）")
                        },
                    )
                    put(
                        "model_id",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "指定子代理模型 id（缺省继承当前会话模型；之后可在子代理页切换）")
                        },
                    )
                    put(
                        "fork_parent",
                        buildJsonObject {
                            put("type", "boolean")
                            put("description", "携带父会话当前对话记录作背景（子代理默认看不到当前对话；适合「基于我们刚才聊的内容继续做」——自动截取最近约 8K 字符）")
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
        val task = arguments["task"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
            ?.trim().orEmpty()
        if (task.isEmpty()) return ToolResultContent("❌ 子代理任务为空（task 必填）。", isError = true)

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
            ?: session.modelId?.takeIf { it.isNotBlank() }
            ?: assistant.modelId
        AgentToolCore.modelError(deps.models, deps.providers, modelId)?.let {
            return ToolResultContent("❌ 子代理模型不可用：$it", isError = true)
        }

        // fork：携带父会话对话快照作背景（子代理默认看不到当前对话）
        val fork = arguments["fork_parent"]?.jsonPrimitive?.booleanOrNull ?: false
        val fullTask = if (fork) {
            val transcript = deps.messageRepo?.let { repo ->
                runCatching { renderForkTranscript(repo.getTimeline(sessionId).messages, FORK_MAX_CHARS) }.getOrNull()
            }.orEmpty()
            if (transcript.isBlank()) task else "[背景：父会话当前对话记录]\n$transcript\n\n[任务]\n$task"
        } else task

        val started = deps.backgroundJobs.start(
            task = fullTask,
            // 标题兜底用短任务原文（fullTask 带长背景会污染标题）
            title = title ?: task,
            sessionId = sessionId,
            assistantId = session.assistantId,
            modelId = modelId,
            originMessageId = call.replyId,
        )
        val jobId = when (started) {
            is AgentBackgroundJobs.StartOutcome.Started -> started.jobId
            AgentBackgroundJobs.StartOutcome.AtCapacity -> return ToolResultContent(
                "❌ 后台子代理已达上限（每会话最多 ${AgentBackgroundJobs.MAX_ACTIVE_PER_SESSION} 个活跃），等一个完成再派。",
                isError = true,
            )
            is AgentBackgroundJobs.StartOutcome.Failed -> return ToolResultContent(
                "❌ 子代理启动失败：${started.reason}",
                isError = true,
            )
        }
        return ToolResultContent(
            "✅ 已后台启动子代理 $jobId（不阻塞当前对话；完成后会收到一条带书面报告的通知，过程可在「子代理」面板查看）。",
        )
    }

    companion object {
        const val TOOL_NAME = "agent_run"
    }
}

// fork 背景上限：父会话快照最多带这么多字符（子代理上下文预算保护）。
internal const val FORK_MAX_CHARS = 8_000

// fork 背景渲染（纯函数 JVM 可测）：只取 user/assistant 的 Text 段按时间序渲染；超长截尾保最近。
internal fun renderForkTranscript(messages: List<com.mine.minechat.core.model.ChatMessage>, maxChars: Int): String {
    val lines = messages.mapNotNull { m ->
        val text = m.parts.filterIsInstance<com.mine.minechat.core.model.ChatMessagePart.Text>()
            .joinToString("") { it.content }.trim()
        if (text.isEmpty()) null else (if (m.role == com.mine.minechat.core.model.ChatRole.User) "【用户】" else "【助手】") + text
    }
    val all = lines.joinToString("\n")
    if (all.length <= maxChars) return all
    return "…（更早内容已截断）\n" + all.takeLast(maxChars)
}