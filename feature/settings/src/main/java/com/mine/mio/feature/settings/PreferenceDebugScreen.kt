package com.mine.mio.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.diagnostics.UiProbeState
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.settings.component.preferenceSwitch
import org.koin.androidx.compose.koinViewModel
import java.util.Locale

// 偏好·调试子页：网络调试（持久化本机偏好）+ 界面/代理探针（纯内存态，重启应用自动关闭，明细入旁路文件）
@Composable
fun PreferenceDebugScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val probeState by viewModel.uiProbeState.collectAsStateWithLifecycle()
    val snackbar = rememberAppSnackbarState()
    val context = LocalContext.current
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        uri?.let {
            viewModel.onExportUiProbeLogs(context, it) { ok ->
                snackbar.show(
                    context.getString(
                        if (ok) R.string.settings_debug_probe_export_success
                        else R.string.settings_debug_probe_export_failed,
                    ),
                    if (ok) AppSnackbarType.Success else AppSnackbarType.Error,
                )
            }
        }
    }
    PreferenceDebugScreenContent(
        httpBody = uiState.httpBody,
        probeState = probeState,
        onBack = onBack,
        onHttpBodyToggle = viewModel::onHttpBodyToggle,
        onUiPerfToggle = viewModel::onUiPerfProbeToggle,
        onScrollTraceToggle = viewModel::onScrollTraceProbeToggle,
        onAgentDebugToggle = viewModel::onAgentDebugProbeToggle,
        onExportProbeLogs = { exportLauncher.launch(probeState.exportFileName) },
        onClearProbeLogs = {
            viewModel.onClearUiProbeLogs()
            snackbar.show(
                context.getString(R.string.settings_debug_probe_cleared),
                AppSnackbarType.Success,
            )
        },
    )
}

@Composable
private fun PreferenceDebugScreenContent(
    httpBody: Boolean,
    probeState: UiProbeState,
    onBack: () -> Unit,
    onHttpBodyToggle: (Boolean) -> Unit,
    onUiPerfToggle: (Boolean) -> Unit,
    onScrollTraceToggle: (Boolean) -> Unit,
    onAgentDebugToggle: (Boolean) -> Unit,
    onExportProbeLogs: () -> Unit,
    onClearProbeLogs: () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.settings_group_debug),
        onBack = onBack,
    ) {
        CardGroup(title = { Text(stringResource(R.string.settings_sub_network)) }) {
            preferenceSwitch(R.string.settings_item_http_body, R.string.settings_item_http_body_desc, httpBody, onHttpBodyToggle)
        }
        CardGroup(title = { Text(stringResource(R.string.settings_sub_ui_debug)) }) {
            preferenceSwitch(
                R.string.settings_item_ui_perf_probe,
                R.string.settings_item_ui_perf_probe_desc,
                probeState.uiPerfOn,
                onUiPerfToggle,
            )
            preferenceSwitch(
                R.string.settings_item_scroll_trace_probe,
                R.string.settings_item_scroll_trace_probe_desc,
                probeState.scrollTraceOn,
                onScrollTraceToggle,
            )
            preferenceSwitch(
                R.string.settings_item_agent_debug_probe,
                R.string.settings_item_agent_debug_probe_desc,
                probeState.agentDebugOn,
                onAgentDebugToggle,
            )
        }
        CardGroup(title = { Text(stringResource(R.string.settings_sub_probe_file)) }) {
            item(
                onClick = if (probeState.hasLogFile) onExportProbeLogs else null,
                headlineContent = {
                    Text(
                        text = stringResource(R.string.settings_item_probe_export),
                        color = if (probeState.hasLogFile) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                },
                supportingContent = {
                    val statusText = if (probeState.hasLogFile) {
                        stringResource(
                            R.string.settings_debug_probe_file_status,
                            probeState.lineCount,
                            formatProbeFileSize(probeState.fileBytes),
                        )
                    } else {
                        stringResource(R.string.settings_debug_probe_file_empty)
                    }
                    Text(statusText)
                },
            )
            item(
                onClick = if (probeState.hasLogFile) onClearProbeLogs else null,
                headlineContent = {
                    Text(
                        text = stringResource(R.string.settings_item_probe_clear),
                        color = if (probeState.hasLogFile) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                },
            )
        }
    }
}

internal fun formatProbeFileSize(bytes: Long): String = when {
    bytes < 1024L -> "${bytes} B"
    bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
}

@Preview(showBackground = true)
@Composable
private fun PreferenceDebugScreenPreview() {
    MioTheme {
        PreferenceDebugScreenContent(
            httpBody = false,
            probeState = UiProbeState(uiPerfOn = true, lineCount = 1280, fileBytes = 152_400),
            onBack = {},
            onHttpBodyToggle = {},
            onUiPerfToggle = {},
            onScrollTraceToggle = {},
            onAgentDebugToggle = {},
            onExportProbeLogs = {},
            onClearProbeLogs = {},
        )
    }
}
