package com.mine.mio.feature.provider.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.PlainToggleRow
import com.mine.mio.core.designsystem.component.ProfileConnectionSection
import com.mine.mio.core.designsystem.component.ReadOnlyFieldRow
import com.mine.mio.core.designsystem.component.SheetDetailSection
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.feature.provider.ProviderDetailUiState
import com.mine.mio.feature.provider.R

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
    onProtocolConfigChange: (String) -> Unit = {},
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
        SheetDetailSection("基本信息") {
            EditorTextField(
                label = stringResource(R.string.provider_name_label),
                value = uiState.name,
                onValueChange = onNameChange,
                isError = uiState.nameErrorMessage != null,
                supportingText = uiState.nameErrorMessage,
            )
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
        DialectProfileSection(
            protocol = uiState.type,
            protocolConfig = uiState.protocolConfig,
            onProtocolConfigChange = onProtocolConfigChange,
        )
    }
}

@Composable
private fun ProviderConnectionFields(
    uiState: ProviderDetailUiState,
    onApiKeyChange: (String) -> Unit,
    onBaseUrlChange: (String) -> Unit,
    onPathChange: (String) -> Unit,
) {
    ProfileConnectionSection(
        address = {
            EditorTextField(
                label = stringResource(R.string.provider_base_url_label),
                value = uiState.baseUrl,
                onValueChange = onBaseUrlChange,
                keyboardType = KeyboardType.Uri,
                isError = uiState.baseUrlError,
                supportingText = uiState.baseUrlErrorMessage,
            )
        },
        path = {
            EditorTextField(
                label = stringResource(R.string.provider_path_label),
                value = uiState.path,
                onValueChange = onPathChange,
                isError = uiState.pathError,
                supportingText = if (uiState.pathError) stringResource(R.string.provider_path_error) else null,
            )
        },
        keyField = {
            EditorTextField(
                label = stringResource(R.string.provider_api_key_label),
                value = uiState.apiKey,
                onValueChange = onApiKeyChange,
                keyboardType = KeyboardType.Password,
                visualTransformation = PasswordVisualTransformation(),
            )
        },
    )
}
