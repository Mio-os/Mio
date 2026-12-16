package com.mine.mio.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginPermissionTier
import com.mine.mio.core.model.McpTransport
import com.mine.mio.core.plugin.PluginManifest
import com.mine.mio.core.plugin.PluginRuntimeSpec
import com.mine.mio.core.plugin.PluginToolSpec
import com.mine.mio.core.plugin.StagedPlugin

// 授权安装弹窗（D6 安装门 + 三档 Harness 围栏）：
// 一级无警告一次安装；二级显式提醒一次安装；含任意三级（HIGH_RISK）权限时，点「安装」后强制弹二次确认。
@Composable
internal fun PluginInstallDialog(
    staged: StagedPlugin,
    onConfirm: (confirmHighRisk: Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    val m = staged.manifest
    val highRiskReasons = remember(m) { collectHighRiskReasons(m) }
    var confirmingHighRisk by remember(m.id, staged.stagingDir) { mutableStateOf(false) }

    if (confirmingHighRisk && highRiskReasons.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { confirmingHighRisk = false },
            title = {
                Text(
                    text = stringResource(R.string.tools_plugin_high_risk_confirm_title),
                    color = MaterialTheme.colorScheme.error,
                )
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                ) {
                    Text(stringResource(R.string.tools_plugin_high_risk_confirm_intro, m.name))
                    highRiskReasons.forEach { reason ->
                        Text(
                            text = "· $reason",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { onConfirm(true) }) {
                    Text(
                        text = stringResource(R.string.tools_plugin_high_risk_confirm_action),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingHighRisk = false }) {
                    Text(stringResource(R.string.tools_plugin_cancel))
                }
            },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.tools_plugin_install_title, m.name)) },
        text = {
            PluginInstallDialogContent(staged = staged)
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (highRiskReasons.isNotEmpty()) confirmingHighRisk = true else onConfirm(false)
                },
            ) { Text(stringResource(R.string.tools_plugin_install_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.tools_plugin_cancel)) }
        },
    )
}

private val RUST_TIER3_ALIASES = setOf(
    "shell", "exec", "fs.write", "fs.host", "fs.all", "system", "browser", "env", "process",
)

// 对齐双核 classify_risk / PluginManager 三级高敏围栏：除三级权限外，STDIO 本地 MCP 与未显式申报 agent.hooks 的钩子均须二次确认。
internal fun collectHighRiskReasons(manifest: PluginManifest): List<String> = buildList {
    PluginPermission.resolveAll(manifest.permissions)
        .filter { it.tier == PluginPermissionTier.HIGH_RISK }
        .forEach { perm -> add("${perm.title}：${perm.description}") }
    manifest.permissions.forEach { raw ->
        val norm = raw.trim().lowercase()
        val isAlias = norm in RUST_TIER3_ALIASES || RUST_TIER3_ALIASES.any { norm.startsWith("$it:") }
        if (isAlias && PluginPermission.fromKey(raw) == null) {
            add("高敏宿主权限「$raw」：可能读写宿主机敏感数据或执行外部控制")
        }
    }
    manifest.mcpServers
        .filter { it.transport == McpTransport.STDIO }
        .forEach { srv ->
            val label = srv.name.ifBlank { srv.id }
            add("本地 STDIO MCP 服务「$label」：将直接在本机启动外部子进程")
        }
    if (manifest.hooks.isNotEmpty() && manifest.permissions.none { it.equals("agent.hooks", ignoreCase = true) }) {
        add("运行时钩子（${manifest.hooks.size} 项）：可拦截或改写每轮模型与工具流转")
    }
}

@Composable
private fun PluginInstallDialogContent(staged: StagedPlugin) {
    val m = staged.manifest
    val resolved = PluginPermission.resolveAll(m.permissions)
    val highRisk = resolved.filter { it.tier == PluginPermissionTier.HIGH_RISK }
    val privacy = resolved.filter { it.tier == PluginPermissionTier.PRIVACY }
    val standard = resolved.filter { it.tier == PluginPermissionTier.STANDARD }

    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        Text(
            text = if (m.hasMioExtension) "形态：Mio QuickJS 扩展" else "形态：Agent Plugins 1.0 · 纯社区包 (Skills/MCP)",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(stringResource(R.string.tools_plugin_install_version, m.version))
        if (resolved.isEmpty()) {
            Text(stringResource(R.string.tools_plugin_install_permissions, stringResource(R.string.tools_plugin_no_permission)))
        } else {
            PermissionTierBlock(
                header = stringResource(R.string.tools_plugin_perm_tier_high_risk),
                items = highRisk,
                color = MaterialTheme.colorScheme.error,
                showDescription = true,
            )
            PermissionTierBlock(
                header = stringResource(R.string.tools_plugin_perm_tier_privacy),
                items = privacy,
                color = MaterialTheme.colorScheme.primary,
                showDescription = true,
            )
            PermissionTierBlock(
                header = stringResource(R.string.tools_plugin_perm_tier_standard),
                items = standard,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                showDescription = false,
            )
        }
        if (m.runtime != null) Text(stringResource(R.string.tools_plugin_install_runtime))
        if (m.settings.isNotEmpty()) Text(stringResource(R.string.tools_plugin_install_settings, m.settings.size))
        if (staged.skillNames.isNotEmpty()) {
            Text(stringResource(R.string.tools_plugin_install_skills, staged.skillNames.joinToString(" · ")))
        }
        if (m.mcpServers.isNotEmpty()) {
            Text("附带 MCP 服务：${m.mcpServers.joinToString(" · ") { it.name.ifBlank { it.id } }}")
        }
        if (m.tools.isNotEmpty()) {
            Text(stringResource(R.string.tools_plugin_install_tools))
            m.tools.forEach { Text("· ${it.name}：${it.description}") }
        }
    }
}

@Composable
private fun PermissionTierBlock(
    header: String,
    items: List<PluginPermission>,
    color: Color,
    showDescription: Boolean,
) {
    if (items.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
        Text(text = header, color = color, style = MaterialTheme.typography.labelLarge)
        items.forEach { perm ->
            val line = if (showDescription) "· ${perm.title}：${perm.description}" else "· ${perm.title}"
            Text(text = line, color = color, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PluginInstallDialogPreview() {
    MioTheme {
        PluginInstallDialog(
            staged = StagedPlugin(
                manifest = PluginManifest(
                    id = "telegram_bot",
                    name = "Telegram Bot",
                    version = "2.0.0",
                    permissions = listOf("http", "runtime", "agent.send", "sessions.read", "sessions.write"),
                    runtime = PluginRuntimeSpec(onPoll = "on_poll", onEvent = "on_event", events = listOf("turn.committed", "turn.error")),
                    tools = listOf(PluginToolSpec(name = "telegram_send_message", description = "主动发送消息")),
                ),
                stagingDir = java.io.File("."),
            ),
            onConfirm = { _ -> },
            onCancel = {},
        )
    }
}
