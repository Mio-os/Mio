package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.session.SessionTurnRequest
import com.mine.minechat.core.domain.tool.AGENT_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.SessionType
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// 子代理控制面三件（#72 M2）：agent_list / agent_send / agent_interrupt。
// 把后台中心已有的用户能力交给模型本人：观察（列子代理与运行态）、续话（追问同一个子代理，上下文不丢）、止损（停掉在飞子代理）。
// 运行态真相源 = SubagentLiveBus.runningIds（agent_run 与 agent_send 的起停都过它）。
fun agentControlTools(deps: AgentToolDeps): List<Tool> =
    listOf(AgentListTool(deps), AgentSendTool(deps), AgentInterruptTool(deps))

// 解析并校验「属于当前会话的子代理」；null = 不存在/不是子代理/不属于本会话（调用方给可读错误）。
private suspend fun ownedChild(deps: AgentToolDeps, agentId: String, parentSessionId: String): ChatSession? =
    deps.sessions.getById(agentId)
        ?.takeIf { it.sessionType == SessionType.SUBAGENT && it.parentSessionId == parentSessionId }

class AgentListTool(private val deps: AgentToolDeps) : Tool {

    override val definition = ToolDefinition(
        name = "agent_list",
        description = "列出当前会话的全部子代理及其运行状态（运行中/空闲）。" +
            "agent_send / agent_interrupt 用返回里的 id 指定子代理。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {})
        },
        source = ToolSource.LOCAL,
        group = AGENT_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val parent = call.sessionId.takeIf { it.isNotBlank() }
            ?: return ToolResultContent("❌ 缺少会话上下文。", isError = true)
        val children = deps.sessions.observeChildren(parent).first()
            .filter { it.sessionType == SessionType.SUBAGENT }
            .sortedByDescending { it.updatedAt }
        if (children.isEmpty()) return ToolResultContent("当前会话还没有子代理。")
        val running = deps.live?.runningIds?.value ?: emptySet()
        val lines = children.take(LIST_CAP).joinToString("\n") { c ->
            "· ${c.id}「${c.title}」${if (c.id in running) "运行中" else "空闲"}"
        }
        val more = if (children.size > LIST_CAP) "\n（共 ${children.size} 个，仅列最近 $LIST_CAP 个）" else ""
        return ToolResultContent("当前会话的子代理（${children.size} 个）：\n$lines$more")
    }

    companion object {
        const val LIST_CAP = 20
    }
}

class AgentSendTool(private val deps: AgentToolDeps) : Tool {

    override val definition = ToolDefinition(
        name = "agent_send",
        description = "给一个已存在的子代理发后续消息（追问 / 补充指令 / 让它继续做）。" +
            "子代理带着原有上下文处理，完成后照常回报告到本会话。" +
            "只能发给空闲的子代理；在跑的先等它完成或用 agent_interrupt 停止。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "agent_id",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "目标子代理 id（agent_list 或 agent_run 返回的 id）")
                        },
                    )
                    put(
                        "message",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "要发给子代理的消息（自包含；子代理看得到它自己的历史）")
                        },
                    )
                    put(
                        "summary",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "这条补充指令的简短摘要（≤60 字，子代理页实时展示用；可省略）")
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("agent_id"); add("message") })
        },
        source = ToolSource.LOCAL,
        group = AGENT_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val parent = call.sessionId.takeIf { it.isNotBlank() }
            ?: return ToolResultContent("❌ 缺少会话上下文。", isError = true)
        val agentId = arguments["agent_id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (agentId.isEmpty()) return ToolResultContent("❌ 缺少参数 agent_id。", isError = true)
        val message = arguments["message"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (message.isEmpty()) return ToolResultContent("❌ 缺少参数 message。", isError = true)
        val summary = arguments["summary"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (summary.length > 60) {
            return ToolResultContent("❌ summary 太长（${summary.length} 字，上限 60）。", isError = true)
        }
        val turns = deps.turns ?: return ToolResultContent("❌ 生成服务不可用。", isError = true)
        val child = ownedChild(deps, agentId, parent)
            ?: return ToolResultContent("❌ 子代理不存在（id 不对、已删除或不属于当前会话）。", isError = true)
        if (deps.live?.runningIds?.value?.contains(agentId) == true) {
            return ToolResultContent("❌ 子代理「${child.title}」还在运行中，等它完成或先用 agent_interrupt 停止。", isError = true)
        }
        val parentConfig = call.runtimeConfig ?: call.workspaceConfig
        if (parentConfig != null) {
            val childConfig = checkNotNull(child.config) { "子代理配置缺失" }
            if (parentConfig.workenvId != childConfig.workenvId ||
                parentConfig.workspaceBindingId != childConfig.workspaceBindingId
            ) return ToolResultContent("RESOURCE_CHANGED: 子代理工作区与本次任务范围不一致，请在当前范围派遣新子代理。", isError = true)
        }
        deps.live?.markRunning(agentId)
        // 摘要先上实时卡（子代理页立刻可见这次发了什么；子代理开跑后被其输出自然接替）
        if (summary.isNotEmpty()) {
            deps.live?.pushSteps(agentId, listOf(ChatMessagePart.Text("📩 $summary")))
        }
        val accepted = turns.start(
            SessionTurnRequest(
                sessionId = agentId,
                context = call.context.continuation().copy(authority = call.context.authority?.delegate(), overrideConfig = null),
                parentContinuation = call.context.continuation(),
                input = listOf(ChatMessagePart.Text(message)),
                onDelta = { parts -> deps.live?.pushSteps(agentId, parts) },
                onFinished = { deps.live?.markEnded(agentId) },
            ),
        )
        if (!accepted) {
            deps.live?.markEnded(agentId)
            return ToolResultContent("❌ 续话被拒收（子会话已在运行）。", isError = true)
        }
        val summaryNote = if (summary.isEmpty()) "" else "（摘要：$summary）"
        return ToolResultContent("✅ 已把消息发给子代理「${child.title}」$summaryNote，它会在完成时回报本会话。")
    }
}

class AgentInterruptTool(private val deps: AgentToolDeps) : Tool {

    override val definition = ToolDefinition(
        name = "agent_interrupt",
        description = "停止一个正在运行的子代理（任务已失效 / 方向错了时止损，不再烧 token）。已空闲的子代理无需停止。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "agent_id",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "目标子代理 id（agent_list 或 agent_run 返回的 id）")
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("agent_id") })
        },
        source = ToolSource.LOCAL,
        group = AGENT_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val parent = call.sessionId.takeIf { it.isNotBlank() }
            ?: return ToolResultContent("❌ 缺少会话上下文。", isError = true)
        val agentId = arguments["agent_id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (agentId.isEmpty()) return ToolResultContent("❌ 缺少参数 agent_id。", isError = true)
        val child = ownedChild(deps, agentId, parent)
            ?: return ToolResultContent("❌ 子代理不存在（id 不对、已删除或不属于当前会话）。", isError = true)
        if (deps.live?.runningIds?.value?.contains(agentId) != true) {
            return ToolResultContent("子代理「${child.title}」当前没有在跑，无需停止。")
        }
        val turns = deps.turns ?: return ToolResultContent("❌ 生成服务不可用。", isError = true)
        turns.cancel(agentId)
        return ToolResultContent("✅ 已请求停止子代理「${child.title}」，终局会以中断回报。")
    }
}