package com.mine.minechat.feature.provider.component

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.AppPopover
import com.mine.minechat.core.designsystem.component.ModelSelectMenu
import com.mine.minechat.core.designsystem.component.SegmentTabAction
import com.mine.minechat.core.designsystem.component.rememberAppPopoverState
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.feature.provider.ProviderDetailUiState
import com.mine.minechat.feature.provider.R

// 详情页骨架：SettingsTabsPage 两页签；配置页测试/保存在右上角顶栏，模型页获取/添加在底部动作圆。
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
    // 只打开挑选器；获取在进入模型页时已自动发起。
    onOpenModelPicker: () -> Unit,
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
        topBarActions = {
            if (tab == 0) {
                ProviderTestAction(uiState, onTestConnection)
                TextButton(onClick = onSave) {
                    Text(stringResource(R.string.provider_save))
                }
            }
        },
        bottomBarLeading = if (tab == 1) {
            {
                SegmentTabAction(
                    // 带缺口对号圆：缺口给数字角标让位
                    icon = AppIcons.Model_Get,
                    contentDescription = stringResource(R.string.provider_fetch_models),
                    onClick = onOpenModelPicker,
                    loading = uiState.availableModelsLoading,
                    // 角标 = 远端目录获取数；0 不显示
                    badgeCount = uiState.availableModels.size,
                )
            }
        } else {
            null
        },
        bottomBarTrailing = if (tab == 1) {
            {
                SegmentTabAction(
                    icon = AppIcons.Add,
                    contentDescription = stringResource(R.string.provider_add_model),
                    onClick = onAddModelClick,
                )
            }
        } else {
            null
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
        TextButton(
            onClick = { if (models.isEmpty()) onTest(null) else popover.toggle() },
            enabled = !uiState.testing,
        ) {
            Text(stringResource(if (uiState.testing) R.string.provider_testing else R.string.provider_test))
        }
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
    MineChatTheme {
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
