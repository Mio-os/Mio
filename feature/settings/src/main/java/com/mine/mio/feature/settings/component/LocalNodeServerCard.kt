package com.mine.mio.feature.settings.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.remote.LocalNodeServerState
import com.mine.mio.core.model.NodeRuntimeMode
import com.mine.mio.feature.settings.LocalServerPortEditorState
import com.mine.mio.feature.settings.R

private val LocalServerCardCorner = 12.dp

// 本机独立 Server 控制卡：复用公共 CardGroup，外圆角对齐上方 EntityCard（Medium 12dp）。
@Composable
internal fun LocalNodeServerCard(
    state: LocalNodeServerState,
    busy: Boolean,
    onToggleServerMode: (Boolean) -> Unit,
    onToggleRustEngine: (Boolean) -> Unit = {},
    onToggleExposeLan: (Boolean) -> Unit,
    onOpenPortEditor: () -> Unit,
    onCopyAddress: (String) -> Unit,
    onCopyToken: () -> Unit,
    onRotateToken: () -> Unit,
    modifier: Modifier = Modifier,
    showTitle: Boolean = true,
) {
    val statusText = when {
        !state.isServerMode && state.useRustEngine && state.starting ->
            stringResource(R.string.settings_local_server_mode_embedded_rust_starting)
        !state.isServerMode && state.useRustEngine && state.loopbackUrl.isNotBlank() ->
            stringResource(R.string.settings_local_server_mode_embedded_rust, state.loopbackUrl)
        !state.isServerMode && state.useRustEngine && !state.lastError.isNullOrBlank() ->
            state.lastError.orEmpty()
        !state.isServerMode -> stringResource(R.string.settings_local_server_mode_embedded)
        state.starting -> stringResource(R.string.settings_local_server_mode_starting)
        state.running && state.processPid != null ->
            stringResource(R.string.settings_local_server_mode_running_pid, state.processPid!!, state.loopbackUrl)
        state.running -> stringResource(R.string.settings_local_server_mode_running, state.loopbackUrl)
        !state.lastError.isNullOrBlank() -> state.lastError.orEmpty()
        else -> state.loopbackUrl
    }

    val engineSummary = when {
        !state.rustEngineAvailable -> stringResource(R.string.settings_local_server_rust_engine_unavailable)
        state.useRustEngine && state.isServerMode -> stringResource(R.string.settings_local_server_rust_engine_on_server)
        state.useRustEngine -> stringResource(R.string.settings_local_server_rust_engine_on_embedded)
        else -> stringResource(R.string.settings_local_server_rust_engine_off)
    }

    val lanSummary = when {
        !state.exposeLan -> stringResource(R.string.settings_local_server_loopback_only)
        state.lanUrls.isNotEmpty() -> state.lanUrls.joinToString(" · ")
        else -> stringResource(R.string.settings_local_server_lan_pending)
    }

    CardGroup(
        modifier = modifier,
        title = if (showTitle) ({ Text(stringResource(R.string.settings_local_server_section)) }) else null,
        outerCorner = LocalServerCardCorner,
    ) {
        val engineToggleEnabled = !busy && (state.rustEngineAvailable || state.useRustEngine)
        item(
            onClick = if (engineToggleEnabled) ({ onToggleRustEngine(!state.useRustEngine) }) else null,
            headlineContent = { Text(stringResource(R.string.settings_local_server_rust_engine)) },
            supportingContent = { Text(engineSummary) },
            trailingContent = {
                Switch(
                    checked = state.useRustEngine,
                    onCheckedChange = onToggleRustEngine,
                    enabled = engineToggleEnabled,
                )
            },
        )
        item(
            onClick = if (!busy) ({ onToggleServerMode(!state.isServerMode) }) else null,
            headlineContent = { Text(stringResource(R.string.settings_local_server_mode)) },
            supportingContent = {
                Text(
                    text = statusText,
                    color = if (!state.lastError.isNullOrBlank() && !state.running) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            },
            trailingContent = {
                Switch(
                    checked = state.isServerMode,
                    onCheckedChange = onToggleServerMode,
                    enabled = !busy,
                )
            },
        )
        if (state.isServerMode) {
            item(
                onClick = if (state.exposeLan && state.lanUrls.isNotEmpty()) {
                    { onCopyAddress(state.lanUrls.first()) }
                } else if (!busy) {
                    { onToggleExposeLan(!state.exposeLan) }
                } else {
                    null
                },
                headlineContent = { Text(stringResource(R.string.settings_local_server_expose_lan)) },
                supportingContent = { Text(lanSummary) },
                trailingContent = {
                    Switch(
                        checked = state.exposeLan,
                        onCheckedChange = onToggleExposeLan,
                        enabled = !busy,
                    )
                },
            )
            item(
                onClick = if (!busy) onOpenPortEditor else null,
                headlineContent = { Text(stringResource(R.string.settings_local_server_port)) },
                supportingContent = { Text(state.port.toString()) },
            )
            val maskedToken = if (state.token.length > 6) {
                "••••••••${state.token.takeLast(6)}"
            } else {
                state.token
            }
            item(
                onClick = if (state.token.isNotBlank()) onCopyToken else null,
                headlineContent = { Text(stringResource(R.string.settings_local_server_token)) },
                supportingContent = { Text(maskedToken) },
                trailingContent = {
                    TextButton(onClick = onRotateToken, enabled = !busy) {
                        Text(stringResource(R.string.settings_local_server_token_rotate))
                    }
                },
            )
        }
    }
}

@Composable
internal fun LocalServerPortDialog(
    state: LocalServerPortEditorState,
    onPortChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_local_server_port_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                EditorTextField(
                    label = stringResource(R.string.settings_local_server_port),
                    value = state.portText,
                    onValueChange = onPortChange,
                    keyboardType = KeyboardType.Number,
                    isError = state.errorMessage != null,
                    supportingText = state.errorMessage,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = state.portText.isNotBlank()) {
                Text(stringResource(R.string.settings_theme_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.settings_server_node_cancel))
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun LocalNodeServerCardPreview() {
    MioTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        ) {
            LocalNodeServerCard(
                state = LocalNodeServerState(mode = NodeRuntimeMode.EMBEDDED),
                busy = false,
                onToggleServerMode = {},
                onToggleExposeLan = {},
                onOpenPortEditor = {},
                onCopyAddress = {},
                onCopyToken = {},
                onRotateToken = {},
            )
            LocalNodeServerCard(
                state = LocalNodeServerState(
                    mode = NodeRuntimeMode.SERVER,
                    running = true,
                    port = 8765,
                    exposeLan = true,
                    token = "abcdefgh1234567890",
                    loopbackUrl = "http://127.0.0.1:8765",
                    lanUrls = listOf("http://192.168.1.8:8765"),
                    processPid = 18432,
                ),
                busy = false,
                onToggleServerMode = {},
                onToggleExposeLan = {},
                onOpenPortEditor = {},
                onCopyAddress = {},
                onCopyToken = {},
                onRotateToken = {},
            )
        }
    }
}
