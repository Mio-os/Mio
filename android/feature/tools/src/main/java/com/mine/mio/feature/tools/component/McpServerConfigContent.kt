package com.mine.mio.feature.tools.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.MioSwitch
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.SegmentedChoiceRow
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.tool.McpProtocolMode
import com.mine.mio.core.domain.tool.McpServerStatus
import com.mine.mio.core.model.McpTransport
import com.mine.mio.feature.tools.McpHeaderEntry
import com.mine.mio.feature.tools.McpServerDetailUiState
import com.mine.mio.feature.tools.R

// 传输方式二选一：HTTP 在前（优先 2026-07-28 无状态，自动兼容回退 Streamable HTTP），SSE 保留兼容。
private val McpTransports = listOf(McpTransport.HTTP, McpTransport.SSE)

// 配置页：连接分组 + 请求头键值分组 + 运行与授权分组。
@Composable
fun McpServerConfigContent(
    uiState: McpServerDetailUiState,
    serverStatus: McpServerStatus?,
    onTransportChange: (McpTransport) -> Unit,
    onNameChange: (String) -> Unit,
    onUrlChange: (String) -> Unit,
    onAddHeader: () -> Unit,
    onHeaderKeyChange: (Long, String) -> Unit,
    onHeaderValueChange: (Long, String) -> Unit,
    onRemoveHeader: (Long) -> Unit,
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
        McpConnectionCard(
            uiState = uiState,
            serverStatus = serverStatus,
            onTransportChange = onTransportChange,
            onNameChange = onNameChange,
            onUrlChange = onUrlChange,
        )
        McpHeadersSection(
            headers = uiState.headers,
            onAddHeader = onAddHeader,
            onHeaderKeyChange = onHeaderKeyChange,
            onHeaderValueChange = onHeaderValueChange,
            onRemoveHeader = onRemoveHeader,
        )
        McpRuntimeGroup(
            uiState = uiState,
            serverStatus = serverStatus,
            onEnabledChange = onEnabledChange,
            onLongTaskChange = onLongTaskChange,
            onAuthorizeClick = onAuthorizeClick,
            onClearAuthClick = onClearAuthClick,
        )
    }
}

@Composable
private fun McpConnectionCard(
    uiState: McpServerDetailUiState,
    serverStatus: McpServerStatus?,
    onTransportChange: (McpTransport) -> Unit,
    onNameChange: (String) -> Unit,
    onUrlChange: (String) -> Unit,
) {
    val shape = MaterialTheme.mioShapes.shapeFor(MaterialTheme.mioShapes.groupOuterCorner)
    Column {
        Text(
            text = stringResource(R.string.tools_mcp_section_connection),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.styleColors.colorScheme.primary,
            modifier = Modifier.padding(start = Dimens.cardGroupTitleStart, bottom = Dimens.cardGroupTitleVertical),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null), shape),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .padding(Dimens.spacingL),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
            ) {
                SegmentedChoiceRow(
                    options = McpTransports,
                    selected = uiState.transport,
                    onSelect = onTransportChange,
                    label = { it.name },
                )
                EditorTextField(
                    label = stringResource(R.string.tools_mcp_name),
                    value = uiState.name,
                    onValueChange = onNameChange,
                    isError = uiState.nameError != null,
                    supportingText = uiState.nameError,
                )
                EditorTextField(
                    label = stringResource(R.string.tools_mcp_url),
                    value = uiState.url,
                    onValueChange = onUrlChange,
                    keyboardType = KeyboardType.Uri,
                    isError = uiState.urlError != null,
                    supportingText = uiState.urlError,
                )
                McpProtocolStatusLine(status = serverStatus)
            }
        }
    }
}

@Composable
private fun McpRuntimeGroup(
    uiState: McpServerDetailUiState,
    serverStatus: McpServerStatus?,
    onEnabledChange: (Boolean) -> Unit,
    onLongTaskChange: (Boolean) -> Unit,
    onAuthorizeClick: () -> Unit,
    onClearAuthClick: () -> Unit,
) {
    val showOAuth = uiState.oauthAuthorized || serverStatus?.authRequired == true || uiState.oauthError != null
    CardGroup(title = { Text(stringResource(R.string.tools_mcp_section_runtime)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.tools_mcp_enabled)) },
            trailingContent = { MioSwitch(checked = uiState.enabled, onCheckedChange = onEnabledChange) },
        )
        item(
            headlineContent = { Text(stringResource(R.string.tools_mcp_long_task)) },
            trailingContent = { MioSwitch(checked = uiState.longTask, onCheckedChange = onLongTaskChange) },
        )
        if (showOAuth) {
            item(
                headlineContent = { Text(stringResource(R.string.tools_mcp_oauth_label)) },
                supportingContent = { McpOAuthSupporting(uiState, serverStatus?.authRequired == true) },
                trailingContent = {
                    McpOAuthTrailing(
                        authorized = uiState.oauthAuthorized,
                        busy = uiState.oauthBusy,
                        onAuthorizeClick = onAuthorizeClick,
                        onClearAuthClick = onClearAuthClick,
                    )
                },
            )
        }
    }
}

@Composable
private fun McpOAuthSupporting(uiState: McpServerDetailUiState, authRequired: Boolean) {
    val (text, danger) = when {
        !uiState.oauthError.isNullOrBlank() -> uiState.oauthError to true
        uiState.oauthAuthorized -> stringResource(R.string.tools_mcp_oauth_authorized) to false
        authRequired -> stringResource(R.string.tools_mcp_oauth_required) to true
        else -> return
    }
    Text(
        text = text,
        color = if (danger) MaterialTheme.textColors.danger else MaterialTheme.textColors.secondary,
    )
}

@Composable
private fun McpOAuthTrailing(
    authorized: Boolean,
    busy: Boolean,
    onAuthorizeClick: () -> Unit,
    onClearAuthClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
    ) {
        if (authorized) {
            MioTextButton(
                onClick = onClearAuthClick,
                enabled = !busy,
                contentPadding = PaddingValues(horizontal = Dimens.spacingS, vertical = Dimens.spacingXs),
            ) {
                Text(
                    text = stringResource(R.string.tools_mcp_oauth_clear),
                    color = MaterialTheme.textColors.danger,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        MioTextButton(
            onClick = onAuthorizeClick,
            enabled = !busy,
            contentPadding = PaddingValues(horizontal = Dimens.spacingS, vertical = Dimens.spacingXs),
        ) {
            Text(
                text = stringResource(
                    when {
                        busy -> R.string.tools_mcp_oauth_opening
                        authorized -> R.string.tools_mcp_oauth_reauth
                        else -> R.string.tools_mcp_oauth_action
                    },
                ),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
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

@Preview(showBackground = true)
@Composable
private fun McpServerConfigContentPreview() {
    MioTheme {
        McpServerConfigContent(
            uiState = McpServerDetailUiState(
                serverId = "1",
                name = "文件系统",
                url = "https://mcp.example.com/mcp",
                headers = listOf(McpHeaderEntry(1L, "Authorization", "Bearer xxx")),
                oauthAuthorized = true,
            ),
            serverStatus = McpServerStatus(mode = McpProtocolMode.STATELESS_HTTP, protocolVersion = "2026-07-28"),
            onTransportChange = {},
            onNameChange = {},
            onUrlChange = {},
            onAddHeader = {},
            onHeaderKeyChange = { _, _ -> },
            onHeaderValueChange = { _, _ -> },
            onRemoveHeader = {},
            onEnabledChange = {},
            onLongTaskChange = {},
            onAuthorizeClick = {},
            onClearAuthClick = {},
        )
    }
}
