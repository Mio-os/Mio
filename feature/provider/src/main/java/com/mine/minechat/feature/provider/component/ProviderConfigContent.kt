package com.mine.minechat.feature.provider.component

import com.mine.minechat.core.designsystem.component.SheetDetailSection
import com.mine.minechat.core.designsystem.component.ProfileConnectionSection
import com.mine.minechat.core.designsystem.component.ProfileTextField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.PlainToggleRow
import com.mine.minechat.core.designsystem.component.ReadOnlyFieldRow
import com.mine.minechat.core.designsystem.theme.Dimens
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.mine.minechat.feature.provider.ProviderDetailUiState
import com.mine.minechat.feature.provider.R

// 配置页：API 格式只读行 + 名称/APIKey/地址/路径 + 思考回传/启用开关；保存入口 = 详情页底部右圆。
@Composable
fun ProviderConfigContent(
    uiState: ProviderDetailUiState,
    onNameChange: (String) -> Unit,
    onBaseUrlChange: (String) -> Unit,
    onApiKeyChange: (String) -> Unit,
    onPathChange: (String) -> Unit,
    onToggleThinkingPassback: () -> Unit,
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
        SheetDetailSection("基本信息") {
            ProfileTextField(stringResource(R.string.provider_name_label), uiState.name, onNameChange, inline = true)
            ReadOnlyFieldRow(stringResource(R.string.provider_format_label), providerTypeName(uiState.type))
        }
        ProviderConnectionFields(
            uiState = uiState,
            onApiKeyChange = onApiKeyChange,
            onBaseUrlChange = onBaseUrlChange,
            onPathChange = onPathChange,
        )
        SheetDetailSection("行为") {
            PlainToggleRow(
                label = stringResource(R.string.provider_thinking_passback_label),
                checked = uiState.thinkingPassback,
                onCheckedChange = { onToggleThinkingPassback() },
            )
            PlainToggleRow(
                label = stringResource(R.string.provider_enabled_label),
                checked = uiState.enabled,
                onCheckedChange = { onToggleEnabled() },
            )
        }
    }
}

// 地址与路径的校验仍由提供商详情页负责。
@Composable
private fun ProviderConnectionFields(
    uiState: ProviderDetailUiState,
    onApiKeyChange: (String) -> Unit,
    onBaseUrlChange: (String) -> Unit,
    onPathChange: (String) -> Unit,
) {
    ProfileConnectionSection(
        address = {
            ProfileTextField(stringResource(R.string.provider_base_url_label), uiState.baseUrl, onBaseUrlChange,
                keyboardType = KeyboardType.Uri, isError = uiState.baseUrlError,
                supportingText = if (uiState.baseUrlError) stringResource(R.string.provider_base_url_error) else null)
        },
        path = {
            ProfileTextField(stringResource(R.string.provider_path_label), uiState.path, onPathChange,
                isError = uiState.pathError,
                supportingText = if (uiState.pathError) stringResource(R.string.provider_path_error) else null)
        },
        keyField = {
            ProfileTextField(stringResource(R.string.provider_api_key_label), uiState.apiKey, onApiKeyChange,
                keyboardType = KeyboardType.Password, visualTransformation = PasswordVisualTransformation())
        },
    )
}