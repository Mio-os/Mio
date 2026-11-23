package com.mine.mio.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.plugin.StagedPlugin

// 授权安装弹窗（D6 安装门）：展示 manifest 摘要（版本/权限/工具清单），用户确认才落地。
// 权限审核是提示注入自产插件威胁的最后闸——文案必须让用户看懂「装了什么、要什么权限」。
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
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                Text(stringResource(R.string.tools_plugin_install_version, m.version))
                Text(
                    stringResource(
                        R.string.tools_plugin_install_permissions,
                        m.permissions.joinToString(" / ").ifBlank { stringResource(R.string.tools_plugin_no_permission) },
                    ),
                )
                if (m.channel != null) {
                    Text(stringResource(R.string.tools_plugin_install_channel))
                }
                if (m.settings.isNotEmpty()) {
                    Text(stringResource(R.string.tools_plugin_install_settings, m.settings.size))
                }
                if (staged.skillNames.isNotEmpty()) {
                    Text(stringResource(R.string.tools_plugin_install_skills, staged.skillNames.joinToString(" · ")))
                }
                if (m.tools.isNotEmpty()) {
                    Text(stringResource(R.string.tools_plugin_install_tools))
                    m.tools.forEach { Text("· ${it.name}：${it.description}") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(R.string.tools_plugin_install_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.tools_plugin_cancel)) }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun PluginInstallDialogPreview() {
    MioTheme {
        PluginInstallDialog(
            staged = com.mine.mio.core.plugin.StagedPlugin(
                manifest = com.mine.mio.core.plugin.PluginManifest(
                    id = "weather",
                    name = "天气",
                    version = "1.0.0",
                    permissions = listOf("http"),
                    tools = listOf(
                        com.mine.mio.core.plugin.PluginToolSpec(name = "weather_query", description = "查询天气"),
                    ),
                ),
                stagingDir = java.io.File("."),
            ),
            onConfirm = {},
            onCancel = {},
        )
    }
}
