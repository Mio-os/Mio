package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.ToolResultContent
import kotlinx.serialization.json.JsonObject

// 四闸事件面：同步监听器链，fail-closed；按注册顺序调用，先拒绝者赢。
interface AgentHook {

    // 进入一步之前；可拒绝（本轮以失败收尾）。
    suspend fun onPreStep(step: Int, messages: List<PromptMessage>): PreStepDecision =
        PreStepDecision.Allow

    // 发模型请求之前；可阻断。
    suspend fun onRequest(step: Int, model: String?): RequestDecision = RequestDecision.Allow

    // 工具执行前裁决：null = 不表态，非 null = 最终裁决。
    suspend fun onToolPreExecute(call: ToolCallContext): ToolGateDecision? = null

    // 工具执行后：null = 保持原结果，非 null = 替换出口内容。
    suspend fun onToolPostExecute(call: ToolCallContext, result: ToolResultContent): ToolResultContent? = null
}

// 一次工具调用的身份（审批/审计/作用域共用）。
data class ToolCallContext(
    val tool: Tool,
    val name: String,
    val arguments: JsonObject,
    // 派发上下文里的会话 id（无上下文 = null）。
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

    // 第一个表态的监听器赢；全不表态 = null（调用方按工具策略 fail-closed）。
    suspend fun toolPreExecute(call: ToolCallContext): ToolGateDecision? {
        hooks.forEach { hook -> hook.onToolPreExecute(call)?.let { return it } }
        return null
    }

    // 第一个替换结果生效，替换后短路。
    suspend fun toolPostExecute(call: ToolCallContext, result: ToolResultContent): ToolResultContent {
        hooks.forEach { hook -> hook.onToolPostExecute(call, result)?.let { return it } }
        return result
    }

    companion object {
        val EMPTY = AgentHookBus(emptyList())
    }
}
