package com.mine.mio.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.diagnostics.UiProbeState
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.settings.component.preferenceSwitch
import org.koin.androidx.compose.koinViewModel
import java.util.Locale
import com.mine.mio.core.designsystem.component.MioButton
import com.mine.mio.core.designsystem.component.MioOutlinedButton
import com.mine.mio.core.designsystem.component.MioSwitch
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioSpacing

// 偏好·调试子页：网络调试（持久化本机偏好）+ 界面/代理探针（纯内存态，重启应用自动关闭，明细入旁路文件）
@Composable
fun PreferenceDebugScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val probeState by viewModel.uiProbeState.collectAsStateWithLifecycle()
    val devController = viewModel.devStylePackController
    val debugTouchstoneStylesEnabled by devController.enabled.collectAsStateWithLifecycle()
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
        debugTouchstoneStylesAvailable = devController.isAvailable,
        debugTouchstoneStylesEnabled = debugTouchstoneStylesEnabled,
        onBack = onBack,
        onHttpBodyToggle = viewModel::onHttpBodyToggle,
        onUiPerfToggle = viewModel::onUiPerfProbeToggle,
        onScrollTraceToggle = viewModel::onScrollTraceProbeToggle,
        onAgentDebugToggle = viewModel::onAgentDebugProbeToggle,
        onDebugTouchstoneStylesToggle = devController::setEnabled,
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
    debugTouchstoneStylesAvailable: Boolean = false,
    debugTouchstoneStylesEnabled: Boolean = false,
    onBack: () -> Unit,
    onHttpBodyToggle: (Boolean) -> Unit,
    onUiPerfToggle: (Boolean) -> Unit,
    onScrollTraceToggle: (Boolean) -> Unit,
    onAgentDebugToggle: (Boolean) -> Unit,
    onDebugTouchstoneStylesToggle: (Boolean) -> Unit = {},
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
            if (debugTouchstoneStylesAvailable) {
                item(
                    headlineContent = { Text(stringResource(R.string.settings_item_debug_touchstone_styles)) },
                    supportingContent = { Text(stringResource(R.string.settings_item_debug_touchstone_styles_desc)) },
                    trailingContent = {
                        MioSwitch(
                            checked = debugTouchstoneStylesEnabled,
                            onCheckedChange = onDebugTouchstoneStylesToggle,
                            modifier = Modifier.testTag("debug_touchstone_styles_switch"),
                        )
                    },
                )
            }
        }
        CardGroup(title = { Text(stringResource(R.string.settings_sub_probe_file)) }) {
            item(
                headlineContent = { Text(stringResource(R.string.settings_item_probe_log_title)) },
                supportingContent = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m),
                    ) {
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
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
                        ) {
                            MioButton(
                                onClick = onExportProbeLogs,
                                enabled = probeState.hasLogFile,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_item_probe_export),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            MioOutlinedButton(
                                onClick = onClearProbeLogs,
                                enabled = probeState.hasLogFile,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_item_probe_clear),
                                    color = if (probeState.hasLogFile) {
                                        androidx.compose.material3.MaterialTheme.textColors.danger
                                    } else {
                                        androidx.compose.material3.MaterialTheme.textColors.secondary
                                    },
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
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
