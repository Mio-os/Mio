package com.mine.mio.core.domain.tool

import com.mine.mio.core.domain.lifecycle.HookErrorPolicy
import com.mine.mio.core.domain.lifecycle.HookMatcher
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolApprovalPolicy
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject

// 步级与工具级统一扩展点（对齐 DsHerness pre-step/request/request-error/turn-stopping 与 ZCode Pre/PostToolUse）：
// 默认全部放行；具体钩子只覆写关心的事件点，按注册顺序与优先级执行。
interface AgentHook {

    // 工具事件匹配规则（null 或 * = 全匹配；A|B 精确列表；其余按正则）。
    val toolMatcher: String? get() = null

    // 工具前置钩子抛错时的策略：ALLOW 放行记账，DENY 失败闭环阻断。
    val onError: HookErrorPolicy get() = HookErrorPolicy.ALLOW

    // 进入一步之前；可放行、拒绝（本轮失败收尾），或追加/改写本步消息。
    suspend fun onPreStep(step: Int, messages: List<PromptMessage>): PreStepDecision =
        PreStepDecision.Allow

    // 发模型请求之前；可阻断或改写本次请求参数/模型/自定义头。
    suspend fun onRequest(step: Int, model: String?): RequestDecision = RequestDecision.Allow

    // 模型请求抛错时（完整上下文契约，支持改写消息重试与切换备用模型）。
    suspend fun onRequestError(context: RequestErrorContext): RequestErrorDecision =
        RequestErrorDecision.Propagate

    // 工具回填后、下一步请求前（步级后置锚点）：可改写消息表（供压缩/瘦身等内置或插件钩子使用）。
    suspend fun onPostStep(step: Int, messages: List<PromptMessage>): PostStepDecision = PostStepDecision.Keep

    // 工具触发审批前（独立审批钩子）：可放行或拒绝；对 ALWAYS_ASK / DENY 工具绝不可放行。
    suspend fun onPermissionRequest(context: PermissionRequestContext): PermissionHookDecision =
        PermissionHookDecision.Pass

    // 本轮即将收口（模型无工具调用）前；可向同轮注入续跑消息（循环侧有硬上限保护）。
    suspend fun onTurnStopping(context: TurnStoppingContext): TurnStoppingDecision =
        TurnStoppingDecision.AllowStop

    // 工具执行前裁决：null = 不表态，Allow/Deny = 放行/拒绝，Modify = 改写实参并附加提醒。
    suspend fun onToolPreExecute(call: ToolCallContext): ToolGateDecision? = null

    // 工具执行后：null = 保持原结果，非 null = 替换出口内容。
    suspend fun onToolPostExecute(call: ToolCallContext, result: ToolResultContent): ToolResultContent? = null

    // 工具成功返回后附加的模型可见提醒（不污染工具原始输出）。
    suspend fun onToolAdditionalContext(call: ToolCallContext, result: ToolResultContent): List<String> = emptyList()

    // 工具执行失败（isError = true）后附加的恢复指导上下文（不污染错误原文）。
    suspend fun onToolPostFailure(call: ToolCallContext, result: ToolResultContent): List<String> = emptyList()

    // 轮间压缩触发前：可跳过 LLM 摘要或向压缩指令追加定制要求。
    suspend fun onBeforeCompact(step: Int, messageCount: Int): CompactBeforeDecision = CompactBeforeDecision.Allow

    // 模型单次请求成功返回后（观测/计费/指标采集，不阻断主循环）。
    suspend fun onRequestAfter(context: RequestAfterContext) = Unit

    // 上下文压缩失败时（可观测/兜底报警，不阻断主循环）。
    suspend fun onCompactError(context: CompactErrorContext) = Unit
}

// 一次工具调用的身份已拆到 ToolCallContext.kt，决策与结果数据模型见同包 AgentHookContracts.kt。

class AgentHookBus private constructor(
    private val provider: (sessionId: String?, assistantId: String?, runId: String?, enabledHooks: List<String>) -> List<AgentHook>,
) {

    constructor(hooks: List<AgentHook>) : this({ _, _, _, _ -> hooks })

    suspend fun evaluatePreStep(
        step: Int,
        messages: List<PromptMessage>,
        sessionId: String? = null,
        assistantId: String? = null,
        runId: String? = null,
    ): PreStepOutcome {
        var current = messages
        var rewritten = false
        for (hook in provider(sessionId, assistantId, runId, emptyList())) {
            when (val decision = hook.onPreStep(step, current)) {
                PreStepDecision.Allow -> Unit
                is PreStepDecision.Reject -> return PreStepOutcome(current, rejectedReason = decision.reason, rewritten = rewritten)
                is PreStepDecision.Continue -> {
                    if (decision.rewrittenMessages != null) {
                        current = decision.rewrittenMessages
                        rewritten = true
                    } else if (decision.appendedMessages.isNotEmpty()) {
                        current = current + decision.appendedMessages
                    }
                }
            }
        }
        return PreStepOutcome(current, rewritten = rewritten)
    }

    suspend fun evaluateRequest(
        step: Int,
        model: String?,
        sessionId: String? = null,
        assistantId: String? = null,
        runId: String? = null,
    ): RequestGateOutcome {
        var modelOverride: String? = null
        var temperatureOverride: Float? = null
        var maxTokensOverride: Int? = null
        var extraBodyPatch: JsonObject? = null
        val headers = linkedMapOf<String, String>()
        for (hook in provider(sessionId, assistantId, runId, emptyList())) {
            when (val decision = hook.onRequest(step, modelOverride ?: model)) {
                is RequestDecision.Block -> return RequestGateOutcome(blockedReason = decision.reason)
                is RequestDecision.Modify -> {
                    decision.modelId?.takeIf { it.isNotBlank() }?.let { modelOverride = it }
                    decision.temperature?.let { temperatureOverride = it }
                    decision.maxTokens?.let { maxTokensOverride = it }
                    decision.extraBodyPatch?.let { patch ->
                        extraBodyPatch = extraBodyPatch?.let { prev ->
                            buildJsonObject {
                                prev.forEach { (k, v) -> put(k, v) }
                                patch.forEach { (k, v) -> put(k, v) }
                            }
                        } ?: patch
                    }
                    headers.putAll(decision.extraHeaders)
                }
                RequestDecision.Allow -> Unit
            }
        }
        return RequestGateOutcome(
            modelIdOverride = modelOverride,
            temperatureOverride = temperatureOverride,
            maxTokensOverride = maxTokensOverride,
            extraBodyPatch = extraBodyPatch,
            extraHeaders = headers.toMap(),
        )
    }

    suspend fun requestError(context: RequestErrorContext): RequestErrorDecision {
        provider(context.sessionId, context.assistantId, context.runId, emptyList()).forEach { hook ->
            val decision = hook.onRequestError(context)
            if (decision is RequestErrorDecision.Retry) return decision
        }
        return RequestErrorDecision.Propagate
    }

    suspend fun notifyRequestAfter(context: RequestAfterContext) {
        for (hook in provider(context.sessionId, context.assistantId, context.runId, emptyList())) {
            try {
                hook.onRequestAfter(context)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                MineLog.w("AgentHookBus", "onRequestAfter failed at step=${context.step}", t)
            }
        }
    }

    suspend fun notifyCompactError(context: CompactErrorContext) {
        for (hook in provider(context.sessionId, context.assistantId, context.runId, emptyList())) {
            try {
                hook.onCompactError(context)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                MineLog.w("AgentHookBus", "onCompactError failed at step=${context.step}", t)
            }
        }
    }

    suspend fun evaluatePostStep(
        step: Int,
        messages: List<PromptMessage>,
        sessionId: String? = null,
        assistantId: String? = null,
        runId: String? = null,
    ): PostStepOutcome {
        var current = messages
        var rewritten = false
        for (hook in provider(sessionId, assistantId, runId, emptyList())) {
            val decision = hook.onPostStep(step, current)
            if (decision is PostStepDecision.Rewrite) {
                current = decision.messages
                rewritten = true
            }
        }
        return PostStepOutcome(current, rewritten = rewritten)
    }

    // 独立审批钩子求值：Deny 优先；对 ALWAYS_ASK 与 DENY 硬阶工具绝不接受钩子 Allow。
    suspend fun evaluatePermissionRequest(context: PermissionRequestContext): PermissionHookDecision {
        val def = context.call.tool.definition
        val allowForbidden = def.access == ToolAccess.ALWAYS_ASK || def.approval == ToolApprovalPolicy.DENY
        var allowed = false
        val sid = context.call.sessionId.ifBlank { null }
        val enabled = context.call.workspaceConfig?.enabledHooks.orEmpty()
        for (hook in provider(sid, context.call.assistantId, context.call.runId, enabled)) {
            if (!HookMatcher.matches(context.call.name, hook.toolMatcher)) continue
            val d = try {
                hook.onPermissionRequest(context)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                MineLog.w("AgentHookBus", "onPermissionRequest failed for ${context.call.name}", t)
                if (hook.onError == HookErrorPolicy.DENY) {
                    return PermissionHookDecision.Deny("审批钩子异常触发拦截：${t.message ?: t::class.simpleName}")
                }
                PermissionHookDecision.Pass
            }
            when (d) {
                is PermissionHookDecision.Deny -> return d
                PermissionHookDecision.Allow -> if (!allowForbidden) allowed = true
                PermissionHookDecision.Pass -> Unit
            }
        }
        return if (allowed && !allowForbidden) PermissionHookDecision.Allow else PermissionHookDecision.Pass
    }

    suspend fun turnStopping(context: TurnStoppingContext): TurnStoppingDecision {
        provider(context.sessionId, context.assistantId, context.runId, emptyList()).forEach { hook ->
            val decision = hook.onTurnStopping(context)
            if (decision is TurnStoppingDecision.Continue) return decision
        }
        return TurnStoppingDecision.AllowStop
    }

    suspend fun beforeCompact(
        step: Int,
        messageCount: Int,
        sessionId: String? = null,
        assistantId: String? = null,
        runId: String? = null,
    ): CompactBeforeOutcome {
        val notes = mutableListOf<String>()
        for (hook in provider(sessionId, assistantId, runId, emptyList())) {
            when (val d = hook.onBeforeCompact(step, messageCount)) {
                CompactBeforeDecision.Allow -> Unit
                CompactBeforeDecision.Skip -> return CompactBeforeOutcome(skipLlmCompact = true)
                is CompactBeforeDecision.Modify -> d.additionalInstruction.trim().takeIf { it.isNotEmpty() }?.let(notes::add)
            }
        }
        return CompactBeforeOutcome(
            skipLlmCompact = false,
            additionalInstruction = notes.takeIf { it.isNotEmpty() }?.joinToString("\n"),
        )
    }

    // 完整工具前置求值：支持 matcher 过滤、入参链式改写、提醒累积、Deny 优先与 onError fail-closed。
    suspend fun evaluateToolPreExecute(call: ToolCallContext): ToolPreExecuteOutcome {
        var currentArgs = call.arguments
        var explicitAllow = false
        val contexts = mutableListOf<String>()
        val enabled = call.workspaceConfig?.enabledHooks.orEmpty()
        for (hook in provider(call.sessionId.ifBlank { null }, call.assistantId, call.runId, enabled)) {
            if (!HookMatcher.matches(call.name, hook.toolMatcher)) continue
            val currentCall = if (currentArgs === call.arguments) call else call.copy(arguments = currentArgs)
            val decision = try {
                hook.onToolPreExecute(currentCall)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                MineLog.w("AgentHookBus", "onToolPreExecute failed for ${call.name}", t)
                if (hook.onError == HookErrorPolicy.DENY) {
                    return ToolPreExecuteOutcome(
                        arguments = currentArgs,
                        deniedReason = "前置钩子异常触发拦截：${t.message ?: t::class.simpleName}",
                        additionalContexts = contexts.toList(),
                    )
                }
                null
            }
            when (decision) {
                null -> Unit
                ToolGateDecision.Allow -> explicitAllow = true
                is ToolGateDecision.Deny -> return ToolPreExecuteOutcome(
                    arguments = currentArgs,
                    deniedReason = decision.reason,
                    additionalContexts = contexts.toList(),
                )
                is ToolGateDecision.Modify -> {
                    decision.updatedArguments?.let { currentArgs = it }
                    contexts += decision.additionalContexts.map(String::trim).filter(String::isNotEmpty)
                    if (decision.allow) explicitAllow = true
                }
            }
        }
        return ToolPreExecuteOutcome(
            arguments = currentArgs,
            explicitAllow = explicitAllow,
            additionalContexts = contexts.toList(),
        )
    }

    // 链式工具后置管道：各匹配钩子按序接力改写出口内容，并自动合并成功/失败钩子的附加提醒上下文。
    suspend fun toolPostExecute(
        call: ToolCallContext,
        result: ToolResultContent,
        preAdditionalContexts: List<String> = emptyList(),
    ): ToolResultContent {
        var current = result
        val extraContexts = mutableListOf<String>()
        extraContexts += preAdditionalContexts.map(String::trim).filter(String::isNotEmpty)
        extraContexts += result.additionalContexts.map(String::trim).filter(String::isNotEmpty)
        val enabled = call.workspaceConfig?.enabledHooks.orEmpty()
        for (hook in provider(call.sessionId.ifBlank { null }, call.assistantId, call.runId, enabled)) {
            if (!HookMatcher.matches(call.name, hook.toolMatcher)) continue
            try {
                hook.onToolPostExecute(call, current)?.let { next ->
                    current = next
                    extraContexts += next.additionalContexts.map(String::trim).filter(String::isNotEmpty)
                }
                val ctx = if (current.isError) {
                    hook.onToolPostFailure(call, current)
                } else {
                    hook.onToolAdditionalContext(call, current)
                }
                extraContexts += ctx.map(String::trim).filter(String::isNotEmpty)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                MineLog.w("AgentHookBus", "onToolPostExecute failed for ${call.name}", t)
            }
        }
        val merged = extraContexts.distinct()
        return if (merged == current.additionalContexts) current else current.copy(additionalContexts = merged)
    }

    companion object {
        val EMPTY = AgentHookBus(emptyList())

        // 动态视图：运行期注册/注销步级或工具级钩子无需重启即可立即生效。
        fun dynamic(provider: () -> List<AgentHook>): AgentHookBus = AgentHookBus { _, _, _, _ -> provider() }

        // 作用域动态视图：按 sessionId 解析全局 + 会话级钩子。
        fun scopedDynamic(provider: (sessionId: String?) -> List<AgentHook>): AgentHookBus =
            AgentHookBus { sid, _, _, _ -> provider(sid) }

        // 全四级作用域动态视图：同时解析 Global / Assistant / Session / Run 钩子。
        fun scopedDynamicFull(
            provider: (sessionId: String?, assistantId: String?, runId: String?) -> List<AgentHook>,
        ): AgentHookBus = AgentHookBus { sid, aid, rid, _ -> provider(sid, aid, rid) }

        // 全五级作用域动态视图：额外携带 enabledHooks 解析按需挂载（OptIn）钩子与自定义执行顺序。
        fun scopedDynamicWithOptIn(
            provider: (sessionId: String?, assistantId: String?, runId: String?, enabledHooks: List<String>) -> List<AgentHook>,
        ): AgentHookBus = AgentHookBus(provider)

        // 组合多个总线：保留既有总线并叠加注册表动态钩子。
        fun composite(vararg buses: AgentHookBus): AgentHookBus = AgentHookBus { sid, aid, rid, enabled ->
            buses.flatMap { it.provider(sid, aid, rid, enabled) }
        }
    }
}
