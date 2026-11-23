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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginPermissionTier
import com.mine.mio.core.plugin.PluginManifest
import com.mine.mio.core.plugin.PluginRuntimeSpec
import com.mine.mio.core.plugin.PluginToolSpec
import com.mine.mio.core.plugin.StagedPlugin

// 授权安装弹窗（D6 安装门）：按三档风险分级展示权限提醒（高危写入 / 隐私读取 / 基础白名单），用户确认才落地。
@Composable
internal fun PluginInstallDialog(
    staged: StagedPlugin,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val m = staged.manifest
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.tools_plugin_install_title, m.name)) },
        text = {
            PluginInstallDialogContent(staged = staged)
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(R.string.tools_plugin_install_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.tools_plugin_cancel)) }
        },
    )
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
                    runtime = PluginRuntimeSpec(onPoll = "on_poll", onEvent = "on_event", events = listOf("turn.ended")),
                    tools = listOf(PluginToolSpec(name = "telegram_send_message", description = "主动发送消息")),
                ),
                stagingDir = java.io.File("."),
            ),
            onConfirm = {},
            onCancel = {},
        )
    }
}
