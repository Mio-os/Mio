package com.mine.mio.core.tools

import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.SessionPermission
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolApprovalPolicy
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolSource
import kotlinx.serialization.json.JsonObject

internal fun targetSession(
    call: ToolCallContext,
    registry: ToolPolicyRegistry = SessionToolPolicy.defaultRegistry,
): String? = registry.targetSessionId(call)

// 会话工具准入策略核心（零工具名字符串硬特判）：动态子集与跨会话目标校验全部经 ToolPolicyRegistry 求值。
internal object SessionToolPolicy {

    val defaultRegistry: ToolPolicyRegistry = ToolPolicyRegistry.withBuiltins()

    fun canOffer(
        mode: SessionPermission,
        tool: ToolDefinition,
        canAsk: Boolean,
        registry: ToolPolicyRegistry = defaultRegistry,
    ): Boolean {
        if (tool.approval == ToolApprovalPolicy.DENY) return false
        if (mode == SessionPermission.PLAN && registry.allowsPlanOffer(tool)) {
            return true
        }
        return when (decide(mode, tool, registry)) {
            ToolAdmission.ALLOW -> true
            ToolAdmission.ASK -> canAsk
            ToolAdmission.DENY -> false
        }
    }

    fun decide(
        mode: SessionPermission,
        tool: ToolDefinition,
        registry: ToolPolicyRegistry = defaultRegistry,
    ): ToolAdmission = evaluate(mode, tool, arguments = null, rememberedPrefixes = emptySet(), registry = registry).admission

    fun evaluate(
        mode: SessionPermission,
        tool: ToolDefinition,
        arguments: JsonObject?,
        rememberedPrefixes: Set<String> = emptySet(),
        registry: ToolPolicyRegistry = defaultRegistry,
    ): PolicyEvaluation {
        if (tool.approval == ToolApprovalPolicy.DENY) return PolicyEvaluation(ToolAdmission.DENY)
        val access = access(tool)
        // ALWAYS_ASK 最高硬守卫：即便处于 FULL 模式也绝不免审直放。
        if (access == ToolAccess.ALWAYS_ASK) return PolicyEvaluation(ToolAdmission.ASK)
        if (mode == SessionPermission.FULL) return PolicyEvaluation(ToolAdmission.ALLOW)

        if (arguments != null) {
            registry.evaluate(mode, tool, arguments, rememberedPrefixes)?.let { return it }
        }

        val admission = when {
            mode == SessionPermission.PLAN -> {
                if (access == ToolAccess.READ && tool.approval == ToolApprovalPolicy.ALLOW) ToolAdmission.ALLOW
                else ToolAdmission.DENY
            }
            tool.approval == ToolApprovalPolicy.ASK || access in guardedApproval -> ToolAdmission.ASK
            else -> ToolAdmission.ALLOW
        }
        return PolicyEvaluation(admission)
    }

    // 全部本地工具均在各自 ToolDefinition 显式声明 ToolAccess；非本地工具一律按 UNKNOWN 走外部信任边界。
    fun access(tool: ToolDefinition): ToolAccess =
        if (tool.source != ToolSource.LOCAL) ToolAccess.UNKNOWN else tool.access

    private val guardedApproval = setOf(
        ToolAccess.CHANGE, ToolAccess.SHELL, ToolAccess.NATIVE, ToolAccess.UNKNOWN, ToolAccess.ALWAYS_ASK,
    )
}
