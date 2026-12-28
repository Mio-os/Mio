package com.mine.mio.feature.provider.component

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.AppPopover
import com.mine.mio.core.designsystem.component.ModelSelectMenu
import com.mine.mio.core.designsystem.component.SegmentTabAction
import com.mine.mio.core.designsystem.component.rememberAppPopoverState
import com.mine.mio.core.designsystem.component.SettingsTabsPage
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.ProviderType
import com.mine.mio.feature.provider.ProviderDetailUiState
import com.mine.mio.feature.provider.R

// 详情页骨架：SettingsTabsPage 两页签；底部动作圆随页签切换（配置页 = 测试/保存，模型页 = 获取/添加）。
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
    onToggleThinkingPassback: () -> Unit,
    onToggleEnabled: () -> Unit,
    onDeleteModel: (String) -> Unit,
    onModelClick: (ModelInfo) -> Unit,
    onAddModel: (ModelInfo) -> Unit,
    onAddModelClick: () -> Unit,
    showPicker: Boolean,
    onShowPickerChange: (Boolean) -> Unit,
    onSave: () -> Unit,
    onTestConnection: (String?) -> Unit,
    // 打开挑选器；若无缓存且无已捕获错误则触发拉取，否则直接展示当前目录或失败重试态。
    onOpenModelPicker: () -> Unit,
    onRetryFetchModels: () -> Unit = {},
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
                ProviderTestAction(uiState, onTestConnection)
            } else {
                SegmentTabAction(
                    // 带缺口对号圆：缺口给数字角标让位
                    icon = LocalMioIconPack.current.resolve(MioIconKey.ModelGet),
                    contentDescription = stringResource(R.string.provider_fetch_models),
                    onClick = onOpenModelPicker,
                    loading = uiState.availableModelsLoading,
                    // 角标 = 远端目录获取数；0 不显示
                    badgeCount = uiState.availableModels.size,
                )
            }
        },
        bottomBarTrailing = {
            val iconPack = LocalMioIconPack.current
            if (tab == 0) {
                SegmentTabAction(
                    icon = iconPack.resolve(MioIconKey.Save),
                    contentDescription = stringResource(R.string.provider_save),
                    onClick = onSave,
                )
            } else {
                SegmentTabAction(
                    icon = iconPack.resolve(MioIconKey.Add),
                    contentDescription = stringResource(R.string.provider_add_model),
                    onClick = onAddModelClick,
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
                onToggleThinkingPassback = onToggleThinkingPassback,
                onToggleEnabled = onToggleEnabled,
                // 高度交给页签内容区
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )
            else -> ProviderModelsContent(
                models = uiState.models,
                availableModels = uiState.availableModels,
                showPicker = showPicker,
                onShowPickerChange = onShowPickerChange,
                onDeleteModel = onDeleteModel,
                onModelClick = onModelClick,
                onAddModel = onAddModel,
                availableModelsLoading = uiState.availableModelsLoading,
                availableModelsError = uiState.availableModelsError,
                onRetryFetchModels = onRetryFetchModels,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize(),
            )
        }
    }
}

@Composable
private fun ProviderTestAction(uiState: ProviderDetailUiState, onTest: (String?) -> Unit) {
    val models = remember(uiState.models, uiState.providerId) {
        uiState.models.filter { it.providerId == uiState.providerId && it.type == ModelType.CHAT }
    }
    val popover = rememberAppPopoverState()
    AppPopover(state = popover) {
        SegmentTabAction(
            icon = LocalMioIconPack.current.resolve(MioIconKey.ModelTest),
            contentDescription = stringResource(R.string.provider_test_connection),
            onClick = { if (models.isEmpty()) onTest(null) else popover.toggle() },
            enabled = !uiState.testing,
            loading = uiState.testing,
        )
        if (models.isNotEmpty()) {
            ModelSelectMenu(
                models = models,
                currentModelId = "",
                onSelect = { modelId ->
                    popover.dismiss()
                    onTest(modelId)
                },
                onDismissRequest = popover::dismiss,
                expanded = popover.expanded,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ProviderDetailConfigPreview() {
    MioTheme {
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
            onToggleThinkingPassback = {},
            onToggleEnabled = {},
            onDeleteModel = {},
            onModelClick = {},
            onAddModel = {},
            onAddModelClick = {},
            showPicker = false,
            onShowPickerChange = {},
            onSave = {},
            onTestConnection = {},
            onOpenModelPicker = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ProviderDetailModelsPreview() {
    MioTheme {
        ProviderDetailContent(
            uiState = ProviderDetailUiState(
                providerId = "p1",
                name = "OpenAI",
                savedName = "OpenAI",
                type = ProviderType.OpenAI,
                models = listOf(
                    ModelInfo(id = "m1", wireId = "gpt-4o", name = "GPT-4o", providerId = "p1", providerName = "OpenAI"),
                    ModelInfo(id = "m2", wireId = "o1", name = "o1", providerId = "p1", providerName = "OpenAI"),
                ),
            ),
            tab = 1,
            onTabSelect = {},
            onBack = {},
            onNameChange = {},
            onBaseUrlChange = {},
            onApiKeyChange = {},
            onPathChange = {},
            onToggleThinkingPassback = {},
            onToggleEnabled = {},
            onDeleteModel = {},
            onModelClick = {},
            onAddModel = {},
            onAddModelClick = {},
            showPicker = false,
            onShowPickerChange = {},
            onSave = {},
            onTestConnection = {},
            onOpenModelPicker = {},
        )
    }
}
