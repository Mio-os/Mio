package com.mine.minechat.core.tools

import com.mine.minechat.core.domain.tool.AgentHookBus
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.domain.tool.ToolDispatcher
import com.mine.minechat.core.domain.tool.ToolGateDecision
import com.mine.minechat.core.domain.tool.TurnIdentity
import com.mine.minechat.core.model.ToolApprovalPolicy
import com.mine.minechat.core.model.ToolResultContent
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

// 工具分发入口：查目录与可用性，运行前置 hook，再由会话权限服务决定是否执行。
// 调用身份由生成链显式下传（TurnIdentity），此处快照进 ToolCallContext——不读协程环境。
// Fail-closed：未注册 / 策略 DENY / ASK 且管道无人裁决，一律拒绝。
// per-tool 禁用闸（D7）已于 2026-11-10 退役——工具存在即可被搜索与调用。
class ToolDispatcherImpl(
    private val catalog: ToolCatalog,
    private val hooks: AgentHookBus = AgentHookBus.EMPTY,
    private val permissions: SessionPermissionController? = null,
) : ToolDispatcher {

    override suspend fun filterOffers(
        identity: TurnIdentity,
        definitions: List<com.mine.minechat.core.model.ToolDefinition>,
    ): List<com.mine.minechat.core.model.ToolDefinition> = permissions?.filterOffers(identity, definitions) ?: definitions

    override suspend fun dispatch(
        name: String,
        arguments: JsonObject,
        identity: TurnIdentity,
        callId: String?,
    ): ToolResultContent {
        if (name.isBlank()) return denied("本次 tool_call 未返回工具名 name")
        if (identity.offeredToolNames?.contains(name) == false) return denied("NOT_OFFERED: 当前运行未声明此工具", identity)
        val tool = catalog.resolveTool(name) ?: return denied("未注册或未启用工具 '$name'")
        if (!tool.isAvailable()) return denied("此工具当前不可用")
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
            regenerateId = identity.regenerateId,
            replyParentId = identity.replyParentId ?: identity.userMessageId,
            workspace = identity.workspace,
            workspaceConfig = identity.workspaceConfig,
            acceptsRequiredReceipts = identity.acceptsRequiredReceipts,
        )
        val decision = hooks.toolPreExecute(context)
        if (decision is ToolGateDecision.Deny) return denied(decision.reason)
        // ASK 而管道无人裁决 ⇒ 闸缺失/监听器缺失：一律拒绝，绝不静默放行
        if (permissions == null && tool.definition.approval == ToolApprovalPolicy.ASK && decision == null) {
            return denied("工具 '$name' 需要审批，但没有可用的审批决策（fail-closed 拒绝）")
        }

        val result = permissions?.execute(context, ::invoke) ?: invoke(context)
        if (result.isError && result.text.substringBefore(':') in admissionCodes) logAdmission(result.text, identity)
        return result
    }

    private suspend fun invoke(context: ToolCallContext): ToolResultContent {
        // ⚠ 不能用 runCatching：会连 CancellationException 一起吞，把用户取消改写成工具错误。
        val result = try {
            context.tool.invoke(context.arguments, context)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            ToolResultContent("工具执行失败：${e.message}", isError = true)
        }
        val finalResult = hooks.toolPostExecute(context, result)
        return finalResult.copy(text = capOutput(finalResult.text), requiredReceiptId = result.requiredReceiptId)
    }

    private fun denied(reason: String, identity: TurnIdentity? = null): ToolResultContent {
        if (identity != null) logAdmission(reason, identity)
        return ToolResultContent("❌ $reason", isError = true)
    }

    private fun logAdmission(reason: String, identity: TurnIdentity) {
        com.mine.minechat.core.model.log.MineLog.w("ToolAdmission",
            "source=${identity.runSource} session=${identity.sessionId} owner=${identity.context.authority?.ownerSessionId} " +
                "role=${identity.context.authority?.role} code=${reason.substringBefore(':')}")
    }

    private companion object {
        val admissionCodes = setOf("PERMISSION_DENIED", "INTERACTION_UNAVAILABLE", "AUTHORITY_EXPIRED", "RESOURCE_CHANGED")
        // 出口统一上限：只截文本不改 isError；失败信息同样可能超长。
        const val OUTPUT_CAP_CHARS = 24_000
        // 保头保尾（对齐 DSH tool-result-pruner 的 head/tail 口径）：尾部往往是退出码、
        // 错误摘要、结论行——只保头会把信息密度最高的一段切掉，模型只能凭前半段瞎猜。
        const val OUTPUT_HEAD_CHARS = 20_000
        const val OUTPUT_TAIL_CHARS = 4_000

        fun capOutput(text: String): String {
            if (text.length <= OUTPUT_CAP_CHARS) return text
            val omitted = text.length - OUTPUT_HEAD_CHARS - OUTPUT_TAIL_CHARS
            return text.take(OUTPUT_HEAD_CHARS) +
                "\n\n[...中段已截断：省略约 $omitted 字符；如需该段请分批读取或改用文件重定向...]\n\n" +
                text.takeLast(OUTPUT_TAIL_CHARS)
        }
    }
}
