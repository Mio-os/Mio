package com.mine.mio.feature.tools.component

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.tool.DaemonState
import com.mine.mio.core.domain.tool.PluginRuntimeStatus
import com.mine.mio.feature.tools.R
import com.mine.mio.core.designsystem.component.MioSwitch

private val TrailingChevronSize = 18.dp

// 插件运行与开关分组：启用开关 +（仅后台插件）运行状态、后台保活服务与系统权限入口。
@Composable
internal fun PluginRuntimeStatusSection(
    enabled: Boolean,
    hasRuntime: Boolean,
    status: PluginRuntimeStatus?,
    daemonState: DaemonState,
    onEnabledChange: (Boolean) -> Unit,
    onOpenPermissions: (() -> Unit)? = null,
    showLocalDaemonControls: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val (statusLabel, statusColor) = runtimeStatusStyle(status)
    val statusDetail = runtimeStatusDetail(status)
    val daemonLabel = stringResource(
        if (daemonState.running) R.string.tools_plugin_daemon_running else R.string.tools_plugin_daemon_idle,
    )
    val daemonColor = when {
        daemonState.running -> MaterialTheme.textColors.success
        !daemonState.lastError.isNullOrBlank() -> MaterialTheme.textColors.danger
        else -> MaterialTheme.textColors.secondary
    }
    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.tools_plugin_section_runtime)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.tools_plugin_enabled)) },
            trailingContent = { MioSwitch(checked = enabled, onCheckedChange = onEnabledChange) },
        )
        if (hasRuntime) {
            item(
                headlineContent = { Text(stringResource(R.string.tools_plugin_runtime_status_label)) },
                supportingContent = statusDetail?.let { detail -> { Text(detail, color = statusColor) } },
                trailingContent = { Text(statusLabel, color = statusColor) },
            )
            if (showLocalDaemonControls) {
                item(
                    headlineContent = { Text(stringResource(R.string.tools_plugin_daemon_label)) },
                    supportingContent = daemonState.lastError?.takeIf(String::isNotBlank)?.let { err ->
                        { Text(err, color = MaterialTheme.textColors.danger) }
                    },
                    trailingContent = { Text(daemonLabel, color = daemonColor) },
                )
                if (onOpenPermissions != null) {
                    item(
                        onClick = onOpenPermissions,
                        headlineContent = { Text(stringResource(R.string.tools_plugin_system_permissions)) },
                        trailingContent = {
                            Icon(
                                imageVector = LocalMioIconPack.current.resolve(MioIconKey.ChevronRight),
                                contentDescription = null,
                                modifier = Modifier.size(TrailingChevronSize),
                                tint = MaterialTheme.styleColors.colorScheme.outline,
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun runtimeStatusStyle(status: PluginRuntimeStatus?): Pair<String, Color> = when (status?.state) {
    PluginRuntimeStatus.State.RUNNING ->
        stringResource(R.string.tools_plugin_runtime_running) to MaterialTheme.textColors.success
    PluginRuntimeStatus.State.MISSING_CONFIG ->
        stringResource(R.string.tools_plugin_runtime_missing) to MaterialTheme.textColors.warning
    PluginRuntimeStatus.State.ERROR ->
        stringResource(R.string.tools_plugin_runtime_error) to MaterialTheme.textColors.danger
    PluginRuntimeStatus.State.IDLE, null ->
        stringResource(R.string.tools_plugin_runtime_idle) to MaterialTheme.textColors.secondary
}

private fun runtimeStatusDetail(status: PluginRuntimeStatus?): String? {
    val detail = status?.detail?.trim().orEmpty()
    if (detail.isEmpty() || status?.state == PluginRuntimeStatus.State.RUNNING) return null
    return detail
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun PluginRuntimeStatusSectionPreview() {
    MioTheme {
        PluginRuntimeStatusSection(
            enabled = true,
            hasRuntime = true,
            status = PluginRuntimeStatus("tg", PluginRuntimeStatus.State.RUNNING),
            daemonState = DaemonState(running = true),
            onEnabledChange = {},
            onOpenPermissions = {},
        )
    }
}
