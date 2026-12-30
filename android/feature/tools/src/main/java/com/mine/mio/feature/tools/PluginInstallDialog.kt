package com.mine.mio.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginPermissionTier
import com.mine.mio.core.plugin.PluginManifest
import com.mine.mio.core.plugin.PluginRiskClassifier
import com.mine.mio.core.plugin.PluginRuntimeSpec
import com.mine.mio.core.plugin.PluginToolSpec
import com.mine.mio.core.plugin.StagedPlugin
import com.mine.mio.core.designsystem.component.MioAlertDialog
import com.mine.mio.core.designsystem.component.MioTextButton

// 授权安装弹窗（D6 安装门 + 三档 Harness 围栏）：
// 一级无警告一次安装；二级显式提醒一次安装；含任意三级（HIGH_RISK）权限时，点「安装」后强制弹二次确认。
@Composable
internal fun PluginInstallDialog(
    staged: StagedPlugin,
    onConfirm: (confirmHighRisk: Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    val m = staged.manifest
    val highRiskReasons = remember(staged) { resolveHighRiskReasons(staged) }
    var confirmingHighRisk by remember(m.id, staged.stagingDir) { mutableStateOf(false) }

    if (confirmingHighRisk && highRiskReasons.isNotEmpty()) {
        MioAlertDialog(
            onDismissRequest = { confirmingHighRisk = false },
            title = {
                Text(
                    text = stringResource(R.string.tools_plugin_high_risk_confirm_title),
                    color = MaterialTheme.styleColors.colorScheme.error,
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
                            color = MaterialTheme.styleColors.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                MioTextButton(onClick = { onConfirm(true) }) {
                    Text(
                        text = stringResource(R.string.tools_plugin_high_risk_confirm_action),
                        color = MaterialTheme.styleColors.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                MioTextButton(onClick = { confirmingHighRisk = false }) {
                    Text(stringResource(R.string.tools_plugin_cancel))
                }
            },
        )
        return
    }

    MioAlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.tools_plugin_install_title, m.name)) },
        text = {
            PluginInstallDialogContent(staged = staged)
        },
        confirmButton = {
            MioTextButton(
                onClick = {
                    if (highRiskReasons.isNotEmpty()) confirmingHighRisk = true else onConfirm(false)
                },
            ) { Text(stringResource(R.string.tools_plugin_install_confirm)) }
        },
        dismissButton = {
            MioTextButton(onClick = onCancel) { Text(stringResource(R.string.tools_plugin_cancel)) }
        },
    )
}

// 直接消费后端/核心 `PluginRiskClassifier` 产出的权威风险报告，彻底移除 UI 侧硬编码别名表与重复推断。
internal fun resolveHighRiskReasons(staged: StagedPlugin): List<String> = when {
    staged.risk.highRiskReasons.isNotEmpty() -> staged.risk.highRiskReasons
    staged.risk.requiresSecondConfirm -> staged.risk.warnings.ifEmpty {
        listOf("该插件包含高敏风险项，必须经二次确认后才允许安装")
    }
    else -> emptyList()
}

internal fun collectHighRiskReasons(manifest: PluginManifest): List<String> =
    PluginRiskClassifier.classify(manifest).highRiskReasons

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
                color = MaterialTheme.styleColors.colorScheme.error,
                showDescription = true,
            )
            PermissionTierBlock(
                header = stringResource(R.string.tools_plugin_perm_tier_privacy),
                items = privacy,
                color = MaterialTheme.styleColors.colorScheme.primary,
                showDescription = true,
            )
            PermissionTierBlock(
                header = stringResource(R.string.tools_plugin_perm_tier_standard),
                items = standard,
                color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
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
