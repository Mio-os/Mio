package com.mine.mio.feature.tools.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.ReadOnlyFieldRow
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.tool.DaemonState
import com.mine.mio.core.domain.tool.PluginRuntimeStatus
import com.mine.mio.feature.tools.R

// 后台插件运行态与强力保活权限区：展示运行态、前台保活服务态（含报错透出）与系统保活权限快捷入口。
@Composable
internal fun PluginRuntimeStatusSection(
    status: PluginRuntimeStatus?,
    daemonState: DaemonState,
    batteryIgnored: Boolean,
    notificationAllowed: Boolean,
    onRequestBatteryOptimization: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenAutoStartSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val statusText = formatRuntimeStatus(status)
    val daemonValue = when {
        daemonState.running -> stringResource(R.string.tools_plugin_daemon_running)
        !daemonState.lastError.isNullOrBlank() -> daemonState.lastError!!
        else -> stringResource(R.string.tools_plugin_daemon_idle)
    }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        ReadOnlyFieldRow(
            label = stringResource(R.string.tools_plugin_runtime_status_label),
            value = statusText,
        )
        ReadOnlyFieldRow(
            label = stringResource(R.string.tools_plugin_daemon_label),
            value = daemonValue,
        )
        CardGroup(title = { Text(stringResource(R.string.tools_plugin_keepalive_section)) }) {
            item(
                onClick = onOpenNotificationSettings,
                headlineContent = { Text(stringResource(R.string.tools_plugin_notify_title)) },
                supportingContent = {
                    Text(
                        stringResource(
                            if (notificationAllowed) R.string.tools_plugin_notify_granted else R.string.tools_plugin_notify_needed,
                        ),
                    )
                },
            )
            item(
                onClick = onRequestBatteryOptimization,
                headlineContent = { Text(stringResource(R.string.tools_plugin_battery_title)) },
                supportingContent = {
                    Text(
                        stringResource(
                            if (batteryIgnored) R.string.tools_plugin_battery_granted else R.string.tools_plugin_battery_needed,
                        ),
                    )
                },
            )
            item(
                onClick = onOpenAutoStartSettings,
                headlineContent = { Text(stringResource(R.string.tools_plugin_autostart_title)) },
                supportingContent = { Text(stringResource(R.string.tools_plugin_autostart_desc)) },
            )
        }
    }
}

@Composable
private fun formatRuntimeStatus(status: PluginRuntimeStatus?): String {
    if (status == null) return stringResource(R.string.tools_plugin_runtime_idle)
    return when (status.state) {
        PluginRuntimeStatus.State.RUNNING -> stringResource(R.string.tools_plugin_runtime_running)
        PluginRuntimeStatus.State.MISSING_CONFIG -> status.detail.ifBlank { stringResource(R.string.tools_plugin_runtime_missing) }
        PluginRuntimeStatus.State.ERROR -> status.detail.ifBlank { stringResource(R.string.tools_plugin_runtime_error) }
        PluginRuntimeStatus.State.IDLE -> stringResource(R.string.tools_plugin_runtime_idle)
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun PluginRuntimeStatusSectionPreview() {
    MioTheme {
        PluginRuntimeStatusSection(
            status = PluginRuntimeStatus("tg", PluginRuntimeStatus.State.RUNNING, "运行中"),
            daemonState = DaemonState(running = true),
            batteryIgnored = true,
            notificationAllowed = true,
            onRequestBatteryOptimization = {},
            onOpenNotificationSettings = {},
            onOpenAutoStartSettings = {},
            modifier = Modifier.padding(Dimens.spacingL),
        )
    }
}
