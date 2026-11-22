package com.mine.minechat.feature.tools.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.minechat.core.designsystem.component.SegmentedChoiceRow
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.domain.tool.McpProtocolMode
import com.mine.minechat.core.domain.tool.McpServerStatus
import com.mine.minechat.core.model.McpTransport
import com.mine.minechat.feature.tools.McpServerDetailUiState
import com.mine.minechat.feature.tools.R

// 传输方式二选一：HTTP 在前（优先 2026-07-28 无状态，自动兼容回退 Streamable HTTP），SSE 保留兼容。
private val McpTransports = listOf(McpTransport.HTTP, McpTransport.SSE)

// 配置页：传输方式 + 名称 + 地址 + 请求头 + 协议诊断/OAuth 授权 + 启用 + 长时任务运行。
@Composable
fun McpServerConfigContent(
    uiState: McpServerDetailUiState,
    serverStatus: McpServerStatus?,
    onTransportChange: (McpTransport) -> Unit,
    onNameChange: (String) -> Unit,
    onUrlChange: (String) -> Unit,
    onHeadersChange: (String) -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    onLongTaskChange: (Boolean) -> Unit,
    onAuthorizeClick: () -> Unit,
    onClearAuthClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(
                start = Dimens.pageSideInset,
                end = Dimens.pageSideInset,
                top = LocalSettingsTabsTopInset.current + Dimens.spacingL,
                bottom = Dimens.segmentTabClearance,
            ),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
    ) {
        SegmentedChoiceRow(
            options = McpTransports,
            selected = uiState.transport,
            onSelect = onTransportChange,
            label = { it.name },
        )
        McpServerTextFields(uiState, onNameChange, onUrlChange, onHeadersChange)
        McpProtocolStatusLine(status = serverStatus)
        if (uiState.oauthAuthorized || serverStatus?.authRequired == true || uiState.oauthError != null) {
            McpOAuthRow(
                authorized = uiState.oauthAuthorized,
                busy = uiState.oauthBusy,
                authRequired = serverStatus?.authRequired == true,
                error = uiState.oauthError,
                onAuthorizeClick = onAuthorizeClick,
                onClearAuthClick = onClearAuthClick,
            )
        }
        McpSwitchRow(
            label = stringResource(R.string.tools_mcp_enabled),
            checked = uiState.enabled,
            onCheckedChange = onEnabledChange,
        )
        McpLongTaskRow(checked = uiState.longTask, onCheckedChange = onLongTaskChange)
    }
}

@Composable
private fun McpServerTextFields(
    uiState: McpServerDetailUiState,
    onNameChange: (String) -> Unit,
    onUrlChange: (String) -> Unit,
    onHeadersChange: (String) -> Unit,
) {
    EditorTextField(
        label = stringResource(R.string.tools_mcp_name),
        value = uiState.name,
        onValueChange = onNameChange,
    )
    EditorTextField(
        label = stringResource(R.string.tools_mcp_url),
        value = uiState.url,
        onValueChange = onUrlChange,
    )
    EditorTextField(
        label = stringResource(R.string.tools_mcp_headers),
        value = uiState.headersJson,
        onValueChange = onHeadersChange,
        minLines = 3,
        maxLines = Int.MAX_VALUE,
    )
}

// 运行时协商出的协议形态（仅已协商或存在可读错误时显示，无冗余占位）。
@Composable
private fun McpProtocolStatusLine(status: McpServerStatus?) {
    if (status == null) return
    val modeLabel = when (status.mode) {
        McpProtocolMode.STATELESS_HTTP -> stringResource(R.string.tools_mcp_protocol_stateless)
        McpProtocolMode.STREAMABLE_HTTP -> stringResource(R.string.tools_mcp_protocol_streamable)
        McpProtocolMode.LEGACY_SSE -> stringResource(R.string.tools_mcp_protocol_sse)
        null -> null
    }
    val summary = if (modeLabel != null) {
        buildList {
            add(modeLabel)
            status.protocolVersion?.takeIf { it.isNotBlank() }?.let(::add)
            if (status.supportsTasks) add(stringResource(R.string.tools_mcp_protocol_tasks))
        }.joinToString(" · ")
    } else {
        status.errorMessage?.takeIf { it.isNotBlank() }
    } ?: return
    Text(
        text = summary,
        style = MaterialTheme.typography.bodySmall,
        color = if (modeLabel != null) MaterialTheme.textColors.secondary else MaterialTheme.textColors.danger,
    )
}

// OAuth 2.1 授权行：按需出现（401 需授权或已授权），复用原生 TextButton。
@Composable
private fun McpOAuthRow(
    authorized: Boolean,
    busy: Boolean,
    authRequired: Boolean,
    error: String?,
    onAuthorizeClick: () -> Unit,
    onClearAuthClick: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.tools_mcp_oauth_label))
                val stateText = when {
                    authorized -> stringResource(R.string.tools_mcp_oauth_authorized)
                    authRequired -> stringResource(R.string.tools_mcp_oauth_required)
                    else -> null
                }
                if (stateText != null) {
                    Text(
                        text = stateText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (authorized) MaterialTheme.textColors.secondary else MaterialTheme.textColors.danger,
                    )
                }
            }
            if (authorized) {
                TextButton(onClick = onClearAuthClick, enabled = !busy) {
                    Text(stringResource(R.string.tools_mcp_oauth_clear), color = MaterialTheme.textColors.danger)
                }
            }
            TextButton(onClick = onAuthorizeClick, enabled = !busy) {
                Text(
                    stringResource(
                        when {
                            busy -> R.string.tools_mcp_oauth_opening
                            authorized -> R.string.tools_mcp_oauth_reauth
                            else -> R.string.tools_mcp_oauth_action
                        },
                    ),
                )
            }
        }
        if (!error.isNullOrBlank()) {
            Text(
                text = error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.danger,
            )
        }
    }
}

@Composable
private fun McpSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label)
        Spacer(Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun McpLongTaskRow(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
        McpSwitchRow(
            label = stringResource(R.string.tools_mcp_long_task),
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
        Text(
            text = stringResource(R.string.tools_mcp_long_task_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.textColors.secondary,
        )
    }
}
