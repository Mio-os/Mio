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
import com.mine.mio.feature.tools.R

// 通道插件运行态与强力保活权限区：展示通道当前状态、前台保活服务态、忽略电池优化与自启动入口。
@Composable
internal fun PluginChannelStatusSection(
    status: ChannelStatus?,
    batteryIgnored: Boolean,
    daemonRunning: Boolean,
    onRequestBatteryOptimization: () -> Unit,
    onOpenAutoStartSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val statusText = formatChannelStatus(status)
    val daemonLabel = stringResource(R.string.tools_plugin_daemon_label)
    val daemonValue = stringResource(
        if (daemonRunning) R.string.tools_plugin_daemon_running else R.string.tools_plugin_daemon_idle,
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
            batteryIgnored = false,
            daemonRunning = true,
            onRequestBatteryOptimization = {},
            onOpenAutoStartSettings = {},
            modifier = Modifier.padding(Dimens.spacingL),
        )
    }
}
