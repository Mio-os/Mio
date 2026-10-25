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
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * 子代理续聊工具（对齐 DSH send_message，方案 A 2026-10-25）：给一个已结束的子代理真会话
 * **投递**新消息——同步校验 + 后台续跑（与主聊天同一条生成管线），**立即回投递确认**。
 *
 * 新 user 消息由 SessionTurnService 落库（不在工具侧先写），因此满额/拒收不会留下孤儿任务行。
 * 只能对派发上下文会话名下、非运行中的子代理使用；续跑期间该子代理不再往下派发（agent 组已从
 * 子会话快照扣除）。
 */
class AgentSendTool(private val deps: AgentToolDeps) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "给一个已结束的子代理会话投递新消息让它继续干活（立即返回投递确认，不阻塞当前对话；" +
            "它会带着自己的历史在后台继续执行，新报告完成后自动收到通知）。" +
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
        val parentSessionId = session.parentSessionId ?: return err("$subagentId 不是子代理会话。")
        // 归属读派发上下文（生成期间切会话不误判）；回退全局选中仅保非生成直调面。
        val ambient = coroutineContext[AgentSessionContext]
        val currentSessionId = ambient?.sessionId
            ?: deps.selection.selectedSessionId.value
            ?: return err("缺少会话上下文（无选中会话）。")
        if (currentSessionId != parentSessionId) return err("该子代理不属于当前会话，无法续聊。")
        if (deps.live?.runningIds?.value?.contains(subagentId) == true) return err("子代理正在运行，等它结束后再发消息。")

        val timeline = deps.messages.getTimeline(subagentId)
        if (timeline.messages.isEmpty()) return err("子代理历史为空，无法续聊。")
        val parentSession = deps.sessions.getById(parentSessionId)
            ?: return err("父会话已删除，无法续聊。")
        if (deps.assistants.getById(parentSession.assistantId) == null) return err("助手已删除，无法续聊。")

        if (!deps.backgroundJobs.continueRun(subagentId, parentSessionId, message)) {
            return err("后台子代理已达上限（每会话最多 ${AgentBackgroundJobs.MAX_ACTIVE_PER_SESSION} 个活跃），等一个完成再发。")
        }
        return ToolResultContent(
            "✅ 已投递给子代理 $subagentId（不阻塞当前对话；它带着自己的历史在后台继续干活，新报告完成后会以通知送达，过程可在「子代理」面板查看）。",
        )
    }

    private fun err(message: String) = ToolResultContent("❌ $message", isError = true)

    companion object {
        const val TOOL_NAME = "agent_send"
    }
}