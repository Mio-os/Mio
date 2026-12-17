package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginPermissionTier
import com.mine.mio.core.model.McpTransport

// 插件安装期三档风险报告（1:1 对齐 Rust `mio_model::PluginRiskReport` 与 `mio-plugin::classify_risk`）：
// - tier：最高风险档位（STANDARD / PRIVACY / HIGH_RISK）
// - requiresSecondConfirm：是否触发三级高敏强制二次确认
// - highRiskReasons：仅含三级高敏风险原因（供安装确认弹窗直接展示，零客户端二次推断）
// - warnings：全量二级隐私 + 三级高敏提醒列表（跨端线缆 `PluginRiskReportDto.warnings` 语义一致）
data class PluginRiskReport(
    val tier: PluginPermissionTier = PluginPermissionTier.STANDARD,
    val requiresSecondConfirm: Boolean = false,
    val highRiskReasons: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
)

// JVM 核插件风险分类单一权威实现（与 Rust `core-rs/crates/mio-plugin/src/manifest.rs::classify_risk` 严格 1:1 对齐）：
// 覆盖全部标准权限（含大小写不敏感匹配）、通用宿主高敏/隐私别名、未申报 agent.hooks 的钩子及 STDIO/HTTP/SSE MCP 服务。
object PluginRiskClassifier {

    fun classify(manifest: PluginManifest): PluginRiskReport {
        var tier = PluginPermissionTier.STANDARD
        val highRiskReasons = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        val seenCanonical = HashSet<PluginPermission>()

        for (raw in manifest.permissions) {
            val norm = raw.trim().lowercase()
            val canonical = PluginPermission.fromKey(norm)
            if (canonical != null) {
                if (!seenCanonical.add(canonical)) continue
                when (canonical.tier) {
                    PluginPermissionTier.HIGH_RISK -> {
                        tier = maxTier(tier, PluginPermissionTier.HIGH_RISK)
                        val reason = "${canonical.title}：${canonical.description}"
                        highRiskReasons += reason
                        warnings += reason
                    }
                    PluginPermissionTier.PRIVACY -> {
                        tier = maxTier(tier, PluginPermissionTier.PRIVACY)
                        warnings += "${canonical.title}：${canonical.description}"
                    }
                    PluginPermissionTier.STANDARD -> Unit
                }
            } else if (PluginPermission.isHighRiskHostAlias(raw)) {
                tier = maxTier(tier, PluginPermissionTier.HIGH_RISK)
                val reason = "高敏宿主权限「$raw」：可能读写宿主机敏感数据或执行外部控制"
                highRiskReasons += reason
                warnings += reason
            } else if (PluginPermission.isPrivacyHostAlias(raw)) {
                tier = maxTier(tier, PluginPermissionTier.PRIVACY)
                warnings += "隐私宿主权限「$raw」：可能读取会话、剪贴板或外部网络上下文"
            }
        }

        val hasAgentHooksPerm = manifest.permissions.any {
            it.trim().equals(PluginPermission.AGENT_HOOKS.key, ignoreCase = true)
        }
        if (manifest.hooks.isNotEmpty() && !hasAgentHooksPerm) {
            tier = maxTier(tier, PluginPermissionTier.HIGH_RISK)
            val reason = "运行时钩子（${manifest.hooks.size} 项）：未声明 agent.hooks 权限，可拦截或改写每轮模型与工具流转"
            highRiskReasons += reason
            warnings += reason
        }

        for (srv in manifest.mcpServers) {
            val label = srv.name.ifBlank { srv.id }
            when (srv.transport) {
                McpTransport.STDIO -> {
                    tier = maxTier(tier, PluginPermissionTier.HIGH_RISK)
                    val reason = "本地 STDIO MCP 服务「$label」：将直接在本机启动外部子进程"
                    highRiskReasons += reason
                    warnings += reason
                }
                McpTransport.HTTP, McpTransport.SSE -> {
                    tier = maxTier(tier, PluginPermissionTier.PRIVACY)
                    warnings += "远端 MCP 服务「$label」（${srv.url}）：将向外部服务端发送上下文与工具参数"
                }
            }
        }

        return PluginRiskReport(
            tier = tier,
            requiresSecondConfirm = tier == PluginPermissionTier.HIGH_RISK,
            highRiskReasons = highRiskReasons,
            warnings = warnings,
        )
    }

    // 合并远端服务端下发的风险报告与本机兜底评估：只升不降，确保跨端连接旧/新服务端都不会漏拦高敏项。
    fun mergeWithRemote(
        local: PluginRiskReport,
        remoteTierWire: String?,
        remoteRequiresSecondConfirm: Boolean,
        remoteWarnings: List<String>,
    ): PluginRiskReport {
        val remoteTier = parseWireTier(remoteTierWire)
        val mergedTier = maxTier(local.tier, remoteTier)
        val requiresSecond = local.requiresSecondConfirm ||
            remoteRequiresSecondConfirm ||
            mergedTier == PluginPermissionTier.HIGH_RISK
        val mergedWarnings = (remoteWarnings.filter { it.isNotBlank() } + local.warnings).distinct()
        val mergedHighRisk = when {
            !requiresSecond -> emptyList()
            local.highRiskReasons.isNotEmpty() -> local.highRiskReasons
            remoteWarnings.isNotEmpty() -> remoteWarnings.filter { it.isNotBlank() }
            else -> listOf("该插件包含高敏风险项，必须经二次确认后才允许安装")
        }
        return PluginRiskReport(
            tier = if (requiresSecond) PluginPermissionTier.HIGH_RISK else mergedTier,
            requiresSecondConfirm = requiresSecond,
            highRiskReasons = mergedHighRisk,
            warnings = mergedWarnings,
        )
    }

    fun toWireTier(tier: PluginPermissionTier): String = when (tier) {
        PluginPermissionTier.STANDARD -> "TIER1_ROUTINE"
        PluginPermissionTier.PRIVACY -> "TIER2_PRIVACY"
        PluginPermissionTier.HIGH_RISK -> "TIER3_HIGH_RISK"
    }

    fun parseWireTier(raw: String?): PluginPermissionTier = when (raw?.trim()?.uppercase()) {
        "TIER3_HIGH_RISK", "HIGH_RISK" -> PluginPermissionTier.HIGH_RISK
        "TIER2_PRIVACY", "PRIVACY" -> PluginPermissionTier.PRIVACY
        else -> PluginPermissionTier.STANDARD
    }

    private fun maxTier(a: PluginPermissionTier, b: PluginPermissionTier): PluginPermissionTier =
        if (a.ordinal >= b.ordinal) a else b
}
