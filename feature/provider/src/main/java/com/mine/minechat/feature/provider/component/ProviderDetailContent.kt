package com.mine.minechat.feature.provider.component

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.SegmentTabAction
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ModelAbility
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.feature.provider.ProviderDetailUiState
import com.mine.minechat.feature.provider.R

/**
 * 详情页骨架（2026-10-22 底栏改版）：套公共 [SettingsTabsPage]（折叠顶栏 + 悬浮药丸两页 +
 * 内容从药丸下穿过），**删除旧 M3 NavigationBar 与横滑 Pager**（用户明令；瞬切、无弹性，与记忆页一致）。
 *
 * 底部 `[圆 · 药丸 · 圆]`（[ProviderTabAction]，圆与药丸同高同投影），动作随页签切换：
 *  - 配置页：左 = 测连接（最小请求），右 = 保存（顶栏右上的文字保存已撤）；
 *  - 模型页：左 = 获取模型（刷新 + 打开挑选器），右 = 手动添加。
 *
 * 顶栏沿用公共骨架：纯文字标题绑 `savedName`（品牌 logo 按用户 2026-10-22 拍板不再保留），
 * 打字草稿不跟随、保存成功才更新。imePadding/键盘沉降由骨架统一消费。
 */
@Composable
internal fun ProviderDetailContent(
    uiState: ProviderDetailUiState,
    tab: Int,
    onTabSelect: (Int) -> Unit,
    onBack: () -> Unit,
    onNameChange: (String) -> Unit,
    onBaseUrlChange: (String) -> Unit,
    onApiKeyChange: (String) -> Unit,
    onPathChange: (String) -> Unit,
    onToggleEnabled: () -> Unit,
    onDeleteModel: (String) -> Unit,
    onEditModel: (ModelInfo) -> Unit,
    onAddModel: (ModelInfo) -> Unit,
    showAdd: Boolean,
    onShowAddChange: (Boolean) -> Unit,
    showPicker: Boolean,
    onShowPickerChange: (Boolean) -> Unit,
    onSave: () -> Unit,
    onTestConnection: () -> Unit,
    onFetchModels: () -> Unit,
) {
    SettingsTabsPage(
        title = uiState.savedName.ifBlank { stringResource(R.string.provider_title) },
        onBack = onBack,
        tabs = listOf(
            stringResource(R.string.provider_tab_config),
            stringResource(R.string.provider_tab_models),
        ),
        selectedTab = tab,
        onTabSelect = onTabSelect,
        bottomBarLeading = {
            if (tab == 0) {
                SegmentTabAction(
                    icon = AppIcons.Model_Test,
                    contentDescription = stringResource(R.string.provider_test_connection),
                    onClick = onTestConnection,
                    enabled = !uiState.testing,
                    loading = uiState.testing,
                )
            } else {
                SegmentTabAction(
                    // 带缺口对号圆（2026-10-27 用户指定 modelget.svg）：右上角缺口给数字角标让位
                    icon = AppIcons.Model_Get,
                    contentDescription = stringResource(R.string.provider_fetch_models),
                    onClick = onFetchModels,
                    loading = uiState.availableModelsLoading,
                    // 角标 = 远端目录获取数（沿旧工具泡口径：获取数，非已挂载数）；0 不显示
                    badgeCount = uiState.availableModels.size,
                )
            }
        },
        bottomBarTrailing = {
            if (tab == 0) {
                SegmentTabAction(
                    icon = AppIcons.Save,
                    contentDescription = stringResource(R.string.provider_save),
                    onClick = onSave,
                )
            } else {
                SegmentTabAction(
                    icon = AppIcons.Add,
                    contentDescription = stringResource(R.string.provider_add_model),
                    onClick = { onShowAddChange(true) },
                )
            }
        },
    ) { animatedTab ->
        when (animatedTab) {
            0 -> ProviderConfigContent(
                uiState = uiState,
                onNameChange = onNameChange,
                onBaseUrlChange = onBaseUrlChange,
                onApiKeyChange = onApiKeyChange,
                onPathChange = onPathChange,
                onToggleEnabled = onToggleEnabled,
                // 高度交给页签内容区：表单自滚，药丸浮在其上
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )
            else -> ProviderModelsContent(
                models = uiState.models,
                availableModels = uiState.availableModels,
                showAdd = showAdd,
                onShowAddChange = onShowAddChange,
                showPicker = showPicker,
                onShowPickerChange = onShowPickerChange,
                onDeleteModel = onDeleteModel,
                onEditModel = onEditModel,
                onAddModel = onAddModel,
                availableModelsLoading = uiState.availableModelsLoading,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize(),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ProviderDetailConfigPreview() {
    MineChatTheme {
        ProviderDetailContent(
            uiState = ProviderDetailUiState(
                providerId = "p1",
                name = "OpenAI",
                savedName = "OpenAI",
                type = ProviderType.OpenAI,
                baseUrl = "https://api.openai.com/v1",
                path = "/chat/completions",
            ),
            tab = 0,
            onTabSelect = {},
            onBack = {},
            onNameChange = {},
            onBaseUrlChange = {},
            onApiKeyChange = {},
            onPathChange = {},
            onToggleEnabled = {},
            onDeleteModel = {},
            onEditModel = {},
            onAddModel = {},
            showAdd = false,
            onShowAddChange = {},
            showPicker = false,
            onShowPickerChange = {},
            onSave = {},
            onTestConnection = {},
            onFetchModels = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ProviderDetailModelsPreview() {
    MineChatTheme {
        ProviderDetailContent(
            uiState = ProviderDetailUiState(
                providerId = "p1",
                name = "OpenAI",
                savedName = "OpenAI",
                type = ProviderType.OpenAI,
                models = listOf(
                    ModelInfo(id = "m1", wireId = "gpt-4o", name = "GPT-4o", providerId = "p1", providerName = "OpenAI"),
                    ModelInfo(
                        id = "m2", wireId = "o1", name = "o1", providerId = "p1", providerName = "OpenAI",
                        abilities = setOf(ModelAbility.REASONING),
                    ),
                ),
            ),
            tab = 1,
            onTabSelect = {},
            onBack = {},
            onNameChange = {},
            onBaseUrlChange = {},
            onApiKeyChange = {},
            onPathChange = {},
            onToggleEnabled = {},
            onDeleteModel = {},
            onEditModel = {},
            onAddModel = {},
            showAdd = false,
            onShowAddChange = {},
            showPicker = false,
            onShowPickerChange = {},
            onSave = {},
            onTestConnection = {},
            onFetchModels = {},
        )
    }
}
