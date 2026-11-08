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

// 工具分发实现：唯一执行入口 = 固定管道「查目录 → 禁用 → 策略 → pre-invoke → invoke → post-invoke → 出口截断」。
// 调用身份由生成链显式下传（TurnIdentity），此处快照进 ToolCallContext——不读协程环境。
// Fail-closed：未注册 / 已禁用 / 策略 DENY / ASK 且管道无人裁决，一律拒绝。
class ToolDispatcherImpl(
    private val catalog: ToolCatalog,
    private val hooks: AgentHookBus = AgentHookBus.EMPTY,
    // per-tool 禁用集读口（每次派发现取；禁用 = 搜不到也调不到，本闸是「调不到」的守卫）
    private val disabledProvider: suspend () -> Set<String> = { emptySet() },
) : ToolDispatcher {

    override suspend fun dispatch(
        name: String,
        arguments: JsonObject,
        identity: TurnIdentity,
        callId: String?,
    ): ToolResultContent {
        if (name.isBlank()) return denied("本次 tool_call 未返回工具名 name")
        val tool = catalog.findByName(name) ?: return denied("未注册工具 '$name'（fail-closed 拒绝）")
        if (name in disabledProvider()) return denied("工具 '$name' 已被禁用（fail-closed 拒绝；可在 设置 → 工具集合 重新开启）")
        if (tool.definition.approval == ToolApprovalPolicy.DENY) return denied("策略禁止工具 '$name'")

        val context = ToolCallContext(
            tool = tool,
            name = name,
            arguments = arguments,
            sessionId = identity.sessionId,
            replyId = identity.replyId,
            runSource = identity.runSource,
            rootSessionId = identity.rootSessionId,
            goalRound = identity.goalRound,
            callId = callId,
        )
        val decision = hooks.toolPreExecute(context)
        if (decision is ToolGateDecision.Deny) return denied(decision.reason)
        // ASK 而管道无人裁决 ⇒ 闸缺失/监听器缺失：一律拒绝，绝不静默放行
        if (tool.definition.approval == ToolApprovalPolicy.ASK && decision == null) {
            return denied("工具 '$name' 需要审批，但没有可用的审批决策（fail-closed 拒绝）")
        }

        // ⚠ 不能用 runCatching：会连 CancellationException 一起吞，把用户取消改写成工具错误。
        val result = try {
            tool.invoke(arguments, context)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            ToolResultContent("工具执行失败：${e.message}", isError = true)
        }
        val finalResult = hooks.toolPostExecute(context, result)
        return finalResult.copy(text = capOutput(finalResult.text))
    }

    private fun denied(reason: String): ToolResultContent = ToolResultContent("❌ $reason", isError = true)

    private companion object {
        // 出口统一上限：只截文本不改 isError；失败信息同样可能超长。
        const val OUTPUT_CAP_CHARS = 24_000

        fun capOutput(text: String): String =
            if (text.length <= OUTPUT_CAP_CHARS) text
            else text.take(OUTPUT_CAP_CHARS) + "\n\n（输出超 ${OUTPUT_CAP_CHARS / 1000}K 字符已截断；如需完整内容请改用文件重定向或分批读取）"
    }
}
