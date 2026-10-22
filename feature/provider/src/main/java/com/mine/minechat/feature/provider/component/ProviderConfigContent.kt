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
import com.mine.minechat.core.designsystem.component.editorSwitchColors
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.feature.provider.ProviderDetailUiState
import com.mine.minechat.feature.provider.R

/** 配置页：API 格式（只读，创建即定型）+ 名称/APIKey/API 地址/路径 + 启用开关（路径下方裸行，无气泡）；
 *  保存入口 = 详情页底部右圆（2026-10-22 底栏改版；顶栏右上文字保存已撤）。
 *  2026-09-26 ④ A批拆包：连接三字段内聚拆出 [ProviderConnectionFields]。
 *  2026-10-20 格式定型：三档分段切换整台退役（切换 = 换协议，只能删除重建），改只读展示 [ProviderFormatRow]。 */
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
    // 表单滚动区独占整页（保存入口已上移顶栏，无底部固定区）
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Dimens.pageSideInset, vertical = Dimens.spacingL),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
    ) {
        ProviderFormatRow(type = uiState.type)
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
 * API 格式只读行（2026-10-20 格式定型）：创建时选定后不可更改，此处只告诉用户「这是哪种协议」——
 * 切换 = 换端点/换报文/换模型目录，属新建另一个提供商，入口只留「删除重建」。
 */
@Composable
private fun ProviderFormatRow(type: ProviderType) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.provider_format_label),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = providerTypeName(type),
            style = MaterialTheme.typography.bodyMedium,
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