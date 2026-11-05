package com.mine.minechat.feature.provider.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import com.mine.minechat.core.designsystem.component.ReadOnlyFieldRow
import com.mine.minechat.core.designsystem.component.editorSwitchColors
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.feature.provider.ProviderDetailUiState
import com.mine.minechat.feature.provider.R

// 配置页：API 格式只读行 + 名称/APIKey/地址/路径 + 启用开关；保存入口 = 详情页底部右圆。
@Composable
fun ProviderConfigContent(
    uiState: ProviderDetailUiState,
    onNameChange: (String) -> Unit,
    onBaseUrlChange: (String) -> Unit,
    onApiKeyChange: (String) -> Unit,
    onPathChange: (String) -> Unit,
    onToggleEnabled: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 表单滚动区独占整页
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Dimens.pageSideInset, vertical = Dimens.spacingL),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
    ) {
        // API 格式只读行
        ReadOnlyFieldRow(
            label = stringResource(R.string.provider_format_label),
            value = providerTypeName(uiState.type),
        )
        // 四框统一走公共 EditorTextField
        EditorTextField(
            label = stringResource(R.string.provider_name_label),
            value = uiState.name,
            onValueChange = onNameChange,
        )
        ProviderConnectionFields(
            uiState = uiState,
            onApiKeyChange = onApiKeyChange,
            onBaseUrlChange = onBaseUrlChange,
            onPathChange = onPathChange,
        )
        // 启用开关：即时落库的裸行，不走保存草稿
        PlainToggleRow(
            label = stringResource(R.string.provider_enabled_label),
            checked = uiState.enabled,
            onCheckedChange = { onToggleEnabled() },
        )
    }
}

// 连接三字段：APIKey / API 地址 / 路径；地址与路径带错误标红。
@Composable
private fun ProviderConnectionFields(
    uiState: ProviderDetailUiState,
    onApiKeyChange: (String) -> Unit,
    onBaseUrlChange: (String) -> Unit,
    onPathChange: (String) -> Unit,
) {
    EditorTextField(
        label = stringResource(R.string.provider_api_key_label),
        value = uiState.apiKey,
        onValueChange = onApiKeyChange,
    )
    EditorTextField(
        label = stringResource(R.string.provider_base_url_label),
        value = uiState.baseUrl,
        onValueChange = onBaseUrlChange,
        isError = uiState.baseUrlError,
        supportingText = if (uiState.baseUrlError) {
            stringResource(R.string.provider_base_url_error)
        } else {
            null
        },
    )
    EditorTextField(
        label = stringResource(R.string.provider_path_label),
        value = uiState.path,
        onValueChange = onPathChange,
        isError = uiState.pathError,
        supportingText = if (uiState.pathError) {
            stringResource(R.string.provider_path_error)
        } else {
            null
        },
    )
}

// 裸开关行：透明无气泡，左文字右 Switch。
@Composable
private fun PlainToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = editorSwitchColors(),
        )
    }
}