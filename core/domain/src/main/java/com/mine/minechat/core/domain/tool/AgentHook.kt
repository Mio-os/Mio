package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.ToolResultContent
import kotlinx.serialization.json.JsonObject

/**
 * 四闸事件面（P3·T3.1）：同步监听器链，**fail-closed**。
 *
 * 为什么放在 domain：循环（core:agent）、工具管道（core:tools）、内核都用同一份契约，
 * 而实现（审批 / 审计 / 出口策略）由消费者注册——加能力不改 feature。
 *
 * 纪律：
 * - 监听器**按注册顺序**调用；`preStep/request/toolPre` 取第一个非 Allow 的决策（先拒绝者赢）；
 * - 监听器不得吞 `CancellationException`；
 * - 默认 [AgentHookBus.EMPTY] = 全部放行（回归测试零影响）。
 */
interface AgentHook {

    /** `agent/pre-step`：进入一步之前；可拒绝（本轮以失败收尾）。 */
    suspend fun onPreStep(step: Int, messages: List<PromptMessage>): PreStepDecision =
        PreStepDecision.Allow

    /** `agent/request`：发模型请求之前；可阻断。 */
    suspend fun onRequest(step: Int, model: String?): RequestDecision = RequestDecision.Allow

    /** `tools/pre-execute`：null = 不表态（交给后续监听器）；非 null = 最终裁决。 */
    suspend fun onToolPreExecute(call: ToolCallContext): ToolGateDecision? = null

    /** `tools/post-execute`：null = 保持原结果；非 null = 替换出口内容。 */
    suspend fun onToolPostExecute(call: ToolCallContext, result: ToolResultContent): ToolResultContent? = null
}

/** 一次工具调用的身份（审批/审计/作用域共用）。 */
data class ToolCallContext(
    val tool: Tool,
    val name: String,
    val arguments: JsonObject,
    /** 派发上下文里的会话 id（无上下文 = null）。 */
    val sessionId: String?,
)

sealed class PreStepDecision {
    object Allow : PreStepDecision()
    data class Reject(val reason: String) : PreStepDecision()
}

sealed class RequestDecision {
    object Allow : RequestDecision()
    data class Block(val reason: String) : RequestDecision()
}

sealed class ToolGateDecision {
    object Allow : ToolGateDecision()
    data class Deny(val reason: String) : ToolGateDecision()
}

class AgentHookBus(private val hooks: List<AgentHook>) {

    suspend fun preStep(step: Int, messages: List<PromptMessage>): PreStepDecision {
        hooks.forEach { hook ->
            val decision = hook.onPreStep(step, messages)
            if (decision !is PreStepDecision.Allow) return decision
        }
        return PreStepDecision.Allow
    }

    suspend fun request(step: Int, model: String?): RequestDecision {
        hooks.forEach { hook ->
            val decision = hook.onRequest(step, model)
            if (decision !is RequestDecision.Allow) return decision
        }
        return RequestDecision.Allow
    }

    /** 第一个表态的监听器赢；全不表态 = null（调用方按工具策略 fail-closed）。 */
    suspend fun toolPreExecute(call: ToolCallContext): ToolGateDecision? {
        hooks.forEach { hook -> hook.onToolPreExecute(call)?.let { return it } }
        return null
    }

    /** 第一个替换结果生效（后续仍可再看？v1：替换后短路，避免多处改写互相打架）。 */
    suspend fun toolPostExecute(call: ToolCallContext, result: ToolResultContent): ToolResultContent {
        hooks.forEach { hook -> hook.onToolPostExecute(call, result)?.let { return it } }
        return result
    }

    companion object {
        val EMPTY = AgentHookBus(emptyList())
    }
}
