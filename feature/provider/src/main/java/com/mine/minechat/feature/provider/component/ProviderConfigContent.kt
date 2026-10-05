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
import com.mine.minechat.core.designsystem.component.SegmentedChoiceRow
import com.mine.minechat.core.designsystem.component.editorSwitchColors
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.feature.provider.ProviderDetailUiState
import com.mine.minechat.feature.provider.R

/** 配置页：格式选择（无标题，对齐 MR）+ 名称/APIKey/API 地址/路径 + 启用开关（路径下方裸行，无气泡）；
 *  保存入口在详情页顶栏右上角（2026-09-18 拍板，底部大按钮退役）。
 *  2026-09-26 ④ A批拆包：连接三字段内聚拆出 [ProviderConnectionFields]。 */
@Composable
fun ProviderConfigContent(
    uiState: ProviderDetailUiState,
    onTypeChange: (ProviderType) -> Unit,
    onNameChange: (String) -> Unit,
    onBaseUrlChange: (String) -> Unit,
    onApiKeyChange: (String) -> Unit,
    onPathChange: (String) -> Unit,
    onToggleEnabled: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 表单滚动区独占整页（保存入口已上移顶栏，无底部固定区）
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Dimens.pageSideInset, vertical = Dimens.spacingL),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
    ) {
        // API 格式：三档分段（OpenAI 兼容 / Google / Claude），无标题（对齐 MR）；无打勾仅高亮
        SegmentedChoiceRow(
            options = ProviderType.entries,
            selected = uiState.type,
            onSelect = onTypeChange,
            label = { providerTypeName(it) },
        )
        // 四框统一走公共 EditorTextField（透明底 + 聚焦 primary 描边 + 12dp 圆角，全 App 编辑器同款）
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
        // 启用开关（即时落库，不走保存草稿）：位于路径下方、无气泡裸行（2026-09-18 用户拍板）
        PlainToggleRow(
            label = stringResource(R.string.provider_enabled_label),
            checked = uiState.enabled,
            onCheckedChange = { onToggleEnabled() },
        )
    }
}

/**
 * 连接三字段：APIKey / API 地址 / 路径（2026-09-26 ④ A批拆包自 ProviderConfigContent）。
 * 地址与路径带错误标红 + supportingText（失败靠字段标红拦截，见 2026-09-18 拍板）。
 */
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

/** 裸开关行（本页私有，两次法则未上提）：透明无气泡，左文字右 Switch，配色走全 App 统一 editorSwitchColors。 */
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
