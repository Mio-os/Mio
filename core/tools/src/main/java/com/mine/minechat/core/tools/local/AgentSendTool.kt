package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.tool.AGENT_TOOL_ID
import com.mine.minechat.core.domain.tool.AgentSessionContext
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * 子代理续聊工具（**纯后台化 2026-10-22，对齐 DSH send_message**）：给一个已结束的子代理真会话
 * **投递**新消息——同步校验（可读错误）+ 新 user 消息落库 + [AgentBackgroundJobs.continue] 后台续跑，
 * **立即回投递确认**（不阻塞当前对话）；新报告完成时以报告帧通知送达父会话。只能对派发上下文会话
 * 名下、非运行中的子代理使用。续跑期间该子代理自己不再往下派发（边界收敛）。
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
        if (session.parentSessionId == null) return err("$subagentId 不是子代理会话。")
        // 归属修正（2026-10-22）：守卫读**派发上下文**（发起这轮生成的会话），生成期间切会话不再误判；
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
                            com.mine.minechat.core.model.ToolCall(
                                id = "call-$index-${part.name}",
                                name = part.name,
                                arguments = AgentToolCore.parseArguments(part.arguments),
                            )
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

        // 续跑终稿消息 id 预生成（归属修正）：既是本轮出生锚（续跑期间再派孙代挂它名下），也是收尾落库的行 id
        val replyId = "sa-$subagentId-" + UUID.randomUUID().toString().take(6)
        val accepted = deps.backgroundJobs.continueRun(
            subagentId = subagentId,
            parentSessionId = parentSessionId,
            seed = history + PromptMessage("user", listOf(message)),
            tailId = tailId,
            replyId = replyId,
            wireId = model.wireId,
            provider = model.provider,
            extraBody = extraBody,
            childGroups = assistant.localTools.filter { it != AGENT_TOOL_ID },
            modelId = modelId,
        )
        if (!accepted) {
            // 满额撤回刚追加的 user 行（不留一条永远没人接的任务行），转可读错误
            runCatching { deps.messages.delete(newUserMessageId) }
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
