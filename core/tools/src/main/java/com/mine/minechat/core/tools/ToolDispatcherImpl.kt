package com.mine.minechat.core.tools

import com.mine.minechat.core.domain.repository.ToolSettingsRepository
import com.mine.minechat.core.domain.tool.AgentHookBus
import com.mine.minechat.core.domain.tool.AgentSessionContext
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.domain.tool.ToolDispatcher
import com.mine.minechat.core.domain.tool.ToolGateDecision
import com.mine.minechat.core.model.ToolApprovalPolicy
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject

/**
 * 工具分发实现（P3·T3.2）：**唯一执行入口 = 固定管道**
 * `查目录 → 准入 → 策略（DENY）→ tools/pre-execute → invoke → tools/post-execute → 出口截断`。
 *
 * Fail-closed 四律：
 * 1. 未注册工具 = 拒绝（不再是"未找到"的普通错误，而是策略拒绝）；
 * 2. 本地工具组**未入池** = 拒绝（#67 准入闸：全局开关缺省全组入池；MCP 不查——server 关掉时
 *    注册表已断连清缓存 ⇒ `findByName` 天然未命中，靠 invalidate 语义兜底）；
 * 3. 策略 `DENY` = 拒绝；
 * 4. 策略 `ASK` 且管道没有任何裁决 = 拒绝（审批通道缺失也不放行）。
 *
 * [toolAccess] 缺省 null = 闸不启用（测试/旧装配语义）；生产装配在 ToolModule 注入。
 * 审批/脱敏/审计都挂在管道上；工具实现不得自行弹卡（P3 起 workenv 三件已迁走）。
 */
class ToolDispatcherImpl(
    private val catalog: ToolCatalog,
    private val hooks: AgentHookBus = AgentHookBus.EMPTY,
    private val toolAccess: ToolSettingsRepository? = null,
) : ToolDispatcher {

    override suspend fun dispatch(name: String, arguments: JsonObject): ToolResultContent {
        if (name.isBlank()) return denied("本次 tool_call 未返回工具名 name")
        val tool = catalog.findByName(name) ?: return denied("未注册工具 '$name'（fail-closed 拒绝）")
        if (tool.definition.approval == ToolApprovalPolicy.DENY) return denied("策略禁止工具 '$name'")
        // #67 准入闸（本地组）：入池 = 可搜可调；未入池 = 池外点名拒绝（缺省全组入池 ⇒ 不设闸时无感）
        if (tool.definition.source == ToolSource.LOCAL) {
            val pooled = toolAccess?.pooledLocalGroups?.first()
            if (pooled != null && tool.definition.group !in pooled) {
                return denied("工具 '$name' 所属组未入池（设置 → 工具集合 可开启）")
            }
        }

        val context = ToolCallContext(
            tool = tool,
            name = name,
            arguments = arguments,
            sessionId = currentCoroutineContext()[AgentSessionContext]?.sessionId,
        )
        val decision = hooks.toolPreExecute(context)
        if (decision is ToolGateDecision.Deny) return denied(decision.reason)
        // ASK 而管道无人裁决 ⇒ 闸缺失/监听器缺失：一律拒绝，绝不静默放行
        if (tool.definition.approval == ToolApprovalPolicy.ASK && decision == null) {
            return denied("工具 '$name' 需要审批，但没有可用的审批决策（fail-closed 拒绝）")
        }

        // ⚠ 不能用 runCatching：它连 CancellationException 一起吞。
        // 工具实现里有挂起点，用户点「停止」时取消就是从这里过；吞掉会把它改写成一条工具错误结果、
        // 让本次生成"正常"跑完。顺序敏感：本分支必须排在 Throwable 之前。
        val result = try {
            tool.invoke(arguments)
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
        /**
         * 出口统一上限（`design/功能/工具循环预算/方案.md` D2）：≈8K token（Codex `tool_output_token_limit`
         * 同口径）。只截文本不改 isError——失败信息同样可能超长，截的是「回传」不是「事实」。
         * per-tool 覆盖口留待真实需求（接口加 outputCapChars 的成本在调用侧，不在本处）。
         */
        const val OUTPUT_CAP_CHARS = 24_000

        fun capOutput(text: String): String =
            if (text.length <= OUTPUT_CAP_CHARS) text
            else text.take(OUTPUT_CAP_CHARS) + "\n\n（输出超 ${OUTPUT_CAP_CHARS / 1000}K 字符已截断；如需完整内容请改用文件重定向或分批读取）"
    }
}
