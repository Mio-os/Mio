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
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.remote.LocalNodeServerState
import com.mine.mio.core.model.NodeRuntimeMode
import com.mine.mio.feature.settings.LocalServerPortEditorState
import com.mine.mio.feature.settings.R

private val LocalServerCardCorner = 12.dp

// 本机控制大卡片：单进程运行引擎（Rust 默认 / JVM 备用）+ 主进程内热切换局域网开放（端口/令牌），复用公共 CardGroup。
@Composable
internal fun LocalNodeServerCard(
    state: LocalNodeServerState,
    busy: Boolean,
    onSelectRustEngine: (Boolean) -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onToggleServerMode: (Boolean) -> Unit = {},
    onToggleExposeLan: (Boolean) -> Unit,
    onOpenPortEditor: () -> Unit,
    onCopyAddress: (String) -> Unit,
    onCopyToken: () -> Unit,
    onRotateToken: () -> Unit,
    modifier: Modifier = Modifier,
    showTitle: Boolean = true,
) {
    val engineSupporting = if (!state.rustEngineAvailable && !state.useRustEngine) {
        stringResource(R.string.settings_local_engine_rust_unavailable)
    } else {
        stringResource(R.string.settings_local_engine_desc)
    }

    val lanSupporting = when {
        !state.useRustEngine -> stringResource(R.string.settings_local_server_expose_lan_jvm_hint)
        state.starting -> stringResource(R.string.settings_local_server_mode_embedded_rust_starting)
        !state.lastError.isNullOrBlank() && !state.running -> state.lastError.orEmpty()
        !state.exposeLan && state.loopbackUrl.isNotBlank() ->
            stringResource(R.string.settings_local_server_mode_embedded_rust, state.loopbackUrl)
        !state.exposeLan -> stringResource(R.string.settings_local_server_loopback_only)
        state.lanUrls.isNotEmpty() -> state.lanUrls.joinToString(" · ")
        else -> stringResource(R.string.settings_local_server_lan_pending)
    }

    CardGroup(
        modifier = modifier,
        title = if (showTitle) ({ Text(stringResource(R.string.settings_local_server_section)) }) else null,
        outerCorner = LocalServerCardCorner,
    ) {
        item(
            headlineContent = { Text(stringResource(R.string.settings_local_engine_title)) },
            supportingContent = { Text(engineSupporting) },
            trailingContent = {
                LocalEngineChip(
                    useRustEngine = state.useRustEngine,
                    rustAvailable = state.rustEngineAvailable,
                    enabled = !busy && !state.starting,
                    onSelectRustEngine = onSelectRustEngine,
                )
            },
        )
        item(
            onClick = when {
                !state.useRustEngine -> null
                state.exposeLan && state.lanUrls.isNotEmpty() -> ({ onCopyAddress(state.lanUrls.first()) })
                !busy && !state.starting -> ({ onToggleExposeLan(!state.exposeLan) })
                else -> null
            },
            headlineContent = { Text(stringResource(R.string.settings_local_server_expose_lan)) },
            supportingContent = {
                Text(
                    text = lanSupporting,
                    color = if (state.useRustEngine && !state.lastError.isNullOrBlank() && !state.running) {
                        MaterialTheme.textColors.danger
                    } else {
                        MaterialTheme.textColors.secondary
                    },
                )
            },
            trailingContent = {
                Switch(
                    checked = state.useRustEngine && state.exposeLan,
                    onCheckedChange = onToggleExposeLan,
                    enabled = state.useRustEngine && !busy && !state.starting,
                )
            },
        )
        if (state.useRustEngine && state.exposeLan) {
            item(
                onClick = if (!busy && !state.starting) onOpenPortEditor else null,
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
                    TextButton(onClick = onRotateToken, enabled = !busy && !state.starting) {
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
                state = LocalNodeServerState(mode = NodeRuntimeMode.EMBEDDED, rustEngineAvailable = true),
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
                    mode = NodeRuntimeMode.EMBEDDED,
                    useRustEngine = true,
                    rustEngineAvailable = true,
                    running = true,
                    port = 8765,
                    exposeLan = true,
                    token = "abcdefgh1234567890",
                    loopbackUrl = "http://127.0.0.1:8765",
                    lanUrls = listOf("http://192.168.1.8:8765"),
                    processPid = 18432,
                ),
                busy = false,
                onToggleExposeLan = {},
                onOpenPortEditor = {},
                onCopyAddress = {},
                onCopyToken = {},
                onRotateToken = {},
            )
        }
    }
}
