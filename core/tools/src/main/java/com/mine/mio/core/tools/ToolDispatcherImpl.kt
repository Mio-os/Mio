package com.mine.mio.core.tools

import com.mine.mio.core.domain.harness.HarnessEventBus
import com.mine.mio.core.domain.harness.HarnessEvents
import com.mine.mio.core.domain.harness.HarnessScopeMatch
import com.mine.mio.core.domain.harness.ToolExecuteInvocation
import com.mine.mio.core.domain.observability.FlowTelemetryHub
import com.mine.mio.core.domain.tool.AgentHookBus
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.domain.tool.ToolDispatcher
import com.mine.mio.core.domain.tool.ToolExecutor
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.ToolApprovalPolicy
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.observability.FlowModules
import com.mine.mio.core.model.observability.FlowPhase
import com.mine.mio.core.model.observability.FlowPorts
import com.mine.mio.core.model.observability.classifyToolPort
import com.mine.mio.core.model.observability.classifyToolSubTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlin.coroutines.coroutineContext

// 工具分发入口：查目录与可用性，运行前置 hook，再由会话权限服务与 tools.execute 中间件决定是否执行。
// 调用身份由生成链显式下传（TurnIdentity），此处快照进 ToolCallContext——不读协程环境。
// Fail-closed：未注册 / 策略 DENY / ASK 且管道无人裁决，一律拒绝。
class ToolDispatcherImpl(
    private val catalog: ToolCatalog,
    private val hooks: AgentHookBus = AgentHookBus.EMPTY,
    private val permissions: SessionPermissionController? = null,
    private val spillStore: ToolOutputSpillStore? = null,
    private val revealRegistry: com.mine.mio.core.domain.tool.ToolRevealRegistry? = null,
    private val defaultTimeoutMs: Long = DEFAULT_TOOL_TIMEOUT_MS,
    private val includeDefaultSpillHook: Boolean = true,
    private val harnessEvents: HarnessEventBus? = null,
    private val executor: ToolExecutor? = null,
    private val flowHub: FlowTelemetryHub = FlowTelemetryHub.shared,
) : ToolDispatcher {

    private val postHooks: AgentHookBus = if (includeDefaultSpillHook) {
        AgentHookBus.composite(hooks, AgentHookBus(listOf(ToolOutputSpillHook(spillStore, revealRegistry))))
    } else hooks

    override suspend fun filterOffers(
        identity: TurnIdentity,
        definitions: List<com.mine.mio.core.model.ToolDefinition>,
    ): List<com.mine.mio.core.model.ToolDefinition> = permissions?.filterOffers(identity, definitions) ?: definitions

    override suspend fun dispatch(
        name: String,
        arguments: JsonObject,
        identity: TurnIdentity,
        callId: String?,
    ): ToolResultContent {
        if (name.isBlank()) return denied("本次 tool_call 未返回工具名 name")
        if (identity.offeredToolNames?.contains(name) == false) return denied("NOT_OFFERED: 当前运行未声明此工具", identity)
        val tool = catalog.resolveTool(name) ?: return denied("未注册或未启用工具 '$name'")
        if (!tool.isAvailableFor(identity)) return denied("此工具当前不可用")
        // 无会话权限服务的独立分发仍按工具声明处理。App 由会话权限服务统一判权。
        if (permissions == null && tool.definition.approval == ToolApprovalPolicy.DENY) {
            return denied("策略禁止工具 '$name'")
        }

        val context = ToolCallContext(
            tool = tool,
            name = name,
            arguments = arguments,
            sessionId = identity.sessionId,
            replyId = identity.replyId,
            runSource = identity.runSource,
            rootSessionId = identity.rootSessionId,
            goalRound = identity.goalRound,
            toolScopeId = identity.toolScopeId,
            context = identity.context,
            callId = callId,
            toolRound = identity.toolRound,
            flowTaskId = identity.flowTaskId,
            comfyOffer = identity.comfyOffers[name],
            userMessageId = identity.userMessageId,
            workspace = identity.workspace,
            workspaceConfig = identity.workspaceConfig,
            acceptsRequiredReceipts = identity.acceptsRequiredReceipts,
            assistantId = identity.assistantId,
            runId = identity.runId,
            offeredToolNames = identity.offeredToolNames,
            maxPermissionMode = identity.maxPermissionMode,
            mediaCapabilities = identity.mediaCapabilities,
        )
        val pre = hooks.evaluateToolPreExecute(context)
        val deniedReason = pre.deniedReason
        if (deniedReason != null) {
            flowHub.emitInstant(
                from = FlowModules.TOOLS,
                to = FlowModules.GUARD,
                label = "前置钩子拦截 · $name",
                phase = FlowPhase.DENY,
                sessionId = identity.sessionId,
                parentSessionId = identity.rootSessionId,
                runId = identity.runId ?: identity.replyId,
                fromPort = classifyToolPort(name),
                toPort = FlowPorts.GUARD_HOOK,
                subTarget = "hook_block",
                detail = { deniedReason },
            )
            return denied(deniedReason, additionalContexts = pre.additionalContexts)
        }
        // ASK 而管道无人裁决 ⇒ 闸缺失/监听器缺失：一律拒绝，绝不静默放行
        if (permissions == null && tool.definition.approval == ToolApprovalPolicy.ASK && !pre.explicitAllow) {
            return denied(
                "工具 '$name' 需要审批，但没有可用的审批决策（fail-closed 拒绝）",
                additionalContexts = pre.additionalContexts,
            )
        }
        val effectiveContext = if (pre.arguments === context.arguments) context else context.copy(arguments = pre.arguments)
        val rawResult = permissions?.execute(effectiveContext) { ctx -> invoke(ctx, pre.additionalContexts) }
            ?: invoke(effectiveContext, pre.additionalContexts)
        // 对齐 ZCode HK-03：即使权限层提前拒绝或失败，也保留前置钩子产出的 additionalContexts。
        val result = if (pre.additionalContexts.isNotEmpty() && pre.additionalContexts.any { it !in rawResult.additionalContexts }) {
            rawResult.copy(additionalContexts = (pre.additionalContexts + rawResult.additionalContexts).distinct())
        } else rawResult
        if (result.isError && result.text.substringBefore(':') in admissionCodes) logAdmission(result.text, identity)
        return result
    }

    private suspend fun invoke(
        context: ToolCallContext,
        preAdditionalContexts: List<String> = emptyList(),
    ): ToolResultContent {
        val events = harnessEvents
        val result = if (events != null) {
            events.waterfall(
                key = HarnessEvents.TOOL_EXECUTE,
                input = ToolExecuteInvocation(context),
                match = HarnessScopeMatch(
                    sessionId = context.sessionId,
                    assistantId = context.assistantId,
                    runId = context.runId,
                ),
            ) { invocation -> executeRaw(invocation.context) }
        } else {
            executeRaw(context)
        }
        val finalResult = postHooks.toolPostExecute(context, result, preAdditionalContexts)
        return if (finalResult.requiredReceiptId == result.requiredReceiptId) {
            finalResult
        } else {
            finalResult.copy(requiredReceiptId = result.requiredReceiptId)
        }
    }

    private suspend fun executeRaw(context: ToolCallContext): ToolResultContent {
        val timeoutMs = effectiveTimeoutMs(context)
        val customExecutor = executor
        val subTarget = classifyToolSubTarget(context.name)
        val targetModule = when (subTarget) {
            "memory" -> FlowModules.MEMORY
            "knowledge" -> FlowModules.KNOWLEDGE
            "subagent" -> FlowModules.SUBAGENT
            else -> FlowModules.RUNTIME
        }
        val flowHandle = flowHub.begin(
            from = FlowModules.TOOLS,
            to = targetModule,
            label = "执行 ${context.name}",
            sessionId = context.sessionId,
            parentSessionId = context.rootSessionId,
            runId = context.runId ?: context.replyId,
            fromPort = FlowPorts.TOOLS_EXEC,
            toPort = classifyToolPort(context.name),
            subTarget = subTarget,
        )
        // ⚠ 不能用 runCatching：会连 CancellationException 一起吞，把用户取消改写成工具错误。
        return try {
            val res = if (timeoutMs > 0L) {
                withTimeout(timeoutMs) {
                    customExecutor?.execute(context) ?: context.tool.invoke(context.arguments, context)
                }
            } else {
                customExecutor?.execute(context) ?: context.tool.invoke(context.arguments, context)
            }
            flowHandle.finish(
                phase = if (res.isError) FlowPhase.ERROR else FlowPhase.OK,
                label = if (res.isError) "${context.name} 返回异常" else "${context.name} 完成",
                bytes = res.text.length.toLong(),
                detail = { res.text.take(180) },
            )
            res
        } catch (e: TimeoutCancellationException) {
            coroutineContext.ensureActive()
            flowHandle.finish(FlowPhase.ERROR, label = "${context.name} 超时")
            ToolResultContent(
                "TOOL_TIMEOUT: 工具 '${context.name}' 执行超过 ${timeoutMs}ms 已终止，请缩小范围或换用其他方式。",
                isError = true,
            )
        } catch (e: CancellationException) {
            flowHandle.finish(FlowPhase.CANCELLED)
            throw e
        } catch (e: Throwable) {
            flowHandle.finish(FlowPhase.ERROR, detail = { e.message })
            ToolResultContent("工具执行失败：${e.message}", isError = true)
        } finally {
            flowHandle.close()
        }
    }

    private fun effectiveTimeoutMs(context: ToolCallContext): Long =
        context.tool.definition.timeoutMs ?: defaultTimeoutMs

    private fun denied(
        reason: String,
        identity: TurnIdentity? = null,
        additionalContexts: List<String> = emptyList(),
    ): ToolResultContent {
        if (identity != null) logAdmission(reason, identity)
        return ToolResultContent("❌ $reason", isError = true, additionalContexts = additionalContexts)
    }

    private fun logAdmission(reason: String, identity: TurnIdentity) {
        com.mine.mio.core.model.log.MineLog.w("ToolAdmission",
            "source=${identity.runSource} session=${identity.sessionId} owner=${identity.context.authority?.ownerSessionId} " +
                "role=${identity.context.authority?.role} code=${reason.substringBefore(':')}")
    }

    private companion object {
        val admissionCodes = setOf("PERMISSION_DENIED", "INTERACTION_UNAVAILABLE", "AUTHORITY_EXPIRED", "RESOURCE_CHANGED")
        const val DEFAULT_TOOL_TIMEOUT_MS = 120_000L
    }
}
