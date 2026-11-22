package com.mine.minechat.feature.tools.component

import com.mine.minechat.core.designsystem.component.LocalSettingsTabsTopInset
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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.SegmentedChoiceRow
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.McpTransport
import com.mine.minechat.feature.tools.McpServerDetailUiState
import com.mine.minechat.feature.tools.R

// 传输方式二选的可选项（常量）。
private val McpTransports = listOf(McpTransport.SSE, McpTransport.HTTP)

// 配置页：传输方式 + 名称 + 地址 + 请求头 + 启用（拨动即落库）+ 长时任务运行（即时落盘）。
// 保存入口在详情页顶栏右上（仅配置 tab 显示）；删除在列表页三点弹层。
@Composable
fun McpServerConfigContent(
    uiState: McpServerDetailUiState,
    onTransportChange: (McpTransport) -> Unit,
    onNameChange: (String) -> Unit,
    onUrlChange: (String) -> Unit,
    onHeadersChange: (String) -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    onLongTaskChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    McpServerConfigForm(
        uiState = uiState,
        onTransportChange = onTransportChange,
        onNameChange = onNameChange,
        onUrlChange = onUrlChange,
        onHeadersChange = onHeadersChange,
        onEnabledChange = onEnabledChange,
        onLongTaskChange = onLongTaskChange,
        modifier = modifier,
    )
}

// 表单主体（可滚区），即配置页整体。
@Composable
private fun McpServerConfigForm(
    uiState: McpServerDetailUiState,
    onTransportChange: (McpTransport) -> Unit,
    onNameChange: (String) -> Unit,
    onUrlChange: (String) -> Unit,
    onHeadersChange: (String) -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    onLongTaskChange: (Boolean) -> Unit,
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
        McpServerTextFields(
            uiState = uiState,
            onNameChange = onNameChange,
            onUrlChange = onUrlChange,
            onHeadersChange = onHeadersChange,
        )
        McpSwitchRow(
            label = stringResource(R.string.tools_mcp_enabled),
            checked = uiState.enabled,
            onCheckedChange = onEnabledChange,
        )
        McpLongTaskRow(checked = uiState.longTask, onCheckedChange = onLongTaskChange)
    }
}

// 名称 / 地址 / 请求头三个文本框。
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
        // 请求头 JSON 原文可能较长：不设上限，随内容长高（限高原为 12 行内滚）
        maxLines = Int.MAX_VALUE,
    )
}

// 开关行（标签左、开关右），本文件私有。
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

// 「长时任务运行」行：开关 + 一句说明。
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