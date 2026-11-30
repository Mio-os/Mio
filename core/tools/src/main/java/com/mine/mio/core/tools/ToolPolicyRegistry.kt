package com.mine.mio.core.tools

import com.mine.mio.core.domain.harness.HarnessDisposable
import com.mine.mio.core.domain.harness.ServiceKey
import com.mine.mio.core.domain.tool.ApprovalRememberOption
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.SessionPermission
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.tools.permission.ShellCommandClassifier
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

enum class ToolAdmission { ALLOW, ASK, DENY }

data class PolicyEvaluation(
    val admission: ToolAdmission,
    val rememberOption: ApprovalRememberOption? = null,
    val riskWarning: String? = null,
)

// 动态工具准入策略求值器：允许任意工具或插件以声明式注册替代权限核心中的工具名字符串硬特判。
interface ToolPolicyEvaluator {
    val id: String
    // PLAN 档下是否允许向模型暴露（实际调用由 evaluate 校验参数是否属只读子集）。
    val allowInPlanOffer: Boolean get() = false

    fun matches(tool: ToolDefinition): Boolean

    fun evaluate(
        mode: SessionPermission,
        tool: ToolDefinition,
        arguments: JsonObject,
        rememberedPrefixes: Set<String>,
    ): PolicyEvaluation? = null

    fun targetSessionId(call: ToolCallContext): String? = null
}

// 开放工具策略注册表：内置 workenv_shell / workenv_process / session_config_update 均以求值器形式挂载。
class ToolPolicyRegistry(initial: List<ToolPolicyEvaluator> = emptyList()) {
    private val evaluators = CopyOnWriteArrayList<ToolPolicyEvaluator>(initial)

    fun register(evaluator: ToolPolicyEvaluator): HarnessDisposable {
        evaluators.removeIf { it.id == evaluator.id }
        evaluators.add(evaluator)
        return HarnessDisposable { evaluators.remove(evaluator) }
    }

    fun allowsPlanOffer(tool: ToolDefinition): Boolean =
        evaluators.any { it.allowInPlanOffer && it.matches(tool) }

    fun evaluate(
        mode: SessionPermission,
        tool: ToolDefinition,
        arguments: JsonObject,
        rememberedPrefixes: Set<String>,
    ): PolicyEvaluation? {
        for (evaluator in evaluators) {
            if (!evaluator.matches(tool)) continue
            evaluator.evaluate(mode, tool, arguments, rememberedPrefixes)?.let { return it }
        }
        return null
    }

    fun targetSessionId(call: ToolCallContext): String? {
        val def = call.tool.definition
        for (evaluator in evaluators) {
            if (!evaluator.matches(def)) continue
            evaluator.targetSessionId(call)?.let { return it }
        }
        return null
    }

    companion object {
        val SERVICE_KEY: ServiceKey<ToolPolicyRegistry> = ServiceKey("tools.policy_registry")

        fun withBuiltins(): ToolPolicyRegistry = ToolPolicyRegistry(
            listOf(
                WorkEnvShellPolicyEvaluator,
                WorkEnvProcessPolicyEvaluator,
                SessionConfigTargetEvaluator,
            ),
        )
    }
}

private object WorkEnvShellPolicyEvaluator : ToolPolicyEvaluator {
    override val id: String = "builtin.policy.workenv_shell"
    override val allowInPlanOffer: Boolean = true
    override fun matches(tool: ToolDefinition): Boolean =
        tool.source == ToolSource.LOCAL && tool.name == "workenv_shell"

    override fun evaluate(
        mode: SessionPermission,
        tool: ToolDefinition,
        arguments: JsonObject,
        rememberedPrefixes: Set<String>,
    ): PolicyEvaluation {
        val command = (arguments["command"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val classified = ShellCommandClassifier.classify(command)
        if (classified.isReadOnly) return PolicyEvaluation(ToolAdmission.ALLOW)
        if (mode == SessionPermission.PLAN) {
            return PolicyEvaluation(ToolAdmission.DENY, riskWarning = classified.highRiskReason)
        }
        if (classified.coveredBy(rememberedPrefixes)) return PolicyEvaluation(ToolAdmission.ALLOW)
        return PolicyEvaluation(
            admission = ToolAdmission.ASK,
            rememberOption = classified.rememberOption,
            riskWarning = classified.highRiskReason,
        )
    }
}

private object WorkEnvProcessPolicyEvaluator : ToolPolicyEvaluator {
    override val id: String = "builtin.policy.workenv_process"
    override val allowInPlanOffer: Boolean = true
    override fun matches(tool: ToolDefinition): Boolean =
        tool.source == ToolSource.LOCAL && tool.name == "workenv_process"

    override fun evaluate(
        mode: SessionPermission,
        tool: ToolDefinition,
        arguments: JsonObject,
        rememberedPrefixes: Set<String>,
    ): PolicyEvaluation {
        val action = (arguments["action"] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase().orEmpty()
        if (action == "list" || action == "read") return PolicyEvaluation(ToolAdmission.ALLOW)
        return if (mode == SessionPermission.PLAN) PolicyEvaluation(ToolAdmission.DENY)
        else PolicyEvaluation(ToolAdmission.ALLOW)
    }
}

private object SessionConfigTargetEvaluator : ToolPolicyEvaluator {
    override val id: String = "builtin.policy.session_config_target"
    override fun matches(tool: ToolDefinition): Boolean =
        tool.source == ToolSource.LOCAL && tool.name == "session_config_update"

    override fun targetSessionId(call: ToolCallContext): String? =
        (call.arguments["session_id"] as? JsonPrimitive)?.content?.trim()
            ?.takeIf { it.isNotBlank() && it != call.sessionId }
}
