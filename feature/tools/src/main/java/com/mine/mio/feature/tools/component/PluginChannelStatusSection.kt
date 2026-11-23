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
import com.mine.mio.core.domain.tool.ChannelStatus
import com.mine.mio.core.domain.tool.DaemonState
import com.mine.mio.feature.tools.R

// 通道插件运行态与强力保活权限区：实时展示通道状态、前台保活服务态（含报错透出）、通知/电池优化/自启动入口。
@Composable
internal fun PluginChannelStatusSection(
    status: ChannelStatus?,
    daemonState: DaemonState,
    batteryIgnored: Boolean,
    notificationAllowed: Boolean,
    onRequestBatteryOptimization: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenAutoStartSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val statusText = formatChannelStatus(status)
    val daemonLabel = stringResource(R.string.tools_plugin_daemon_label)
    val daemonValue = when {
        daemonState.running -> stringResource(R.string.tools_plugin_daemon_running)
        !daemonState.lastError.isNullOrBlank() -> daemonState.lastError!!
        else -> stringResource(R.string.tools_plugin_daemon_idle)
    }
    val notifyTitle = stringResource(R.string.tools_plugin_notify_title)
    val notifyDesc = stringResource(
        if (notificationAllowed) R.string.tools_plugin_notify_granted else R.string.tools_plugin_notify_needed,
    )
    val batteryTitle = stringResource(R.string.tools_plugin_battery_title)
    val batteryDesc = stringResource(
        if (batteryIgnored) R.string.tools_plugin_battery_granted else R.string.tools_plugin_battery_needed,
    )
    val autoStartTitle = stringResource(R.string.tools_plugin_autostart_title)
    val autoStartDesc = stringResource(R.string.tools_plugin_autostart_desc)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        ReadOnlyFieldRow(
            label = stringResource(R.string.tools_plugin_channel_status_label),
            value = statusText,
        )
        ReadOnlyFieldRow(
            label = daemonLabel,
            value = daemonValue,
        )
        CardGroup(title = { Text(stringResource(R.string.tools_plugin_keepalive_section)) }) {
            item(
                onClick = onOpenNotificationSettings,
                headlineContent = { Text(notifyTitle) },
                supportingContent = { Text(notifyDesc) },
            )
            item(
                onClick = onRequestBatteryOptimization,
                headlineContent = { Text(batteryTitle) },
                supportingContent = { Text(batteryDesc) },
            )
            item(
                onClick = onOpenAutoStartSettings,
                headlineContent = { Text(autoStartTitle) },
                supportingContent = { Text(autoStartDesc) },
            )
        }
    }
}

@Composable
private fun formatChannelStatus(status: ChannelStatus?): String {
    if (status == null) return stringResource(R.string.tools_plugin_channel_idle)
    val base = when (status.state) {
        ChannelStatus.State.RUNNING -> stringResource(R.string.tools_plugin_channel_running)
        ChannelStatus.State.MISSING_CONFIG -> status.detail.ifBlank { stringResource(R.string.tools_plugin_channel_missing) }
        ChannelStatus.State.ERROR -> status.detail.ifBlank { stringResource(R.string.tools_plugin_channel_error) }
        ChannelStatus.State.IDLE -> stringResource(R.string.tools_plugin_channel_idle)
    }
    return if (status.state == ChannelStatus.State.RUNNING && status.activeRoutes > 0) {
        "$base · ${status.activeRoutes} 会话"
    } else {
        base
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun PluginChannelStatusSectionPreview() {
    MioTheme {
        PluginChannelStatusSection(
            status = ChannelStatus("tg", ChannelStatus.State.RUNNING, "运行中", activeRoutes = 2),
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
