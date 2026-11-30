package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.session.SessionTurnRequest
import com.mine.mio.core.domain.tool.AGENT_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.SessionType
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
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
// 所有子代理的运行状态来自内核。
fun agentControlTools(deps: AgentToolDeps): List<Tool> =
    listOf(AgentListTool(deps), AgentSendTool(deps), AgentInterruptTool(deps))

// 解析并校验「属于当前会话的子代理」；null = 不存在/不是子代理/不属于本会话（调用方给可读错误）。
private suspend fun ownedChild(deps: AgentToolDeps, agentId: String, parentSessionId: String): ChatSession? =
    deps.sessions.getById(agentId)
        ?.takeIf { it.sessionType == SessionType.SUBAGENT && it.parentSessionId == parentSessionId }

class AgentListTool(private val deps: AgentToolDeps) : Tool {

    override val definition = ToolDefinition(
        name = "agent_list",
        description = "列出当前会话最近 20 个子代理的 ID、名称与运行状态。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {})
        },
        source = ToolSource.LOCAL,
        group = AGENT_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val parent = call.sessionId.takeIf { it.isNotBlank() }
            ?: return ToolResultContent("❌ 缺少会话上下文。", isError = true)
        val children = deps.sessions.observeChildren(parent).first()
            .filter { it.sessionType == SessionType.SUBAGENT }
            .sortedByDescending { it.updatedAt }
        if (children.isEmpty()) return ToolResultContent("当前会话还没有子代理。")
        val lines = children.take(LIST_CAP).joinToString("\n") { c ->
            "· ${c.id}「${c.title}」${if (deps.turns?.isRunning(c.id) == true) "运行中" else "空闲"}"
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
        description = "向当前会话下的子代理发送后续指令。若子代理空闲，沿用其历史上下文继续执行；" +
            "若子代理正在运行，向其运行中队列注入插话纠偏指令并在下一步边界生效。" +
            "工具派发的子代理向父会话回报，自动化子会话的续聊结果保存在子会话。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "agent_id",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "目标子代理 ID")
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
                            put("description", "后续指令摘要，最多 60 字；可省略")
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("agent_id"); add("message") })
        },
        source = ToolSource.LOCAL,
        group = AGENT_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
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
        val parentConfig = call.runtimeConfig ?: call.workspaceConfig
        if (parentConfig != null) {
            val childConfig = checkNotNull(child.config) { "子代理配置缺失" }
            if (parentConfig.workenvId != childConfig.workenvId ||
                parentConfig.workspaceBindingId != childConfig.workspaceBindingId
            ) return ToolResultContent("RESOURCE_CHANGED: 子代理工作区与本次任务范围不一致，请在当前范围派遣新子代理。", isError = true)
        }
        val inputParts = listOf(ChatMessagePart.Text(message))
        val summaryNote = if (summary.isEmpty()) "" else "（摘要：$summary）"
        if (turns.isRunning(agentId)) {
            if (turns.steer(agentId, inputParts, preview = summary.ifEmpty { message.take(80) })) {
                return ToolResultContent("✅ 已向运行中的子代理「${child.title}」注入纠偏指令$summaryNote，将在下一步边界生效。")
            }
        }
        // 摘要先上实时卡（子代理页立刻可见这次发了什么；子代理开跑后被其输出自然接替）
        if (summary.isNotEmpty()) {
            deps.live?.pushSteps(agentId, listOf(ChatMessagePart.Text("📩 $summary")))
        }
        val accepted = turns.start(
            SessionTurnRequest(
                sessionId = agentId,
                context = call.context.continuation().copy(authority = call.context.authority?.delegate(), overrideConfig = null),
                parentContinuation = call.context.continuation(),
                input = inputParts,
                onDelta = { parts -> deps.live?.pushSteps(agentId, parts) },
                onFinished = { deps.live?.clear(agentId) },
            ),
        )
        if (!accepted) {
            deps.live?.clear(agentId)
            if (turns.steer(agentId, inputParts, preview = summary.ifEmpty { message.take(80) })) {
                return ToolResultContent("✅ 已向运行中的子代理「${child.title}」注入纠偏指令$summaryNote，将在下一步边界生效。")
            }
            return ToolResultContent("❌ 子代理「${child.title}」正在运行且当前不支持插话纠偏，请等待完成或先用 agent_interrupt 停止。", isError = true)
        }
        val destination = if (child.dispatchedByAutomation) "结果保存在子会话。" else "完成时会回报本会话。"
        return ToolResultContent("✅ 已把消息发给子代理「${child.title}」$summaryNote。$destination")
    }
}

class AgentInterruptTool(private val deps: AgentToolDeps) : Tool {

    override val definition = ToolDefinition(
        name = "agent_interrupt",
        description = "停止当前会话下指定子代理的运行；已空闲时不作变更。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "agent_id",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "目标子代理 ID")
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("agent_id") })
        },
        source = ToolSource.LOCAL,
        group = AGENT_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val parent = call.sessionId.takeIf { it.isNotBlank() }
            ?: return ToolResultContent("❌ 缺少会话上下文。", isError = true)
        val agentId = arguments["agent_id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (agentId.isEmpty()) return ToolResultContent("❌ 缺少参数 agent_id。", isError = true)
        val child = ownedChild(deps, agentId, parent)
            ?: return ToolResultContent("❌ 子代理不存在（id 不对、已删除或不属于当前会话）。", isError = true)
        val turns = deps.turns ?: return ToolResultContent("❌ 生成服务不可用。", isError = true)
        if (!turns.isRunning(agentId)) {
            return ToolResultContent("子代理「${child.title}」当前没有在跑，无需停止。")
        }
        turns.cancel(agentId)
        return ToolResultContent("✅ 已请求停止子代理「${child.title}」，终局会以中断回报。")
    }
}
